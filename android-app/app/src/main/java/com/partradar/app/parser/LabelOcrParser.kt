package com.partradar.app.parser

import com.partradar.app.bridge.LcscOfficialPart
import com.partradar.app.data.PartCategory

enum class PartDataSource {
    /** 通过立创官方接口按 Cxxxxx 精准拉取（最高准确度） */
    LCSC_OFFICIAL,
    /** 二维码结构化字段精确解析（零 OCR 误差） */
    QR_EXACT,
    /** 淘宝/无立创码袋子通过离线 OCR 识别 */
    OCR_LABEL
}

data class OcrLabelFields(
    val supplierId: String = "",
    val manufacturerId: String = "",
    val name: String = "",
    val packageType: String = "",
    val category: PartCategory? = null,
    val quantity: Int? = null,
    val brand: String = "",
    val marking: String = "",
    val orderNo: String = "",
    val rawOcrText: String = ""
)

/**
 * 专门针对「立创商城 (LCSC) 标签」与「淘宝/华强北配单标签」设计的离线 OCR 文字解析器，
 * 并支持与二维码/条形码解析结果智能融合。
 */
object LabelOcrParser {

    // 匹配阻值/容值/电感等典型电子参数（如 90kΩ ±0.25% 125mW、100R±1%、4.7uF 50V X7R、10uH）
    private val valueTokenRegex = Regex(
        """(?i)(?<![A-Z0-9])(\d+(?:\.\d+)?\s*(?:[kKmMgG]?Ω|[kKmM]?[oO]hm|[kKmM]R|R\d+|\d+R\b|[kK]\b|[pPnNuUμµmM][fFhH]|[vV]\b|[mM]?[wW]\b)|(?:\d+(?:\.\d+)?[RKM])(?:\s*±|\s*%))"""
    )

    // 独立参数行，例如 "90kΩ ±0.25% 125mW"、"100R±1%"、"100nF 50V ±10% X7R"
    private val elecSpecLineRegex = Regex(
        """(?i)(\d+(?:\.\d+)?\s*(?:[kKmMgG]?Ω|ohm|[kKmM]?R\b|[pPnNuUμµ][fFhH]|[mM][hH]))"""
    )

    private val lcscIdRegex = Regex("""(?<![A-Z0-9])(C\d{5,})(?![A-Z0-9])""", RegexOption.IGNORE_CASE)
    private val qtyPatterns = listOf(
        Regex("""(?:总数量|数量|QTY|Qty|qty)\s*[:：]?\s*(\d+)\s*(?:个|颗|只|pcs|PCS|Pcs)?"""),
        Regex("""(\d+)\s*(?:个|颗|只|PCS|pcs)\b""")
    )
    private val packageExplicitRegex = Regex("""封装\s*[:：]?\s*([A-Za-z0-9\-_()（）/]+)""")
    private val modelExplicitRegex = Regex("""(?:型号|规格型号|MPN)\s*[:：]?\s*([A-Za-z0-9\-_./+]+)""", RegexOption.IGNORE_CASE)
    private val brandExplicitRegex = Regex("""品牌\s*[:：]?\s*([^\n]+)""")
    private val markingExplicitRegex = Regex("""(?:标识|丝印)\s*[:：]?\s*([A-Za-z0-9\-_]+)""")
    private val orderNoRegex = Regex("""\b(SO\d{8,}|PICK\d{8,})\b""", RegexOption.IGNORE_CASE)

