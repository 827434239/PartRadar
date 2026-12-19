package com.partradar.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCartCheckout
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.partradar.app.data.BackupManager
import com.partradar.app.ui.BomComparisonRow
import com.partradar.app.ui.BomStockStatus
import com.partradar.app.ui.BridgeUiState
import com.partradar.app.ui.theme.AmberWarn
import com.partradar.app.ui.theme.EmeraldOk
import com.partradar.app.ui.theme.RoseErr
import java.io.File

private enum class BomFilter(val label: String) {
    ALL("全部"),
    MISSING_OR_LOW("缺料/不足"),
    ENOUGH("已有够用"),
    UNSOLDERED("待焊"),
    SOLDERED("已焊")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectBomScreen(
    bridgeState: BridgeUiState,
    bomRows: List<BomComparisonRow>,
    isLoading: Boolean,
    onSyncBom: () -> Unit,
    onHighlightRow: (BomComparisonRow) -> Unit,
    onToggleSoldered: (BomComparisonRow, Boolean) -> Unit,
    onResetProgress: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    var filter by remember { mutableStateOf(BomFilter.ALL) }
    var showExportSheet by remember { mutableStateOf(false) }

    val filtered = remember(bomRows, filter) {
        when (filter) {
            BomFilter.ALL -> bomRows
            BomFilter.MISSING_OR_LOW -> bomRows.filter { it.status != BomStockStatus.ENOUGH }
            BomFilter.ENOUGH -> bomRows.filter { it.status == BomStockStatus.ENOUGH }
            BomFilter.UNSOLDERED -> bomRows.filter { !it.isSoldered }
            BomFilter.SOLDERED -> bomRows.filter { it.isSoldered }
        }
    }

    val enoughCount = remember(bomRows) { bomRows.count { it.status == BomStockStatus.ENOUGH } }
    val lowCount = remember(bomRows) { bomRows.count { it.status == BomStockStatus.LOW } }
    val missingCount = remember(bomRows) { bomRows.count { it.status == BomStockStatus.MISSING } }
    val shortageCount = lowCount + missingCount
    val solderedCount = remember(bomRows) { bomRows.count { it.isSoldered } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("嘉立创工程 BOM 对账", fontWeight = FontWeight.Bold)
                        Text(
                            text = if (bridgeState.projectName.isNotBlank())
                                "${bridgeState.projectName} ${bridgeState.pcbName}".trim()
                            else
                                bridgeState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (bomRows.isNotEmpty()) {
                        IconButton(onClick = { showExportSheet = true }) {
                            Icon(Icons.Default.ShoppingCartCheckout, contentDescription = "导出缺料采购单")
                        }
                    }
                    if (solderedCount > 0) {
                        IconButton(onClick = onResetProgress) {
                            Icon(Icons.Default.RestartAlt, contentDescription = "重置焊接进度")
                        }
                    }
                    IconButton(onClick = onSyncBom, enabled = !isLoading) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.CloudSync, contentDescription = "同步当前工程BOM")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (bomRows.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showExportSheet = true },
                    containerColor = if (shortageCount > 0) RoseErr else MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                    icon = { Icon(Icons.Default.ShoppingCartCheckout, contentDescription = null) },
                    text = {
                        Text(
                            if (shortageCount > 0) "导出缺料BOM (${shortageCount}种)"
                            else "按多套导出采购BOM"
                        )
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (bomRows.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SummaryPill("够用 $enoughCount", EmeraldOk, Modifier.weight(1f))
                    SummaryPill("不足 $lowCount", AmberWarn, Modifier.weight(1f))
                    SummaryPill("缺料 $missingCount", RoseErr, Modifier.weight(1f))
                    SummaryPill("已焊 $solderedCount/${bomRows.size}", MaterialTheme.colorScheme.primary, Modifier.weight(1.1f))
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BomFilter.entries.forEach { f ->
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = { Text(f.label) }
                        )
                    }
                }
            }

            if (bomRows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudSync,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                        )
                        Text(
                            text = "一键拉取嘉立创EDA当前 PCB 的 BOM",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "同步后自动对比你手机里的本地库存：\n• 一眼看清哪些电阻/电容已有、放在哪个盒子里\n• 一键导出缺料/不足采购单，直接导入立创商城下单\n• 点击任意物料直接让电脑嘉立创高亮待焊位号",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = onSyncBom, enabled = !isLoading) {
                            Text(if (isLoading) "同步中..." else "立即从嘉立创EDA同步 BOM")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.bomItem.groupKey }) { row ->
                        BomItemCard(
                            row = row,
                            onHighlight = { onHighlightRow(row) },
                            onToggleSoldered = { onToggleSoldered(row, true) }
                        )
                    }
                }
            }
        }
    }

    if (showExportSheet) {
        ShortageExportBottomSheet(
            projectName = bridgeState.projectName,
            bomRows = bomRows,
            onDismiss = { showExportSheet = false },
            onShowMessage = onShowMessage
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortageExportBottomSheet(
    projectName: String,
    bomRows: List<BomComparisonRow>,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var boardCount by remember { mutableIntStateOf(1) }

    val shortageItems = remember(bomRows, boardCount) {
        bomRows.mapNotNull { row ->
            val totalReq = row.bomItem.requiredQty * boardCount
            val buyQty = totalReq - row.stockQty
            if (buyQty > 0) {
                BackupManager.ShortageExportItem(
                    supplierId = row.bomItem.supplierId,
                    buyQty = buyQty,
                    value = row.bomItem.value,
                    footprint = row.bomItem.footprint,
                    manufacturerId = row.bomItem.manufacturerId,
                    designators = row.bomItem.designators,
                    totalRequired = totalReq,
                    stockQty = row.stockQty
                )
            } else {
                null
            }
        }
    }

    val safeProjectName = remember(projectName) {
        projectName.ifBlank { "嘉立创工程" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(24)
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val csv = BackupManager.toShortageBomCsv(shortageItems)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(csv.toByteArray(Charsets.UTF_8))
                }
                onShowMessage("已保存缺料采购单 CSV（共 ${shortageItems.size} 种，可直接导入立创配单）")
                onDismiss()
            }.onFailure { err ->
                onShowMessage("保存失败：${err.message}")
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "导出缺料采购单（立创配单格式）",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "选择预计焊接套数（自动按「单板需求 × 套数 - 现有库存」计算需补买数量）：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                listOf(1, 2, 3, 5, 10).forEach { count ->
                    FilterChip(
                        selected = boardCount == count,
                        onClick = { boardCount = count },
                        label = { Text("${count} 套板子") }
                    )
                }
            }

            if (shortageItems.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EmeraldOk.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "按 $boardCount 套计算，你手里现有库存全部够用，不需要补买任何元器件！",
                        color = EmeraldOk,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                val totalBuyPieces = shortageItems.sumOf { it.buyQty }
                Text(
                    text = "需补买 ${shortageItems.size} 种物料（合计 $totalBuyPieces 颗）：",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        shortageItems.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${item.supplierId.ifBlank { "无立创号" }} · ${item.value}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            if (item.footprint.isNotBlank()) append("${item.footprint} · ")
                                            append("总需 ${item.totalRequired}，现有 ${item.stockQty}")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = RoseErr.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "买 ${item.buyQty}",
                                        color = RoseErr,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            if (idx < shortageItems.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            }
                        }
                    }
                }

                // 按钮 1：直接分享 CSV（发微信文件传输助手 -> 电脑直接拖进立创BOM配单）
                Button(
                    onClick = {
                        shareShortageCsv(
                            context = context,
                            fileName = "${safeProjectName}_缺料采购单_${boardCount}套.csv",
                            csvContent = BackupManager.toShortageBomCsv(shortageItems),
                            onError = { onShowMessage("分享失败：$it") }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("分享 CSV 文件（发微信/电脑立创配单）", fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            saveCsvLauncher.launch("${safeProjectName}_缺料采购单_${boardCount}套.csv")
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("保存 CSV")
                    }
                    OutlinedButton(
                        onClick = {
                            val text = BackupManager.toShortageCopyText(
                                projectName = projectName,
                                boardCount = boardCount,
                                items = shortageItems
                            )
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("PartRadar Shortage BOM", text))
                            onShowMessage("已复制 ${shortageItems.size} 种缺料采购清单到剪贴板")
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("复制文字清单")
                    }
                }
            }
        }
    }
}

