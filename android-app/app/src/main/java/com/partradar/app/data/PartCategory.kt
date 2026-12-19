package com.partradar.app.data

enum class PartCategory(val label: String, val colorHex: Long) {
    RESISTOR("电阻", 0xFF0EA5E9),
    CAPACITOR("电容", 0xFFF59E0B),
    INDUCTOR("电感/磁珠", 0xFF8B5CF6),
    DIODE("二极管/LED", 0xFFEF4444),
    TRANSISTOR("三极管/MOS", 0xFF10B981),
    IC("IC芯片", 0xFF3B82F6),
    CRYSTAL("晶振", 0xFFEC4899),
    CONNECTOR("接插件/排针", 0xFF6366F1),
    SWITCH("开关/按键", 0xFF14B8A6),
    MODULE("模块/传感器", 0xFFF97316),
    OTHER("其他", 0xFF64748B);

    companion object {
        fun fromLabelOrName(raw: String): PartCategory {
            val cleaned = raw.trim()
            return entries.firstOrNull {
                it.name.equals(cleaned, ignoreCase = true) || it.label == cleaned
            } ?: OTHER
        }
    }
}

object CommonPackages {
    val presets = listOf(
        "0402",
        "0603",
        "0805",
        "1206",
        "直插(DIP)",
        "SOT-23",
        "SOT-223",
        "SOP-8",
        "TSSOP",
        "QFN",
        "LQFP",
        "TO-252",
        "SOD-123",
        "SMA",
        "排针/座子",
        "模块"
    )
}
