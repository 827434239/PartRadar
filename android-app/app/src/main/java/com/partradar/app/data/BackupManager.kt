package com.partradar.app.data

import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken

object BackupManager {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    data class BackupEnvelope(
        val app: String = "PartRadar",
        val version: Int = 1,
        val exportedAt: Long = System.currentTimeMillis(),
        val parts: List<PartEntity> = emptyList()
    )

    fun toJson(parts: List<PartEntity>): String {
        return gson.toJson(BackupEnvelope(parts = parts))
    }

    fun fromJson(json: String): List<PartEntity> {
        val trimmed = json.trim()
        if (trimmed.startsWith("[")) {
            val type = object : TypeToken<List<PartEntity>>() {}.type
            return gson.fromJson(trimmed, type) ?: emptyList()
        }
        val envelope = gson.fromJson(trimmed, BackupEnvelope::class.java)
        return envelope?.parts ?: emptyList()
    }

    fun toCsv(parts: List<PartEntity>): String {
        val sb = StringBuilder()
        // UTF-8 BOM for Excel on Windows
        sb.append('\uFEFF')
        sb.appendLine("立创编号,名称/参数,分类,封装,厂家型号,库存数量,预警阈值,存放位置,备注")
        for (p in parts) {
            val fields = listOf(
                p.supplierId,
                p.name,
                PartCategory.fromLabelOrName(p.category).label,
                p.packageType,
                p.manufacturerId,
                p.quantity.toString(),
                p.minAlert.toString(),
                p.location,
                p.note
            )
            sb.appendLine(fields.joinToString(",") { escapeCsv(it) })
        }
        return sb.toString()
    }

    data class ShortageExportItem(
        val supplierId: String,
        val buyQty: Int,
        val value: String,
        val footprint: String,
        val manufacturerId: String,
        val designators: List<String>,
        val totalRequired: Int,
        val stockQty: Int
    ) {
        val statusLabel: String
            get() = if (stockQty <= 0) "缺料" else "库存不足"
    }

    /**
     * 导出兼容「立创商城 BOM 配单」与 Excel 的缺料/不足采购单 CSV（带 UTF-8 BOM 防中文乱码）。
     */
    fun toShortageBomCsv(items: List<ShortageExportItem>): String {
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.appendLine("商品编号,采购数量,规格参数,封装,厂家型号,位号,总需求,现有库存,缺口状态")
        for (item in items) {
            val fields = listOf(
                item.supplierId,
                item.buyQty.toString(),
                item.value,
                item.footprint,
                item.manufacturerId,
                item.designators.joinToString(" "),
                item.totalRequired.toString(),
                item.stockQty.toString(),
                item.statusLabel
            )
            sb.appendLine(fields.joinToString(",") { escapeCsv(it) })
        }
        return sb.toString()
    }

    fun toShortageCopyText(
        projectName: String,
        boardCount: Int,
        items: List<ShortageExportItem>
    ): String {
        val sb = StringBuilder()
        val title = projectName.ifBlank { "当前嘉立创工程" }
        sb.appendLine("【$title】缺料采购清单（按 $boardCount 套板子计算，共 ${items.size} 种）")
        sb.appendLine("--------------------------------")
        items.forEachIndexed { idx, item ->
            val codePart = item.supplierId.ifBlank { "无立创编号" }
            val fpPart = item.footprint.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
            val stockHint = if (item.stockQty > 0) "（需${item.totalRequired}，现有${item.stockQty}）" else ""
            sb.appendLine("${idx + 1}. $codePart × ${item.buyQty}颗 | ${item.value}$fpPart$stockHint")
        }
        return sb.toString().trimEnd()
    }

    private fun escapeCsv(value: String): String {
        val needsQuote = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        if (!needsQuote) return value
        return "\"${value.replace("\"", "\"\"")}\""
    }
}