private fun shareShortageCsv(
    context: Context,
    fileName: String,
    csvContent: String,
    onError: (String) -> Unit
) {
    runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, fileName)
        file.writeText(csvContent, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享缺料采购单 CSV"))
    }.onFailure { err ->
        onError(err.message ?: "未知错误")
    }
}

@Composable
private fun SummaryPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.13f)
    ) {
        Box(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = color,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun BomItemCard(
    row: BomComparisonRow,
    onHighlight: () -> Unit,
    onToggleSoldered: () -> Unit
) {
    val item = row.bomItem
    val statusColor = when (row.status) {
        BomStockStatus.ENOUGH -> EmeraldOk
        BomStockStatus.LOW -> AmberWarn
        BomStockStatus.MISSING -> RoseErr
    }
    val statusLabel = when (row.status) {
        BomStockStatus.ENOUGH -> "库存够用 (${row.stockQty}/${item.requiredQty})"
        BomStockStatus.LOW -> "库存不足 (${row.stockQty}/${item.requiredQty})"
        BomStockStatus.MISSING -> "手里缺料 (需 ${item.requiredQty})"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (row.isSoldered)
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            else
                MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.value.ifBlank { item.supplierId },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = statusLabel,
                        color = statusColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (item.supplierId.isNotBlank()) TagBadge(item.supplierId, monospace = true)
                if (item.footprint.isNotBlank()) TagBadge(item.footprint)
                if (row.isSoldered) TagBadge("✓ 已焊")
            }

            val posLines = buildList {
                if (item.topDesignators.isNotEmpty()) add("顶层: ${item.topDesignators.joinToString(", ")}")
                if (item.bottomDesignators.isNotEmpty()) add("底层: ${item.bottomDesignators.joinToString(", ")}")
            }.joinToString(" ｜ ")
            Text(
                text = "焊盘位号：$posLines",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )

            row.matchedPart?.location?.takeIf { it.isNotBlank() }?.let { loc ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "存放位置：$loc",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onHighlight,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Highlight, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("在嘉立创高亮")
                }
                OutlinedButton(
                    onClick = onToggleSoldered,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (row.isSoldered) "撤销已焊" else "标记已焊")
                }
            }
        }
    }
}
