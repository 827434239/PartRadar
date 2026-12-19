package com.partradar.app.bridge

import com.google.gson.JsonParser
import com.partradar.app.data.PartCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class LcscOfficialPart(
    val productCode: String,
    val productModel: String,
    val displayName: String,
    val packageType: String,
    val category: PartCategory,
    val brand: String,
    val rawDescription: String
)

/**
 * 通过立创商城公开商品详情接口按精准编号 (如 C5123603) 拉取 100% 官方标准参数，
 * 避免 OCR 误读阻值/容值/小数点。
 */
object LcscCatalogClient {

    suspend fun lookup(productCode: String): Result<LcscOfficialPart> = withContext(Dispatchers.IO) {
        runCatching {
            val code = productCode.trim().uppercase()
            require(code.matches(Regex("^C\\d{4,}$"))) { "无效的立创编号: $code" }

            val url = URL("https://wmsc.lcsc.com/ftps/wm/product/detail?productCode=$code")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 3500
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "application/json")
            }
            val body = try {
                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                if (stream != null) {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } else {
                    ""
                }
            } finally {
                conn.disconnect()
            }
            parseResponseJson(body) ?: throw IllegalStateException("未在立创查到 $code")
        }
    }

    fun parseResponseJson(jsonText: String): LcscOfficialPart? {
        if (jsonText.isBlank()) return null
        val root = JsonParser.parseString(jsonText).asJsonObject
        if (root.get("code")?.asInt != 200) return null
        val res = root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null

        val code = res.str("productCode").uppercase()
        if (code.isBlank()) return null

        val model = res.str("productModel")
        val nameEn = res.str("productNameEn")
        val keyAttrs = res.str("productKeyAttributes")
        val encap = res.str("encapStandard")
        val brand = res.str("brandNameEn")
        val parentCatalog = res.str("parentCatalogName")
        val catalogName = res.str("catalogName")

        val category = mapCatalogToCategory("$parentCatalog $catalogName $nameEn")
        val rawDesc = keyAttrs.ifBlank { nameEn }
        val cleanName = formatDisplayName(rawDesc, encap, model, code)

        return LcscOfficialPart(
            productCode = code,
            productModel = model,
            displayName = cleanName,
            packageType = encap,
            category = category,
            brand = brand,
            rawDescription = rawDesc
        )
    }

    private fun mapCatalogToCategory(text: String): PartCategory {
        val lower = text.lowercase()
        return when {
            lower.contains("resistor") || lower.contains("res ") -> PartCategory.RESISTOR
            lower.contains("capacitor") || lower.contains("cap ") -> PartCategory.CAPACITOR
            lower.contains("inductor") || lower.contains("ferrite") || lower.contains("choke") -> PartCategory.INDUCTOR
            lower.contains("diode") || lower.contains("led") || lower.contains("rectifier") || lower.contains("tvs") || lower.contains("esd") -> PartCategory.DIODE
            lower.contains("transistor") || lower.contains("mosfet") || lower.contains("bjt") || lower.contains("igbt") -> PartCategory.TRANSISTOR
            lower.contains("crystal") || lower.contains("oscillator") || lower.contains("resonator") -> PartCategory.CRYSTAL
            lower.contains("connector") || lower.contains("header") || lower.contains("usb") || lower.contains("terminal") -> PartCategory.CONNECTOR
            lower.contains("switch") || lower.contains("relay") || lower.contains("button") -> PartCategory.SWITCH
            lower.contains("sensor") || lower.contains("module") || lower.contains("display") -> PartCategory.MODULE
            lower.contains("ic") || lower.contains("microcontroller") || lower.contains("mcu") ||
                lower.contains("regulator") || lower.contains("amplifier") || lower.contains("power management") ||
                lower.contains("logic") || lower.contains("interface") || lower.contains("memory") ||
                lower.contains("driver") || lower.contains("embedded") -> PartCategory.IC
            else -> PartCategory.OTHER
        }
    }

    private fun formatDisplayName(rawDesc: String, encap: String, model: String, code: String): String {
        if (rawDesc.isBlank()) return model.ifBlank { code }
        var s = rawDesc.trim()
        // 去掉常见英文前缀 RES / CAP / IND，使参数更醒目（分类和封装已在下方独立徽章展示）
        s = s.replace(Regex("^(?:RES|CAP|IND)\\s+", RegexOption.IGNORE_CASE), "")
        if (encap.isNotBlank()) {
            s = s.replace(Regex("\\s+${Regex.escape(encap)}$", RegexOption.IGNORE_CASE), "")
        }
        return s.trim().ifBlank { model.ifBlank { code } }
    }

    private fun com.google.gson.JsonObject.str(key: String): String {
        val el = get(key) ?: return ""
        return if (el.isJsonNull) "" else el.asString.trim()
    }
}
