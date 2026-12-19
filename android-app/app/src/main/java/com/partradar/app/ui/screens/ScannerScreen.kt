package com.partradar.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.partradar.app.data.PartCategory
import com.partradar.app.data.PartEntity
import com.partradar.app.parser.PartDataSource
import com.partradar.app.ui.BridgeUiState
import com.partradar.app.ui.InventoryScanDraft
import com.partradar.app.ui.ScanMode
import com.partradar.app.ui.SolderScanFeedback
import com.partradar.app.ui.components.CameraQrScanner
import com.partradar.app.ui.components.CameraScanOutput
import com.partradar.app.ui.components.PartEditorSheet
import com.partradar.app.ui.theme.AmberWarn
import com.partradar.app.ui.theme.CyanBright
import com.partradar.app.ui.theme.EmeraldOk
import com.partradar.app.ui.theme.RoseErr

@Composable
fun ScannerScreen(
    scanMode: ScanMode,
    bridgeState: BridgeUiState,
    lastLocation: String,
    inventoryDraft: InventoryScanDraft?,
    solderFeedback: SolderScanFeedback?,
    onSelectMode: (ScanMode) -> Unit,
    onCameraScan: (CameraScanOutput) -> Unit,
    onManualCodeInput: (String) -> Unit,
    onDismissInventoryDraft: () -> Unit,
    onSavePart: (PartEntity) -> Unit,
    onQuickAddQuantity: (Long, Int) -> Unit,
    onDismissSolderFeedback: () -> Unit,
    onConfirmSoldered: () -> Unit,
    onClearHighlight: () -> Unit,
    onRefreshBridge: () -> Unit
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var torchEnabled by remember { mutableStateOf(false) }
    var captureNonce by remember { mutableIntStateOf(0) }
    var resetCooldownNonce by remember { mutableIntStateOf(0) }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualInput by remember { mutableStateOf("") }
    var fullEditPart by remember { mutableStateOf<PartEntity?>(null) }

    val scannerPaused = inventoryDraft != null ||
        fullEditPart != null ||
        showManualDialog ||
        (scanMode == ScanMode.SOLDER_LOCATE && solderFeedback != null)

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPermission) {
            CameraQrScanner(
                paused = scannerPaused,
                torchEnabled = torchEnabled,
                captureNonce = captureNonce,
                resetCooldownNonce = resetCooldownNonce,
                ignore1DBarcode = scanMode == ScanMode.SOLDER_LOCATE,
                reticleColor = if (scanMode == ScanMode.SOLDER_LOCATE) EmeraldOk else CyanBright,
                onScanResult = onCameraScan,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "需要相机权限以识别元器件标签与二维码",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("授权相机权限")
                    }
                }
            }
        }

        // Top overlay controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = scanMode == ScanMode.INVENTORY,
                    onClick = { onSelectMode(ScanMode.INVENTORY) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = { Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(18.dp)) }
                ) {
                    Text("盘点入库")
                }
                SegmentedButton(
                    selected = scanMode == ScanMode.SOLDER_LOCATE,
                    onClick = { onSelectMode(ScanMode.SOLDER_LOCATE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = { Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp)) }
                ) {
                    Text("焊接亮位号")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dotColor = when {
                            scanMode == ScanMode.INVENTORY -> CyanBright
                            bridgeState.edaConnected -> EmeraldOk
                            bridgeState.bridgeReachable -> AmberWarn
                            else -> RoseErr
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                scanMode == ScanMode.INVENTORY -> "框住整张标签自动读码+读字"
                                bridgeState.edaConnected -> "已连嘉立创：${bridgeState.projectName.ifBlank { "当前PCB" }}"
                                bridgeState.bridgeReachable -> "桥接已通，请在嘉立创点连接"
                                else -> "未连接电脑桥接（可扫电脑配对码）"
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalIconButton(onClick = { showManualDialog = true }) {
                        Icon(Icons.Default.Keyboard, contentDescription = "手动输入")
                    }
                    FilledTonalIconButton(onClick = { torchEnabled = !torchEnabled }) {
                        Icon(
                            if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "补光灯"
                        )
                    }
                }
            }
        }

        // Bottom overlay
        when {
            // 1. 盘点入库：新物料弹出「极简一键确认入库」卡片（免翻长表单！）
            scanMode == ScanMode.INVENTORY && inventoryDraft != null && inventoryDraft.existingPart == null -> {
                QuickConfirmNewPartCard(
                    draft = inventoryDraft,
                    defaultLocation = lastLocation,
                    onQuickSave = onSavePart,
                    onRescan = {
                        resetCooldownNonce += 1
                        captureNonce += 1
                    },
                    onOpenFullEditor = { preparedEntity ->
                        fullEditPart = preparedEntity
                        onDismissInventoryDraft()
                    },
                    onDismiss = {
                        resetCooldownNonce += 1
                        onDismissInventoryDraft()
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(14.dp)
                )
            }

            // 2. 焊接定位反馈卡片
            scanMode == ScanMode.SOLDER_LOCATE && solderFeedback != null -> {
                SolderFeedbackCard(
                    feedback = solderFeedback,
                    onRescan = {
                        resetCooldownNonce += 1
                        captureNonce += 1
                    },
                    onConfirmSoldered = onConfirmSoldered,
                    onClearHighlight = onClearHighlight,
                    onDismiss = {
                        resetCooldownNonce += 1
                        onDismissSolderFeedback()
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(16.dp)
                )
            }

            // 3. 默认底部操作：大号「拍标签全识别」按钮（支持立创 & 淘宝无二维码标签）
            else -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (scanMode == ScanMode.SOLDER_LOCATE && !bridgeState.edaConnected) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "未连嘉立创EDA：请先启动 pc-bridge 并在嘉立创点连接",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onRefreshBridge, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Refresh, contentDescription = "刷新")
                                }
                            }
                        }
                    }

                    ExtendedFloatingActionButton(
                        onClick = { captureNonce += 1 },
                        containerColor = if (scanMode == ScanMode.SOLDER_LOCATE) EmeraldOk else MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        icon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                        text = {
                            Text(
                                if (scanMode == ScanMode.SOLDER_LOCATE) "拍标签亮位号"
                                else "拍标签全识别（立创/淘宝通用）"
                            )
                        }
                    )
                }
            }
        }
    }

    // 库存中已有相同料号时的快速弹窗
    inventoryDraft?.existingPart?.let { existing ->
        val addQty = inventoryDraft.parsedBag.quantity ?: 10
        AlertDialog(
            onDismissRequest = onDismissInventoryDraft,
            title = { Text("库存中已有此元器件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = existing.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (existing.supplierId.isNotBlank()) {
                        Text("立创编号：${existing.supplierId}", fontFamily = FontFamily.Monospace)
                    }
                    if (existing.packageType.isNotBlank()) {
                        Text("封装：${existing.packageType}")
                    }
                    Text("当前库存：${existing.quantity} 颗", fontWeight = FontWeight.SemiBold, color = EmeraldOk)
                    Text("存放位置：${existing.location.ifBlank { "未填写" }}")
                    if (inventoryDraft.parsedBag.quantity != null) {
                        Text(
                            "本袋标签识别数量：${inventoryDraft.parsedBag.quantity} 颗",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onQuickAddQuantity(existing.id, addQty)
                        onDismissInventoryDraft()
                    }
                ) {
                    Text("入库 +$addQty 颗")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            onQuickAddQuantity(existing.id, -1)
                            onDismissInventoryDraft()
                        }
                    ) {
                        Text("领用 -1")
                    }
                    TextButton(
                        onClick = {
                            fullEditPart = existing
                            onDismissInventoryDraft()
                        }
                    ) {
                        Text("编辑")
                    }
                    TextButton(onClick = onDismissInventoryDraft) {
                        Text("关闭")
                    }
                }
            }
        )
    }

    fullEditPart?.let { target ->
        PartEditorSheet(
            initialPart = target,
            title = if (target.id == 0L) "修改新物料详情" else "编辑库存元器件",
            defaultLocationHint = lastLocation,
            onDismiss = { fullEditPart = null },
            onSave = {
                onSavePart(it)
                fullEditPart = null
            }
        )
    }

    if (showManualDialog) {
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("手动输入立创编号 / 二维码内容") },
            text = {
                OutlinedTextField(
                    value = manualInput,
                    onValueChange = { manualInput = it },
                    placeholder = { Text("例如 C5123603 或 {pc:C25804,pm:0603WAF1002T5E,qty:100}") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = manualInput.isNotBlank(),
                    onClick = {
                        val text = manualInput.trim()
                        manualInput = ""
                        showManualDialog = false
                        onManualCodeInput(text)
                    }
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun QuickConfirmNewPartCard(
    draft: InventoryScanDraft,
    defaultLocation: String,
    onQuickSave: (PartEntity) -> Unit,
    onRescan: () -> Unit,
    onOpenFullEditor: (PartEntity) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bag = draft.parsedBag
    val draftKey = bag.rawContent.ifBlank { bag.supplierId.ifBlank { bag.manufacturerId } }
    var qty by remember(draftKey) { mutableIntStateOf(bag.quantity ?: 10) }
    var location by remember(draftKey) { mutableStateOf(defaultLocation) }
    LaunchedEffect(bag.quantity) {
        bag.quantity?.let { qty = it }
    }

    val preparedEntity = PartEntity(
        supplierId = bag.supplierId,
        manufacturerId = bag.manufacturerId,
        name = bag.suggestedName.ifBlank { bag.manufacturerId.ifBlank { bag.supplierId } },
        category = bag.suggestedCategory.name,
        packageType = bag.suggestedPackage,
        quantity = qty,
        location = location,
        note = listOfNotNull(
            bag.vendorHint.takeIf { it.isNotBlank() },
            bag.orderNo.takeIf { it.isNotBlank() }?.let { "单号:$it" }
        ).joinToString(" | "),
        qrRaw = bag.rawContent
    )

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (draft.isLookingUpLcsc) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在拉取立创官方精准参数 (${bag.supplierId})...",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    val (badgeText, badgeColor) = when (draft.dataSource) {
                        PartDataSource.LCSC_OFFICIAL -> "立创官方精准数据（零误识）" to EmeraldOk
                        PartDataSource.QR_EXACT -> "二维码精确解析（离线）" to EmeraldOk
                        PartDataSource.OCR_LABEL -> "标签 OCR 识别 · 建议核对数值" to AmberWarn
                    }
                    Icon(
                        imageVector = if (draft.dataSource == PartDataSource.OCR_LABEL) Icons.Default.AutoAwesome else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelLarge,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
                TextButton(onClick = onRescan) {
                    Icon(Icons.Default.Refresh, contentDescription = "重新识别", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("重识别")
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "取消", modifier = Modifier.size(18.dp))
                }
            }

            // 核心参数名称
            Text(
                text = preparedEntity.name.ifBlank { "未识别到名称（可点修改详情补充）" },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            // 自动提取的标签行：分类 · 封装 · 立创编号
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                TagBadge(PartCategory.fromLabelOrName(preparedEntity.category).label)
                if (preparedEntity.packageType.isNotBlank()) TagBadge("封装 ${preparedEntity.packageType}")
                if (preparedEntity.supplierId.isNotBlank()) TagBadge(preparedEntity.supplierId, monospace = true)
            }

            // 厂家型号 + 品牌/丝印
            val subInfo = listOfNotNull(
                preparedEntity.manufacturerId.takeIf { it.isNotBlank() }?.let { "型号: $it" },
                preparedEntity.note.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            if (subInfo.isNotBlank()) {
                Text(
                    text = subInfo,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 数量快捷微调 + 存放位置（一行搞定）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("存放位置（可选）") },
                    placeholder = { Text("如 电阻盒A") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = { qty = (qty - 1).coerceAtLeast(1) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "-1", modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "${qty}颗",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                        IconButton(
                            onClick = { qty += 1 },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "+1", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // 底部双按钮：修改详情 / 直接入库
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onOpenFullEditor(preparedEntity) },
                    modifier = Modifier.weight(0.85f)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("修改详情")
                }
                Button(
                    onClick = { onQuickSave(preparedEntity) },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldOk),
                    modifier = Modifier.weight(1.25f)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("直接入库", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SolderFeedbackCard(
    feedback: SolderScanFeedback,
    onRescan: () -> Unit,
    onConfirmSoldered: () -> Unit,
    onClearHighlight: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = feedback.localPart?.name?.ifBlank { null }
                            ?: feedback.scannedBag.suggestedName.ifBlank { feedback.scannedBag.supplierId },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val meta = listOfNotNull(
                        feedback.scannedBag.supplierId.takeIf { it.isNotBlank() },
                        (feedback.localPart?.packageType ?: feedback.scannedBag.suggestedPackage)
                            .takeIf { it.isNotBlank() },
                        feedback.localPart?.let { "本地库存 ${it.quantity} 颗" }
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = onRescan) {
                    Icon(Icons.Default.Refresh, contentDescription = "重新识别", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("重识别")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
                }
            }

            when {
                feedback.isLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("正在向嘉立创EDA发送高亮指令...")
                    }
                }

                feedback.error != null -> {
                    Text(
                        text = feedback.error,
                        color = RoseErr,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                feedback.response != null -> {
                    val resp = feedback.response
                    if (resp.matchedCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = EmeraldOk.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "已在嘉立创 PCB 高亮 ${resp.matchedCount} 处焊盘！",
                                    color = EmeraldOk,
                                    fontWeight = FontWeight.Bold
                                )
                                if (resp.topDesignators.isNotEmpty()) {
                                    Text(
                                        text = "顶层 (${resp.topDesignators.size})：${resp.topDesignators.joinToString(", ")}",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (resp.bottomDesignators.isNotEmpty()) {
                                    Text(
                                        text = "底层 (${resp.bottomDesignators.size})：${resp.bottomDesignators.joinToString(", ")}",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (feedback.alreadyDeducted) {
                                FilledTonalButton(
                                    onClick = onConfirmSoldered,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("撤销已焊 (+${resp.matchedCount})")
                                }
                            } else {
                                Button(
                                    onClick = onConfirmSoldered,
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldOk),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("焊完扣库存 (-${resp.matchedCount})")
                                }
                            }
                            OutlinedButton(onClick = onDismiss) {
                                Text("扫下一袋")
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = AmberWarn.copy(alpha = 0.16f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "当前嘉立创工程未用到此物料（避免拿错料！）",
                                color = AmberWarn,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                        FilledTonalButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                            Text("继续扫下一袋")
                        }
                    }
                }
            }

            if (!feedback.isLoading && feedback.response == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(onClick = onRescan, modifier = Modifier.weight(1f)) {
                        Text("重试高亮")
                    }
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("扫下一袋")
                    }
                }
            }
        }
    }
}