    fun parseOcrText(rawText: String): OcrLabelFields {
        val cleaned = rawText
            .replace('：', ':')
            .replace('±', '±')
            .replace("\r\n", "\n")
            .trim()
        if (cleaned.isEmpty()) return OcrLabelFields()

        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 1. 立创编号 (例如 C5123603)
        val supplierId = lcscIdRegex.find(cleaned)?.groupValues?.get(1)?.uppercase().orEmpty()

        // 2. 数量 (QTY:10个 / 总数量: 50)
        var quantity: Int? = null
        for (regex in qtyPatterns) {
            val match = regex.find(cleaned)
            val parsed = match?.groupValues?.get(1)?.toIntOrNull()
            if (parsed != null && parsed in 1..100000) {
                quantity = parsed
                break
            }
        }

        // 3. 厂家型号 (型号: 0603WAF1000T5E 或 立创袋上的 HoAR0805-1/8W-90KR-0.25...)
        var mpn = modelExplicitRegex.find(cleaned)?.groupValues?.get(1)?.trim().orEmpty()
        if (mpn.isEmpty()) {
            // 启发式匹配立创标签上不含中文且包含字母+数字+连字符的长型号行
            mpn = lines.firstOrNull { line ->
                !line.contains("QTY", ignoreCase = true) &&
                    !line.startsWith("SO", ignoreCase = true) &&
                    !line.matches(Regex("""^[A-Z]?\d{2,4}-[A-Z]-[A-Z0-9]{2,4}-\d{2,4}$""", RegexOption.IGNORE_CASE)) && // 排除货架码如 0834-B-D02-036 / 431-A-E03-001
                    !line.matches(Regex("""^C\d{5,}.*$""", RegexOption.IGNORE_CASE)) &&
                    !line.endsWith("KG", ignoreCase = true) &&
                    line.length >= 8 &&
                    Regex("""^[A-Za-z0-9][A-Za-z0-9\-_/.%]+$""").matches(line) &&
                    line.any { it.isLetter() } &&
                    line.any { it.isDigit() }
            }.orEmpty()
        }

        // 4. 封装 (优先显式 "封装: 0603"，其次从单独行或全文推断)
        var pkg = packageExplicitRegex.find(cleaned)?.groupValues?.get(1)?.trim().orEmpty()
        if (pkg.isEmpty()) {
            // 优先找独立封装行 (例如立创标签里单独一行的 "0805" / "0603" / "SOT-23")
            pkg = lines.firstOrNull { line ->
                Regex("""^(0201|0402|0603|0805|1206|1210|2512|SOT-?23|SOT-?223|SOP-?\d+|SOIC-?\d+|TSSOP-?\d+|QFN-?\d+|LQFP-?\d+|TO-?252|SOD-?123|SMA|SMB|SMC|DIP-?\d+)$""", RegexOption.IGNORE_CASE)
                    .matches(line)
            }?.uppercase().orEmpty()
        }
        if (pkg.isEmpty()) {
            pkg = QrPartParser.inferPackage("$mpn $cleaned")
        }

        // 5. 分类 (优先显式中文分类词，如 "贴片电阻" / "贴片电容")
        val category = inferExplicitCategory(cleaned) ?: QrPartParser.inferCategory("$mpn $cleaned", pkg)

        // 6. 品牌、丝印、订单号
        val brand = brandExplicitRegex.find(cleaned)?.groupValues?.get(1)?.trim().orEmpty().ifEmpty {
            // 立创标签上的品牌，如 "Milliohm(毫欧)" / "UNI-ROYAL(厚声)"（可能与右侧订单号在同一行）
            Regex("""([A-Za-z][A-Za-z0-9\-]{1,20}\s*[(（][\u4e00-\u9fa5]{1,10}[)）])""")
                .find(cleaned)?.groupValues?.get(1)?.trim().orEmpty()
        }
        val marking = markingExplicitRegex.find(cleaned)?.groupValues?.get(1)?.trim().orEmpty()
        val orderNo = orderNoRegex.find(cleaned)?.groupValues?.get(1)?.uppercase().orEmpty()

        // 7. 电子参数 / 名称行 (如 "90kΩ ±0.25% 125mW" 或 "100R±1%")
        val specLine = extractBestSpecLine(lines)
        val normalizedSpec = normalizeSpecDisplay(specLine)

        val displayName = when {
            normalizedSpec.isNotEmpty() -> {
                // 如果参数里没写品类，保持简洁参数，例如 "90kΩ ±0.25% 125mW" 或 "100Ω ±1% 贴片电阻"
                val hasUnitOnly = normalizedSpec.length <= 12
                if (hasUnitOnly && category != PartCategory.OTHER) {
                    "$normalizedSpec ${category.label}"
                } else {
                    normalizedSpec
                }
            }
            mpn.isNotEmpty() -> {
                // 尝试用厚声/三星规则解码
                val viaQr = QrPartParser.parse("pm:$mpn")
                if (viaQr is ScanParseResult.ComponentBag && viaQr.suggestedName.isNotBlank()) {
                    viaQr.suggestedName
                } else {
                    mpn
                }
            }
            else -> ""
        }

        return OcrLabelFields(
            supplierId = supplierId,
            manufacturerId = mpn,
            name = displayName,
            packageType = pkg,
            category = category,
            quantity = quantity,
            brand = brand,
            marking = marking,
            orderNo = orderNo,
            rawOcrText = cleaned
        )
    }

