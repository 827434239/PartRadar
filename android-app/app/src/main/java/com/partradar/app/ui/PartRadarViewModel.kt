package com.partradar.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.partradar.app.bridge.BomItemDto
import com.partradar.app.bridge.BridgeClient
import com.partradar.app.bridge.HighlightRequest
import com.partradar.app.bridge.HighlightResponse
import com.partradar.app.bridge.LcscCatalogClient
import com.partradar.app.data.BackupManager
import com.partradar.app.data.PartCategory
import com.partradar.app.data.PartDatabase
import com.partradar.app.data.PartEntity
import com.partradar.app.data.SettingsStore
import com.partradar.app.parser.LabelOcrParser
import com.partradar.app.parser.PartDataSource
import com.partradar.app.parser.QrPartParser
import com.partradar.app.parser.ScanParseResult
import com.partradar.app.ui.components.CameraScanOutput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ScanMode {
    INVENTORY,
    SOLDER_LOCATE
}

enum class BomStockStatus {
    ENOUGH,
    LOW,
    MISSING
}

data class BomComparisonRow(
    val bomItem: BomItemDto,
    val matchedPart: PartEntity?,
    val stockQty: Int,
    val status: BomStockStatus,
    val isSoldered: Boolean
)

data class BridgeUiState(
    val bridgeUrl: String = "",
    val isChecking: Boolean = false,
    val bridgeReachable: Boolean = false,
    val edaConnected: Boolean = false,
    val projectName: String = "",
    val pcbName: String = "",
    val componentCount: Int = 0,
    val statusMessage: String = "未配对电脑桥接服务"
)

data class SolderScanFeedback(
    val scannedBag: ScanParseResult.ComponentBag,
    val localPart: PartEntity?,
    val response: HighlightResponse?,
    val error: String? = null,
    val isLoading: Boolean = false,
    val alreadyDeducted: Boolean = false,
    val solderedBomKey: String? = null
)

data class InventoryScanDraft(
    val existingPart: PartEntity?,
    val parsedBag: ScanParseResult.ComponentBag,
    val dataSource: PartDataSource = PartDataSource.QR_EXACT,
    val isLookingUpLcsc: Boolean = false
)

class PartRadarViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = PartDatabase.getInstance(application).partDao()
    private val settings = SettingsStore(application)
    private val bridgeClient = BridgeClient()

    val allParts: StateFlow<List<PartEntity>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bridgeUrlFlow: StateFlow<String> = settings.bridgeUrl
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val lastLocationFlow: StateFlow<String> = settings.lastLocation
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    private val _bridgeState = MutableStateFlow(BridgeUiState())
    val bridgeState: StateFlow<BridgeUiState> = _bridgeState.asStateFlow()

    private val _rawBom = MutableStateFlow<List<BomItemDto>>(emptyList())
    private val _solderedKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _bomLoading = MutableStateFlow(false)
    val bomLoading: StateFlow<Boolean> = _bomLoading.asStateFlow()

    private val _scanMode = MutableStateFlow(ScanMode.INVENTORY)
    val scanMode: StateFlow<ScanMode> = _scanMode.asStateFlow()

    private val _inventoryScanDraft = MutableStateFlow<InventoryScanDraft?>(null)
    val inventoryScanDraft: StateFlow<InventoryScanDraft?> = _inventoryScanDraft.asStateFlow()

    private val _solderFeedback = MutableStateFlow<SolderScanFeedback?>(null)
    val solderFeedback: StateFlow<SolderScanFeedback?> = _solderFeedback.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    val bomRows: StateFlow<List<BomComparisonRow>> = combine(
        _rawBom,
        allParts,
        _solderedKeys
    ) { bom, parts, soldered ->
        bom.map { item ->
            val matched = findMatchingLocalPart(item, parts)
            val stock = matched?.quantity ?: 0
            val status = when {
                matched == null || stock <= 0 -> BomStockStatus.MISSING
                stock < item.requiredQty -> BomStockStatus.LOW
                else -> BomStockStatus.ENOUGH
            }
            BomComparisonRow(
                bomItem = item,
                matchedPart = matched,
                stockQty = stock,
                status = status,
                isSoldered = soldered.contains(item.groupKey)
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            settings.bridgeUrl.collect { url ->
                _bridgeState.update { it.copy(bridgeUrl = url) }
                if (url.isNotBlank()) {
                    refreshBridgeStatus(url)
                }
            }
        }
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    private fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun setScanMode(mode: ScanMode) {
        _scanMode.value = mode
        if (mode == ScanMode.SOLDER_LOCATE && _bridgeState.value.bridgeUrl.isNotBlank()) {
            refreshBridgeStatus(_bridgeState.value.bridgeUrl)
        }
    }

    fun dismissInventoryDraft() {
        _inventoryScanDraft.value = null
    }

    fun dismissSolderFeedback() {
        _solderFeedback.value = null
    }

    fun saveBridgeUrl(rawUrl: String) {
        viewModelScope.launch {
            val normalized = SettingsStore.normalizeBridgeUrl(rawUrl)
            settings.saveBridgeUrl(normalized)
            if (normalized.isNotBlank()) {
                refreshBridgeStatus(normalized)
            } else {
                _bridgeState.value = BridgeUiState()
            }
        }
    }

    fun refreshBridgeStatus(overrideUrl: String? = null) {
        val url = overrideUrl ?: _bridgeState.value.bridgeUrl
        if (url.isBlank()) {
            _bridgeState.update {
                it.copy(
                    isChecking = false,
                    bridgeReachable = false,
                    edaConnected = false,
                    statusMessage = "请先扫描电脑桥接服务二维码或输入地址"
                )
            }
            return
        }
        viewModelScope.launch {
            _bridgeState.update { it.copy(isChecking = true) }
            bridgeClient.getStatus(url)
                .onSuccess { resp ->
                    _bridgeState.update {
                        it.copy(
                            bridgeUrl = url,
                            isChecking = false,
                            bridgeReachable = true,
                            edaConnected = resp.edaConnected,
                            projectName = resp.projectName,
                            pcbName = resp.pcbName,
                            componentCount = resp.componentCount,
                            statusMessage = if (resp.edaConnected) {
                                "已连接嘉立创EDA：${resp.projectName.ifBlank { "当前工程" }}"
                            } else {
                                "电脑桥接已连通，等待嘉立创EDA插件连接"
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _bridgeState.update {
                        it.copy(
                            bridgeUrl = url,
                            isChecking = false,
                            bridgeReachable = false,
                            edaConnected = false,
                            statusMessage = "无法连接电脑桥接：${err.message ?: "请检查同 Wi-Fi 及防火墙"}"
                        )
                    }
                }
        }
    }

    fun syncBomFromEda() {
        val url = _bridgeState.value.bridgeUrl
        if (url.isBlank()) {
            showToast("请先在「连接」页扫码配对电脑桥接服务")
            return
        }
        viewModelScope.launch {
            _bomLoading.value = true
            bridgeClient.fetchBom(url)
                .onSuccess { resp ->
                    _rawBom.value = resp.bom
                    _bridgeState.update {
                        it.copy(
                            bridgeReachable = true,
                            edaConnected = !resp.cached,
                            projectName = resp.projectName.ifBlank { it.projectName },
                            pcbName = resp.pcbName.ifBlank { it.pcbName },
                            componentCount = resp.totalComponents
                        )
                    }
                    showToast("已同步 ${resp.bom.size} 种物料（共 ${resp.totalComponents} 颗）")
                }
                .onFailure { err ->
                    showToast(err.message ?: "同步 BOM 失败")
                }
            _bomLoading.value = false
        }
    }

    fun onCameraScan(output: CameraScanOutput) {
        val barcode = output.barcodeRaw?.trim().orEmpty()
        val ocrText = output.ocrText?.trim().orEmpty()

        if (barcode.isEmpty() && ocrText.isEmpty()) {
            if (output.fromManualCapture) {
                showToast("未识别到文字或二维码，请把整个白色标签放进框内再试")
            }
            return
        }

        // 1. 先检查是否是电脑桥接配对码
        if (barcode.isNotEmpty()) {
            val qrParsed = QrPartParser.parse(barcode)
            if (qrParsed is ScanParseResult.PairingConfig) {
                saveBridgeUrl(qrParsed.hostUrl)
                showToast("已识别电脑桥接配对码：${qrParsed.hostUrl}")
                return
            }
        }

        // 2. 融合「二维码/条码」+「标签 OCR 印刷文字」
        val qrBag = if (barcode.isNotEmpty()) {
            QrPartParser.parse(barcode) as? ScanParseResult.ComponentBag
        } else {
            null
        }
        val ocrFields = if (ocrText.isNotEmpty()) {
            LabelOcrParser.parseOcrText(ocrText)
        } else {
            null
        }
        val mergedBag = LabelOcrParser.merge(qrBag, ocrFields)

        if (mergedBag.supplierId.isBlank() && mergedBag.manufacturerId.isBlank() && mergedBag.suggestedName.isBlank()) {
            if (output.fromManualCapture) {
                showToast("标签文字不够清晰，请靠近对焦后再点「拍标签识别」")
            }
            return
        }

        val initialSource = when {
            ocrFields != null && (qrBag == null || !qrBag.supplierId.startsWith("C")) -> PartDataSource.OCR_LABEL
            else -> PartDataSource.QR_EXACT
        }

        if (_scanMode.value == ScanMode.INVENTORY) {
            handleInventoryScan(mergedBag, initialSource = initialSource)
        } else {
            handleSolderLocateScan(mergedBag)
        }
    }

    fun onBarcodeScanned(rawText: String) {
        onCameraScan(CameraScanOutput(barcodeRaw = rawText, ocrText = null))
    }

    private fun handleInventoryScan(
        bag: ScanParseResult.ComponentBag,
        initialSource: PartDataSource = PartDataSource.QR_EXACT
    ) {
        viewModelScope.launch {
            val existing = findExistingInDb(bag)
            val shouldLookupLcsc = existing == null && bag.supplierId.matches(Regex("^C\\d{4,}$"))
            _inventoryScanDraft.value = InventoryScanDraft(
                existingPart = existing,
                parsedBag = bag,
                dataSource = initialSource,
                isLookingUpLcsc = shouldLookupLcsc
            )

            if (shouldLookupLcsc) {
                val targetCode = bag.supplierId
                LcscCatalogClient.lookup(targetCode)
                    .onSuccess { official ->
                        _inventoryScanDraft.update { current ->
                            if (current != null &&
                                current.existingPart == null &&
                                current.parsedBag.supplierId.equals(targetCode, ignoreCase = true)
                            ) {
                                current.copy(
                                    parsedBag = LabelOcrParser.applyOfficialLcsc(current.parsedBag, official),
                                    dataSource = PartDataSource.LCSC_OFFICIAL,
                                    isLookingUpLcsc = false
                                )
                            } else {
                                current
                            }
                        }
                    }
                    .onFailure {
                        _inventoryScanDraft.update { current ->
                            if (current != null &&
                                current.parsedBag.supplierId.equals(targetCode, ignoreCase = true)
                            ) {
                                current.copy(isLookingUpLcsc = false)
                            } else {
                                current
                            }
                        }
                    }
            }
        }
    }

    private fun handleSolderLocateScan(bag: ScanParseResult.ComponentBag) {
        val url = _bridgeState.value.bridgeUrl
        viewModelScope.launch {
            val localPart = findExistingInDb(bag)
            if (url.isBlank()) {
                _solderFeedback.value = SolderScanFeedback(
                    scannedBag = bag,
                    localPart = localPart,
                    response = null,
                    error = "尚未配对电脑桥接服务，请先扫描电脑端配对二维码"
                )
                return@launch
            }
            _solderFeedback.value = SolderScanFeedback(
                scannedBag = bag,
                localPart = localPart,
                response = null,
                isLoading = true
            )
            val req = HighlightRequest(
                supplierId = bag.supplierId.ifBlank { localPart?.supplierId.orEmpty() },
                manufacturerId = bag.manufacturerId.ifBlank { localPart?.manufacturerId.orEmpty() },
                value = localPart?.name.orEmpty().ifBlank { bag.suggestedName },
                footprint = localPart?.packageType.orEmpty().ifBlank { bag.suggestedPackage },
                zoom = true
            )
            bridgeClient.highlight(url, req)
                .onSuccess { resp ->
                    _solderFeedback.value = SolderScanFeedback(
                        scannedBag = bag,
                        localPart = localPart,
                        response = resp,
                        isLoading = false
                    )
                }
                .onFailure { err ->
                    _solderFeedback.value = SolderScanFeedback(
                        scannedBag = bag,
                        localPart = localPart,
                        response = null,
                        error = err.message ?: "高亮指令发送失败",
                        isLoading = false
                    )
                }
        }
    }

    fun highlightBomRowInEda(row: BomComparisonRow) {
        val url = _bridgeState.value.bridgeUrl
        if (url.isBlank()) {
            showToast("请先配对电脑桥接服务")
            return
        }
        viewModelScope.launch {
            val req = HighlightRequest(
                supplierId = row.bomItem.supplierId,
                manufacturerId = row.bomItem.manufacturerId,
                value = row.bomItem.value,
                footprint = row.bomItem.footprint,
                designators = row.bomItem.designators,
                zoom = true
            )
            bridgeClient.highlight(url, req)
                .onSuccess { resp ->
                    if (resp.matchedCount > 0) {
                        showToast("已在嘉立创高亮 ${resp.matchedCount} 颗：${resp.designators.joinToString(", ")}")
                    } else {
                        showToast(resp.message.ifBlank { "当前 PCB 未找到该位号" })
                    }
                }
                .onFailure { err ->
                    showToast(err.message ?: "高亮失败")
                }
        }
    }

    fun clearEdaHighlight() {
        val url = _bridgeState.value.bridgeUrl
        if (url.isBlank()) return
        viewModelScope.launch {
            bridgeClient.clearHighlight(url)
                .onSuccess { showToast("已清除嘉立创画布高亮") }
                .onFailure { showToast(it.message ?: "清除失败") }
        }
    }

    fun toggleSolderedFromScanner() {
        val feedback = _solderFeedback.value ?: return
        val count = feedback.response?.matchedCount ?: 0
        if (count <= 0) return

        viewModelScope.launch {
            if (!feedback.alreadyDeducted) {
                feedback.localPart?.let { part ->
                    dao.adjustQuantity(part.id, -count)
                }
                val supplierId = (feedback.response?.supplierId ?: feedback.scannedBag.supplierId).uppercase()
                val matchedBomKey = _rawBom.value.firstOrNull { item ->
                    (supplierId.isNotEmpty() && item.supplierId.equals(supplierId, ignoreCase = true)) ||
                        (feedback.response?.designators?.isNotEmpty() == true &&
                            item.designators.any { it in feedback.response.designators })
                }?.groupKey
                if (matchedBomKey != null) {
                    _solderedKeys.update { it + matchedBomKey }
                }
                val updatedPart = feedback.localPart?.let { dao.findById(it.id) }
                _solderFeedback.update {
                    it?.copy(
                        localPart = updatedPart,
                        alreadyDeducted = true,
                        solderedBomKey = matchedBomKey
                    )
                }
                showToast(
                    if (updatedPart != null) "已标记焊完，本地库存 -$count（剩余 ${updatedPart.quantity}）"
                    else "已标记该组 $count 颗焊完"
                )
            } else {
                feedback.localPart?.let { part ->
                    dao.adjustQuantity(part.id, count)
                }
                feedback.solderedBomKey?.let { key ->
                    _solderedKeys.update { it - key }
                }
                val updatedPart = feedback.localPart?.let { dao.findById(it.id) }
                _solderFeedback.update {
                    it?.copy(
                        localPart = updatedPart,
                        alreadyDeducted = false,
                        solderedBomKey = null
                    )
                }
                showToast(
                    if (updatedPart != null) "已撤销焊完标记，本地库存已恢复 +$count（剩余 ${updatedPart.quantity}）"
                    else "已撤销该组焊完标记"
                )
            }
        }
    }

    fun toggleBomRowSoldered(row: BomComparisonRow, deductStock: Boolean) {
        viewModelScope.launch {
            val key = row.bomItem.groupKey
            val currentlySoldered = _solderedKeys.value.contains(key)
            if (currentlySoldered) {
                _solderedKeys.update { it - key }
                if (deductStock && row.matchedPart != null) {
                    dao.adjustQuantity(row.matchedPart.id, row.bomItem.requiredQty)
                    showToast("已撤销焊完标记，库存已恢复 +${row.bomItem.requiredQty}")
                } else {
                    showToast("已撤销焊完标记")
                }
            } else {
                _solderedKeys.update { it + key }
                if (deductStock && row.matchedPart != null) {
                    dao.adjustQuantity(row.matchedPart.id, -row.bomItem.requiredQty)
                    showToast("已焊完并扣减库存 -${row.bomItem.requiredQty}")
                } else {
                    showToast("已标记焊完")
                }
            }
        }
    }

    fun resetSolderProgress() {
        _solderedKeys.value = emptySet()
        showToast("已重置当前工程焊接进度")
    }

    fun savePart(part: PartEntity) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val cleaned = part.copy(
                supplierId = part.supplierId.trim().uppercase(),
                manufacturerId = part.manufacturerId.trim(),
                name = part.name.trim(),
                packageType = part.packageType.trim(),
                location = part.location.trim(),
                note = part.note.trim(),
                updatedAt = now,
                createdAt = if (part.id == 0L) now else part.createdAt
            )
            if (cleaned.id == 0L) {
                dao.insert(cleaned)
                showToast("已入库：${cleaned.name.ifBlank { cleaned.supplierId }}")
            } else {
                dao.update(cleaned)
                showToast("已更新：${cleaned.name.ifBlank { cleaned.supplierId }}")
            }
            if (cleaned.location.isNotBlank()) {
                settings.saveLastLocation(cleaned.location)
            }
            _inventoryScanDraft.value = null
        }
    }

    fun adjustPartQuantity(partId: Long, delta: Int) {
        viewModelScope.launch {
            dao.adjustQuantity(partId, delta)
        }
    }

    fun deletePart(part: PartEntity) {
        viewModelScope.launch {
            dao.delete(part)
            showToast("已删除 ${part.name.ifBlank { part.supplierId }}")
        }
    }

    suspend fun exportJsonString(): String {
        return BackupManager.toJson(dao.getAllOnce())
    }

    suspend fun exportCsvString(): String {
        return BackupManager.toCsv(dao.getAllOnce())
    }

    fun importJsonString(json: String) {
        viewModelScope.launch {
            runCatching {
                val imported = BackupManager.fromJson(json)
                if (imported.isEmpty()) throw IllegalArgumentException("备份文件中没有元器件记录")
                val normalized = imported.map {
                    it.copy(
                        id = 0L,
                        supplierId = it.supplierId.trim().uppercase(),
                        category = PartCategory.fromLabelOrName(it.category).name,
                        updatedAt = System.currentTimeMillis()
                    )
                }
                dao.insertAll(normalized)
                showToast("成功导入 ${normalized.size} 条元器件库存")
            }.onFailure { err ->
                showToast("导入失败：${err.message}")
            }
        }
    }

    private suspend fun findExistingInDb(bag: ScanParseResult.ComponentBag): PartEntity? {
        if (bag.supplierId.isNotBlank()) {
            dao.findBySupplierId(bag.supplierId)?.let { return it }
        }
        if (bag.manufacturerId.isNotBlank()) {
            dao.findByManufacturerId(bag.manufacturerId)?.let { return it }
        }
        if (bag.rawContent.isNotBlank()) {
            dao.findByQrRaw(bag.rawContent)?.let { return it }
        }
        return null
    }

    private fun findMatchingLocalPart(item: BomItemDto, parts: List<PartEntity>): PartEntity? {
        if (item.supplierId.isNotBlank()) {
            parts.firstOrNull { it.supplierId.equals(item.supplierId, ignoreCase = true) }?.let { return it }
        }
        if (item.manufacturerId.isNotBlank()) {
            parts.firstOrNull {
                it.manufacturerId.equals(item.manufacturerId, ignoreCase = true) ||
                    it.name.equals(item.manufacturerId, ignoreCase = true)
            }?.let { return it }
        }
        val normVal = normalizeValue(item.value)
        val normFp = normalizeFp(item.footprint)
        if (normVal.isNotBlank()) {
            return parts.firstOrNull { p ->
                val sameVal = normalizeValue(p.name).contains(normVal) || normVal == normalizeValue(p.name)
                val sameFp = normFp.isBlank() || normalizeFp(p.packageType) == normFp
                sameVal && sameFp
            }
        }
        return null
    }

    private fun normalizeValue(s: String): String =
        s.lowercase().replace("ω", "").replace("ohm", "").replace(" ", "")

    private fun normalizeFp(s: String): String =
        Regex("(0201|0402|0603|0805|1206|SOT-?23|SOP-?8|TSSOP|QFN|LQFP)")
            .find(s.uppercase())?.value?.replace("-", "") ?: s.uppercase().trim()
}
