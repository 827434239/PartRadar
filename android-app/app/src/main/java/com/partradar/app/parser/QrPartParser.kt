package com.partradar.app.parser

import com.google.gson.JsonParser
import com.partradar.app.data.PartCategory

sealed class ScanParseResult {
    /** 电脑端 pc-bridge 配对二维码 */
    data class PairingConfig(val hostUrl: String) : ScanParseResult()

    /** 电子元器件料袋二维码 / 条形码 */
    data class ComponentBag(
        val rawContent: String,
        val supplierId: String,
        val manufacturerId: String,
        val suggestedName: String,
        val suggestedPackage: String,
        val suggestedCategory: PartCategory,
        val quantity: Int?,
        val orderNo: String = "",
        val vendorHint: String = ""
    ) : ScanParseResult()
}

/**
 * 智能解析立创商城 (LCSC) / 嘉立创 / Digi-Key / 通用电子元器件二维码及桥接配对码。
 *
 * 典型立创商城料袋二维码示例：
 *   {pbn:PICK2305120001,on:SO2305120001,pc:C25804,pm:0603WAF1002T5E,qty:100,mc:UNI-ROYAL}
 *   {"pc":"C14663","pm":"CL10B104KB8NNNC","qty":50}
 *   https://item.szlcsc.com/25804.html
 */
object QrPartParser {
    private val lcscCodeRegex = Regex("\\b(C\\d{4,})\\b", RegexOption.IGNORE_CASE)
    private val lcscUrlRegex = Regex("szlcsc\\.com/(\\d{4,})\\.html", RegexOption.IGNORE_CASE)
    private val keyValueRegex = Regex("([a-zA-Z_]+)\\s*[:=]\\s*\"?([^,}\"\\n;]+)\"?")

    fun parse(rawInput: String): ScanParseResult {
        val raw = rawInput.trim()

        // 1. Check PartRadar PC Bridge pairing QR code
        tryParsePairing(raw)?.let { return it }

        // 2. Parse key-value fields (covers LCSC non-standard JSON, standard JSON, semicolon/comma KV)
        val kvMap = extractKeyValues(raw)

        var supplierId = firstNonEmpty(
            kvMap["pc"],
            kvMap["supplierid"],
            kvMap["lcsc"],
            kvMap["code"]
        ).uppercase()

        if (supplierId.isEmpty()) {
            lcscCodeRegex.find(raw)?.let { supplierId = it.groupValues[1].uppercase() }
        }
        if (supplierId.isEmpty()) {
            lcscUrlRegex.find(raw)?.let { supplierId = "C${it.groupValues[1]}" }
        }

        var manufacturerId = firstNonEmpty(
            kvMap["pm"],
            kvMap["mpn"],
            kvMap["model"],
            kvMap["part"]
        )

        var qty = firstNonEmpty(kvMap["qty"], kvMap["q"], kvMap["count"], kvMap["quantity"])
            .filter { it.isDigit() }
            .toIntOrNull()

        val orderNo = firstNonEmpty(kvMap["on"], kvMap["pbn"])
        var vendorHint = firstNonEmpty(kvMap["mc"], kvMap["brand"])
        if (supplierId.startsWith("C") && vendorHint.isEmpty()) {
            vendorHint = "立创商城"
        }

        // 3. Digi-Key / Mouser ANSI MH10.8.2 DataMatrix (GS \u001D separated)
        if (raw.contains('\u001D') || raw.startsWith("[)>")) {
            val segments = raw.split('\u001D', '\u001E', '\r', '\n')
            for (seg in segments) {
                if (seg.startsWith("1P") && manufacturerId.isEmpty()) {
                    manufacturerId = seg.removePrefix("1P").trim()
                } else if (seg.startsWith("Q") && qty == null) {
                    qty = seg.removePrefix("Q").trim().toIntOrNull()
                }
            }
            if (vendorHint.isEmpty()) vendorHint = "标准料盘码"
        }

        // 4. Infer package, category, and human-friendly name from MPN / raw content
        val probeText = "$manufacturerId $raw"
        val inferredPackage = inferPackage(probeText)
        val inferredCategory = inferCategory(probeText, inferredPackage)
        val suggestedName = inferReadableName(
            explicitName = firstNonEmpty(kvMap["name"], kvMap["val"], kvMap["value"], kvMap["spec"]),
            mpn = manufacturerId,
            supplierId = supplierId,
            category = inferredCategory,
            raw = raw
        )

        return ScanParseResult.ComponentBag(
            rawContent = raw,
            supplierId = supplierId,
            manufacturerId = manufacturerId,
            suggestedName = suggestedName,
            suggestedPackage = inferredPackage,
            suggestedCategory = inferredCategory,
            quantity = qty,
            orderNo = orderNo,
            vendorHint = vendorHint
        )
    }

