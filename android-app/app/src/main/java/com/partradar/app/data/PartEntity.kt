package com.partradar.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "parts",
    indices = [
        Index(value = ["supplierId"]),
        Index(value = ["manufacturerId"]),
        Index(value = ["qrRaw"])
    ]
)
data class PartEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** 立创商城编号，例如 C25804 */
    val supplierId: String = "",
    /** 厂家型号 MPN，例如 0603WAF1002T5E */
    val manufacturerId: String = "",
    /** 元件名称或阻值/容值，例如 10kΩ 1% / 100nF 50V X7R */
    val name: String = "",
    /** 分类枚举名，见 PartCategory */
    val category: String = PartCategory.OTHER.name,
    /** 封装，例如 0603 / SOT-23 / SOP-8 */
    val packageType: String = "",
    /** 当前库存数量 */
    val quantity: Int = 0,
    /** 低库存预警阈值 */
    val minAlert: Int = 5,
    /** 存放位置，例如 样本本-电阻 / 元件盒A-3格 */
    val location: String = "",
    /** 备注（功率、耐压、精度、来源等） */
    val note: String = "",
    /** 原始扫码内容，方便二次扫码秒速定位 */
    val qrRaw: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
