package com.partradar.app

import com.partradar.app.bridge.LcscCatalogClient
import com.partradar.app.data.BackupManager
import com.partradar.app.data.PartCategory
import com.partradar.app.parser.LabelOcrParser
import com.partradar.app.parser.QrPartParser
import com.partradar.app.parser.ScanParseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPartParserTest {

    @Test
    fun parsesLcscUnquotedBagQrCode() {
        val raw = "{pbn:PICK240501001,on:SO240501001,pc:C25804,pm:0603WAF1002T5E,qty:100,mc:UNI-ROYAL}"
        val result = QrPartParser.parse(raw)
        assertTrue(result is ScanParseResult.ComponentBag)
        val bag = result as ScanParseResult.ComponentBag
        assertEquals("C25804", bag.supplierId)
        assertEquals("0603WAF1002T5E", bag.manufacturerId)
        assertEquals("0603", bag.suggestedPackage)
        assertEquals(PartCategory.RESISTOR, bag.suggestedCategory)
        assertEquals(100, bag.quantity)
        assertEquals("10kΩ 1% 贴片电阻", bag.suggestedName)
    }

    @Test
    fun parsesSamsungCapacitorBagQrCode() {
        val raw = "{pc:C14663,pm:CL10B104KB8NNNC,qty:50}"
        val result = QrPartParser.parse(raw) as ScanParseResult.ComponentBag
        assertEquals("C14663", result.supplierId)
        assertEquals("0603", result.suggestedPackage)
        assertEquals(PartCategory.CAPACITOR, result.suggestedCategory)
        assertEquals("100nF X7R 贴片电容", result.suggestedName)
        assertEquals(50, result.quantity)
    }

    @Test
    fun parsesPairingQrCode() {
        val raw = """{"app":"partradar","host":"http://192.168.1.88:18920"}"""
        val result = QrPartParser.parse(raw)
        assertTrue(result is ScanParseResult.PairingConfig)
        assertEquals("http://192.168.1.88:18920", (result as ScanParseResult.PairingConfig).hostUrl)
    }

    @Test
    fun parsesRealTaobaoBagPhotoOcrAndBarcode() {
        val taobaoOcr = """
            序号: 14
            58749
            型号: 0603WAF1000T5E
            100R±1%
            品牌: UNI-ROYAL(厚声集团)
            标识: 01A
            封装: 0603
            A92-06-27 总数量: 50
        """.trimIndent()

        val qrBag = QrPartParser.parse("58749") as ScanParseResult.ComponentBag
        val ocrFields = LabelOcrParser.parseOcrText(taobaoOcr)
        val merged = LabelOcrParser.merge(qrBag, ocrFields)

        assertEquals("0603WAF1000T5E", merged.manufacturerId)
        assertEquals("0603", merged.suggestedPackage)
        assertEquals(PartCategory.RESISTOR, merged.suggestedCategory)
        assertEquals(50, merged.quantity)
        assertEquals("100Ω ±1% 电阻", merged.suggestedName)
        assertTrue(merged.vendorHint.contains("UNI-ROYAL"))
        assertTrue(merged.vendorHint.contains("丝印:01A"))
    }

    @Test
    fun parsesRealLcscBagPhotoOcrAndQrFusion() {
        val lcscOcr = """
            0834-B-D02-036 QTY:10个
            C5123603 BD 贴片电阻
            90kΩ ±0.25% 125mW
            0805
            HoAR0805-1/8W-90KR-0.25...
            Milliohm(毫欧) SO2401010001
            0.00029KG 097/2F
        """.trimIndent()

        val qrBag = QrPartParser.parse("{pc:C5123603,pm:HoAR0805-1/8W-90KR-0.25%,qty:10,on:SO2401010001}") as ScanParseResult.ComponentBag
        val ocrFields = LabelOcrParser.parseOcrText(lcscOcr)
        val merged = LabelOcrParser.merge(qrBag, ocrFields)

        assertEquals("C5123603", merged.supplierId)
        assertEquals("0805", merged.suggestedPackage)
        assertEquals(PartCategory.RESISTOR, merged.suggestedCategory)
        assertEquals(10, merged.quantity)
        assertEquals("90kΩ ±0.25% 125mW", merged.suggestedName)
        assertEquals("HoAR0805-1/8W-90KR-0.25%", merged.manufacturerId)
        assertTrue(merged.vendorHint.contains("Milliohm"))
    }

    @Test
    fun parsesOfficialLcscApiJsonForC5123603() {
        val sampleJson = """
            {
              "code": 200,
              "result": {
                "productCode": "C5123603",
                "productModel": "HoAR0805-1/8W-90KR-0.25%-TCR50",
                "productNameEn": "RES 90kΩ ±0.25% 1/8W 0805",
                "productKeyAttributes": "RES 90kΩ ±0.25% 1/8W 0805",
                "parentCatalogName": "Resistors",
                "catalogName": "Chip Resistor - Surface Mount",
                "brandNameEn": "Milliohm",
                "encapStandard": "0805"
              }
            }
        """.trimIndent()

        val official = LcscCatalogClient.parseResponseJson(sampleJson)!!
        val qrBag = QrPartParser.parse("{pc:C5123603,pm:HoAR0805-1/8W-90KR-0.25%,qty:10}") as ScanParseResult.ComponentBag
        val finalBag = LabelOcrParser.applyOfficialLcsc(qrBag, official)

        assertEquals("C5123603", finalBag.supplierId)
        assertEquals("90kΩ ±0.25% 1/8W", finalBag.suggestedName)
        assertEquals("0805", finalBag.suggestedPackage)
        assertEquals(PartCategory.RESISTOR, finalBag.suggestedCategory)
        assertEquals(10, finalBag.quantity)
        assertEquals("HoAR0805-1/8W-90KR-0.25%-TCR50", finalBag.manufacturerId)
        assertTrue(finalBag.vendorHint.contains("Milliohm"))
    }

    @Test
    fun generatesShortageBomCsvAndCopyText() {
        val items = listOf(
            BackupManager.ShortageExportItem(
                supplierId = "C25804",
                buyQty = 6,
                value = "10kΩ 1%",
                footprint = "0603",
                manufacturerId = "0603WAF1002T5E",
                designators = listOf("R1", "R2", "R3"),
                totalRequired = 10,
                stockQty = 4
            ),
            BackupManager.ShortageExportItem(
                supplierId = "C14663",
                buyQty = 5,
                value = "100nF X7R",
                footprint = "0603",
                manufacturerId = "CL10B104KB8NNNC",
                designators = listOf("C1", "C2"),
                totalRequired = 5,
                stockQty = 0
            )
        )

        val csv = BackupManager.toShortageBomCsv(items)
        assertTrue(csv.startsWith("\uFEFF商品编号,采购数量,规格参数"))
        assertTrue(csv.contains("C25804,6,10kΩ 1%,0603,0603WAF1002T5E,R1 R2 R3,10,4,库存不足"))
        assertTrue(csv.contains("C14663,5,100nF X7R,0603,CL10B104KB8NNNC,C1 C2,5,0,缺料"))

        val copyText = BackupManager.toShortageCopyText("测试板", 2, items)
        assertTrue(copyText.contains("按 2 套板子计算"))
        assertTrue(copyText.contains("C25804 × 6颗"))
    }
}