    /**
     * 将「二维码/条形码解析结果」与「标签文字 OCR 结果」融合：
     * - 若二维码已包含精准立创料号/型号，严格以二维码字段为准，避免 OCR 误读阻值/小数点；
     * - 若为淘宝一维码或无码标签，则由 OCR 补齐全部印刷信息。
     */
    fun merge(bag: ScanParseResult.ComponentBag?, ocr: OcrLabelFields?): ScanParseResult.ComponentBag {
        val hasExactQr = bag != null && (bag.supplierId.startsWith("C") || bag.manufacturerId.isNotBlank())
        val supplierId = firstValid(bag?.supplierId, ocr?.supplierId)
        val manufacturerId = pickBetterMpn(bag?.manufacturerId, ocr?.manufacturerId)
        val pkg = if (hasExactQr) {
            firstValid(bag?.suggestedPackage, ocr?.packageType)
        } else {
            firstValid(ocr?.packageType, bag?.suggestedPackage)
        }
        val category = when {
            hasExactQr && bag?.suggestedCategory != null && bag.suggestedCategory != PartCategory.OTHER -> bag.suggestedCategory
            ocr?.category != null && ocr.category != PartCategory.OTHER -> ocr.category
            bag?.suggestedCategory != null && bag.suggestedCategory != PartCategory.OTHER -> bag.suggestedCategory
            else -> QrPartParser.inferCategory("$manufacturerId ${ocr?.rawOcrText.orEmpty()}", pkg)
        }

        // 若二维码已直接解出可读参数（或纯二维码扫码无 OCR），优先保留二维码结果；否则用 OCR 印刷参数
        val qrNameIsReadable = !bag?.suggestedName.isNullOrBlank() &&
            !bag!!.suggestedName.all { it.isDigit() } &&
            bag.suggestedName != bag.manufacturerId &&
            !bag.suggestedName.startsWith("其他 ")

        val name = when {
            hasExactQr && qrNameIsReadable -> bag!!.suggestedName
            !ocr?.name.isNullOrBlank() -> ocr!!.name
            !bag?.suggestedName.isNullOrBlank() && !bag!!.suggestedName.all { it.isDigit() } -> bag.suggestedName
            manufacturerId.isNotBlank() -> manufacturerId
            supplierId.isNotBlank() -> "${category.label} $supplierId"
            else -> bag?.rawContent?.take(30).orEmpty()
        }

        val qty = bag?.quantity ?: ocr?.quantity
        val orderNo = firstValid(bag?.orderNo, ocr?.orderNo)

        val vendorParts = buildList {
            if (supplierId.startsWith("C")) add("立创商城")
            val brand = firstValid(ocr?.brand, bag?.vendorHint)
            if (brand.isNotBlank() && brand != "立创商城") add(brand)
            if (!ocr?.marking.isNullOrBlank()) add("丝印:${ocr!!.marking}")
        }

        return ScanParseResult.ComponentBag(
            rawContent = bag?.rawContent?.ifBlank { null } ?: ocr?.supplierId?.ifBlank { null } ?: ocr?.manufacturerId.orEmpty(),
            supplierId = supplierId,
            manufacturerId = manufacturerId,
            suggestedName = name,
            suggestedPackage = pkg,
            suggestedCategory = category,
            quantity = qty,
            orderNo = orderNo,
            vendorHint = vendorParts.joinToString(" | ")
        )
    }

    /**
     * 用立创官方商品数据覆盖规格/封装/分类/完整型号，保留原料袋扫码的数量与订单号。
     */
    fun applyOfficialLcsc(
        bag: ScanParseResult.ComponentBag,
        official: LcscOfficialPart
    ): ScanParseResult.ComponentBag {
        val vendorParts = buildList {
            add("立创商城")
            if (official.brand.isNotBlank()) add(official.brand)
        }
        return bag.copy(
            supplierId = official.productCode.ifBlank { bag.supplierId },
            manufacturerId = official.productModel.ifBlank { bag.manufacturerId },
            suggestedName = official.displayName.ifBlank { bag.suggestedName },
            suggestedPackage = official.packageType.ifBlank { bag.suggestedPackage },
            suggestedCategory = if (official.category != PartCategory.OTHER) official.category else bag.suggestedCategory,
            vendorHint = vendorParts.joinToString(" | ")
        )
    }