    private fun tryParsePairing(raw: String): ScanParseResult.PairingConfig? {
        if (raw.startsWith("{") && raw.contains("partradar", ignoreCase = true)) {
            return try {
                val obj = JsonParser.parseString(raw).asJsonObject
                val app = obj.get("app")?.asString.orEmpty()
                if (app.equals("partradar", ignoreCase = true)) {
                    val host = obj.get("host")?.asString?.trim().orEmpty()
                    if (host.isNotEmpty()) ScanParseResult.PairingConfig(host) else null
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
        if (raw.startsWith("partradar://", ignoreCase = true)) {
            val host = raw.removePrefix("partradar://").trim()
            if (host.isNotEmpty()) return ScanParseResult.PairingConfig("http://$host")
        }
        return null
    }

    private fun extractKeyValues(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        // Try strict JSON first
        if (raw.startsWith("{") && raw.endsWith("}")) {
            try {
                val elem = JsonParser.parseString(raw)
                if (elem.isJsonObject) {
                    val obj = elem.asJsonObject
                    for ((k, v) in obj.entrySet()) {
                        if (!v.isJsonNull && v.isJsonPrimitive) {
                            result[k.lowercase()] = v.asString.trim()
                        }
                    }
                    if (result.isNotEmpty()) return result
                }
            } catch (_: Exception) {
                // Fall through to LCSC unquoted-key regex parser
            }
        }
        for (match in keyValueRegex.findAll(raw)) {
            val key = match.groupValues[1].trim().lowercase()
            val value = match.groupValues[2].trim()
            if (key.isNotEmpty() && value.isNotEmpty() && !result.containsKey(key)) {
                result[key] = value
            }
        }
        return result
    }

    private fun firstNonEmpty(vararg candidates: String?): String {
        for (c in candidates) {
            if (!c.isNullOrBlank()) return c.trim()
        }
        return ""
    }

    fun inferPackage(text: String): String {
        val upper = text.uppercase()
        val orderedPatterns = listOf(
            Regex("\\b(0201|0402|0603|0805|1206|1210|2010|2512)") to { m: MatchResult -> m.groupValues[1] },
            Regex("(0402|0603|0805|1206)(?=WAF|W8F|W4F|S4F|B|C|X|N|F|J|K)") to { m: MatchResult -> m.groupValues[1] },
            Regex("CL05[A-Z]") to { _: MatchResult -> "0402" },
            Regex("CL10[A-Z]") to { _: MatchResult -> "0603" },
            Regex("CL21[A-Z]") to { _: MatchResult -> "0805" },
            Regex("CL31[A-Z]") to { _: MatchResult -> "1206" },
            Regex("RC0402|CC0402") to { _: MatchResult -> "0402" },
            Regex("RC0603|CC0603") to { _: MatchResult -> "0603" },
            Regex("RC0805|CC0805") to { _: MatchResult -> "0805" },
            Regex("RC1206|CC1206") to { _: MatchResult -> "1206" },
            Regex("SOT-?223") to { _: MatchResult -> "SOT-223" },
            Regex("SOT-?23") to { _: MatchResult -> "SOT-23" },
            Regex("SOD-?123") to { _: MatchResult -> "SOD-123" },
            Regex("TSSOP-?\\d*|TSSOP") to { _: MatchResult -> "TSSOP" },
            Regex("SOP-?8|SOIC-?8") to { _: MatchResult -> "SOP-8" },
            Regex("QFN-?\\d*|QFN") to { _: MatchResult -> "QFN" },
            Regex("LQFP-?\\d*|LQFP|TQFP") to { _: MatchResult -> "LQFP" },
            Regex("TO-?252|DPAK") to { _: MatchResult -> "TO-252" },
            Regex("SMA|SMB|SMC") to { m: MatchResult -> m.value },
            Regex("DIP-?\\d+|直插|插件") to { _: MatchResult -> "直插(DIP)" }
        )
        for ((regex, mapper) in orderedPatterns) {
            regex.find(upper)?.let { return mapper(it) }
        }
        return ""
    }

    fun inferCategory(text: String, pkg: String): PartCategory {
        val upper = text.uppercase()
        return when {
            Regex("WAF|W8F|W4F|RC0[2468]|RC12|RES|Ω|OHM|电阻").containsMatchIn(upper) -> PartCategory.RESISTOR
            Regex("CL05|CL10|CL21|CL31|CC0[468]|GRM|X7R|X5R|C0G|NP0|CAP|UF|NF|PF|电容").containsMatchIn(upper) -> PartCategory.CAPACITOR
            Regex("IND|FERRITE|BEAD|电感|磁珠|UH|NH|CDRH|SWPA").containsMatchIn(upper) -> PartCategory.INDUCTOR
            Regex("LED|DIODE|1N4148|SS14|SS34|B5819|BAT54|SOD-?123|SMA|SMB|二极管|发光").containsMatchIn(upper) -> PartCategory.DIODE
            Regex("AO340|SI230|2N7002|MMBT|S8050|S8550|BSS138|MOS|三极管").containsMatchIn(upper) -> PartCategory.TRANSISTOR
            Regex("STM32|ESP32|CH340|AMS1117|LM358|NE555|TPS|MP1584|SY8089|ATMEGA|GD32|OPA|SOP-8|TSSOP|QFN|LQFP").containsMatchIn(upper) -> PartCategory.IC
            Regex("XTAL|OSC|MHZ|KHZ|晶振").containsMatchIn(upper) -> PartCategory.CRYSTAL
            Regex("USB|TYPE-C|XH2\\.54|PH2\\.0|排针|排母|端子|插座|HEADER|CONN").containsMatchIn(upper) -> PartCategory.CONNECTOR
            Regex("KEY|SWITCH|TACT|按键|开关").containsMatchIn(upper) -> PartCategory.SWITCH
            Regex("MODULE|SENSOR|OLED|模块|传感器").containsMatchIn(upper) -> PartCategory.MODULE
            pkg == "SOT-23" -> PartCategory.TRANSISTOR
            else -> PartCategory.OTHER
        }
    }

    private fun inferReadableName(
        explicitName: String,
        mpn: String,
        supplierId: String,
        category: PartCategory,
        raw: String
    ): String {
        if (explicitName.isNotEmpty()) return explicitName

        // Try decoding UNI-ROYAL resistor MPN e.g. 0603WAF1002T5E -> 10kΩ 1%
        val uniRoyal = Regex("(0402|0603|0805|1206)W[A-Z]([FJK])(\\d{4}|\\d{3}|\\d{1,2}R\\d{1,2})").find(mpn.uppercase())
        if (uniRoyal != null) {
            val tol = when (uniRoyal.groupValues[2]) {
                "F" -> "1%"
                "J" -> "5%"
                else -> ""
            }
            val code = uniRoyal.groupValues[3]
            val decoded = decodeResistorCode(code)
            if (decoded != null) {
                return if (tol.isNotEmpty()) "$decoded $tol 贴片电阻" else "$decoded 贴片电阻"
            }
        }

        // Try decoding Samsung CL capacitor MPN e.g. CL10B104KB8NNNC -> 100nF X7R
        val samsungCap = Regex("CL(?:05|10|21|31)([ABC])(\\d{3})").find(mpn.uppercase())
        if (samsungCap != null) {
            val dielectric = when (samsungCap.groupValues[1]) {
                "A" -> "X5R"
                "B" -> "X7R"
                "C" -> "C0G"
                else -> ""
            }
            val capVal = decodeCapCode(samsungCap.groupValues[2])
            if (capVal != null) {
                return "$capVal $dielectric 贴片电容".trim()
            }
        }

        if (mpn.isNotEmpty()) return mpn
        if (supplierId.isNotEmpty()) return "${category.label} $supplierId"
        return raw.take(40)
    }

    private fun decodeResistorCode(code: String): String? {
        if (code.contains('R')) {
            return "${code.replace('R', '.')}Ω"
        }
        if (code.all { it == '0' }) return "0Ω"
        val digits = code.dropLast(1).toDoubleOrNull() ?: return null
        val mult = code.last().digitToIntOrNull() ?: return null
        var ohms = digits
        repeat(mult) { ohms *= 10.0 }
        return when {
            ohms >= 1_000_000 -> "${formatClean(ohms / 1_000_000)}MΩ"
            ohms >= 1_000 -> "${formatClean(ohms / 1_000)}kΩ"
            else -> "${formatClean(ohms)}Ω"
        }
    }

    private fun decodeCapCode(code: String): String? {
        if (code.length != 3) return null
        val digits = code.substring(0, 2).toDoubleOrNull() ?: return null
        val mult = code[2].digitToIntOrNull() ?: return null
        var pf = digits
        repeat(mult) { pf *= 10.0 }
        return when {
            pf >= 1_000_000 -> "${formatClean(pf / 1_000_000)}μF"
            pf >= 1_000 -> "${formatClean(pf / 1_000)}nF"
            else -> "${formatClean(pf)}pF"
        }
    }

    private fun formatClean(v: Double): String {
        return if (v % 1.0 == 0.0) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')
    }
}