    private fun inferExplicitCategory(text: String): PartCategory? {
        return when {
            Regex("贴片电阻|金属膜电阻|碳膜电阻|合金电阻|排阻|电阻").containsMatchIn(text) -> PartCategory.RESISTOR
            Regex("贴片电容|陶瓷电容|电解电容|钽电容|独石电容|薄膜电容|电容").containsMatchIn(text) -> PartCategory.CAPACITOR
            Regex("贴片电感|功率电感|色环电感|磁珠|电感").containsMatchIn(text) -> PartCategory.INDUCTOR
            Regex("发光二极管|稳压二极管|肖特基|快恢复|TVS|ESD|二极管|LED").containsMatchIn(text) -> PartCategory.DIODE
            Regex("场效应管|MOS管|MOSFET|三极管|晶体管").containsMatchIn(text) -> PartCategory.TRANSISTOR
            Regex("晶振|振荡器|谐振器").containsMatchIn(text) -> PartCategory.CRYSTAL
            Regex("接插件|排针|排母|连接器|插座|端子|USB座|Type-C").containsMatchIn(text) -> PartCategory.CONNECTOR
            Regex("轻触开关|拨动开关|按键|微动开关").containsMatchIn(text) -> PartCategory.SWITCH
            Regex("模块|传感器|显示屏|OLED").containsMatchIn(text) -> PartCategory.MODULE
            Regex("芯片|单片机|MCU|稳压器|LDO|运放|放大器|逻辑IC|驱动IC").containsMatchIn(text) -> PartCategory.IC
            else -> null
        }
    }

    private fun extractBestSpecLine(lines: List<String>): String {
        // 寻找包含电子单位且不是型号/重量的行，如 "90kΩ ±0.25% 125mW" 或 "100R±1%"
        for (line in lines) {
            if (line.startsWith("型号") || line.startsWith("品牌") || line.startsWith("封装")) continue
            if (line.contains("KG", ignoreCase = true) || line.contains("QTY", ignoreCase = true)) continue
            if (line.matches(Regex("""^HoAR.*|^0[468]0[235]W.*|^CL\d{2}.*""", RegexOption.IGNORE_CASE))) continue
            if (elecSpecLineRegex.containsMatchIn(line)) {
                return line
            }
        }
        // 次选：包含阻值/容值缩写 + 精度或耐压，例如 "10K 1%" / "100nF 50V"
        for (line in lines) {
            if (line.startsWith("型号") || line.startsWith("品牌") || line.contains("QTY", ignoreCase = true)) continue
            if (Regex("""(?i)\d+(?:\.\d+)?\s*[kKmM]?\s*(?:±\s*\d+(?:\.\d+)?%|\d+%)""").containsMatchIn(line)) {
                return line
            }
        }
        return ""
    }

    private fun normalizeSpecDisplay(line: String): String {
        if (line.isBlank()) return ""
        var s = line.trim()
            .replace(Regex("""\s+"""), " ")
            .replace("± ", "±")
        // 把 "100R±1%" / "4.7kR" 等标准化为 "100Ω ±1%" / "4.7kΩ"
        s = s.replace(Regex("""(?i)(\d+(?:\.\d+)?)\s*([kKmM]?)R(?=[\s±%]|$)""")) { m ->
            "${m.groupValues[1]}${m.groupValues[2].lowercase()}Ω"
        }
        // OCR 有时会把 Ω 识别成 Q 或 O (如 "90kQ ±0.25%" / "90kO ±0.25%")
        s = s.replace(Regex("""(\d+(?:\.\d+)?)\s*([kKmM]?)[QO](?=\s*±|\s+\d|\s*$)""")) { m ->
            "${m.groupValues[1]}${m.groupValues[2].lowercase()}Ω"
        }
        s = s.replace("±", " ±").replace("  ±", " ±")
        return s.trim()
    }

    private fun pickBetterMpn(qrMpn: String?, ocrMpn: String?): String {
        val a = qrMpn?.trim().orEmpty()
        val b = ocrMpn?.trim().orEmpty()
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        // 二维码里的 MPN 通常不会被 "..." 截断
        return if (b.endsWith("...") || a.length >= b.length) a else b
    }

    private fun firstValid(vararg values: String?): String {
        for (v in values) {
            if (!v.isNullOrBlank()) return v.trim()
        }
        return ""
    }
}
