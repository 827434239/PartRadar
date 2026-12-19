package com.partradar.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.partradar.app.ui.BridgeUiState
import com.partradar.app.ui.theme.AmberWarn
import com.partradar.app.ui.theme.EmeraldOk
import com.partradar.app.ui.theme.RoseErr
import kotlinx.coroutines.launch
import java.io.File

private const val EMBEDDED_PLUGIN_ASSET = "lceda-part-radar.eext"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    bridgeState: BridgeUiState,
    totalPartCount: Int,
    onSaveBridgeUrl: (String) -> Unit,
    onTestConnection: () -> Unit,
    onScanPairingQr: () -> Unit,
    onExportJson: suspend () -> String,
    onExportCsv: suspend () -> String,
    onImportJson: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf(bridgeState.bridgeUrl) }

    LaunchedEffect(bridgeState.bridgeUrl) {
        if (bridgeState.bridgeUrl.isNotBlank() && urlInput != bridgeState.bridgeUrl) {
            urlInput = bridgeState.bridgeUrl
        }
    }

    val savePluginLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.assets.open(EMBEDDED_PLUGIN_ASSET).use { input ->
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        input.copyTo(output)
                    }
                }
                onShowMessage("已保存嘉立创插件 $EMBEDDED_PLUGIN_ASSET，传到电脑即可导入嘉立创EDA专业版")
            }.onFailure { onShowMessage("保存插件失败：${it.message}") }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val content = onExportJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                    onShowMessage("已导出 JSON 库存备份")
                }.onFailure { onShowMessage("导出失败：${it.message}") }
            }
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val content = onExportCsv()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                    onShowMessage("已导出 CSV 表格（可用 Excel 打开）")
                }.onFailure { onShowMessage("导出失败：${it.message}") }
            }
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        .orEmpty()
                    onImportJson(text)
                }.onFailure { onShowMessage("读取文件失败：${it.message}") }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("电脑联动与插件工具", fontWeight = FontWeight.Bold) })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Card 1: PC Bridge Connection
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "1. 嘉立创EDA 电脑桥接配对",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val iconColor = when {
                            bridgeState.edaConnected -> EmeraldOk
                            bridgeState.bridgeReachable -> AmberWarn
                            else -> RoseErr
                        }
                        Icon(
                            imageVector = if (bridgeState.edaConnected) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = iconColor
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = bridgeState.statusMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = iconColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Button(
                        onClick = onScanPairingQr,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("扫一扫电脑屏幕上的配对二维码")
                    }

                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("电脑桥接地址（同 Wi-Fi 局域网）") },
                        placeholder = { Text("http://192.168.1.100:18920") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onSaveBridgeUrl(urlInput) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("保存并测试")
                        }
                        OutlinedButton(
                            onClick = onTestConnection,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("刷新连接状态")
                        }
                    }
                }
            }

            // Card 2: Embedded EasyEDA Pro Plugin Export
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "2. 获取内置嘉立创EDA专业版插件",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "本 App 已直接内置嘉立创EDA专业版插件（$EMBEDDED_PLUGIN_ASSET），无需单独下载，一键发给电脑微信即可在嘉立创「高级 → 扩展管理器 → 导入扩展」中使用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = {
                            shareEmbeddedPlugin(
                                context = context,
                                onError = { onShowMessage("分享插件失败：$it") }
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("分享插件 (.eext) 到电脑微信 / QQ", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { savePluginLauncher.launch(EMBEDDED_PLUGIN_ASSET) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("保存 $EMBEDDED_PLUGIN_ASSET 到手机文件")
                    }
                }
            }

            // Card 3: Backup & Export
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "3. 本地库存备份与导出（共 $totalPartCount 种物料）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "所有元器件库存均保存在手机本地数据库，断网也完全可用；建议定期导出备份防止换机丢数据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { exportJsonLauncher.launch("partradar_backup.json") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("导出 JSON")
                        }
                        FilledTonalButton(
                            onClick = { exportCsvLauncher.launch("partradar_inventory.csv") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.TableChart, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("导出 Excel/CSV")
                        }
                    }

                    OutlinedButton(
                        onClick = { importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("从 JSON 备份恢复导入")
                    }
                }
            }

            // Card 4: Beginner-friendly 3-step guide
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("小白三步上手（免装 Node.js）", fontWeight = FontWeight.Bold)
                    Text("① 电脑双击运行 PartRadar-Bridge.exe，自动打开控制台网页（含配对二维码和插件一键下载）。", style = MaterialTheme.typography.bodySmall)
                    Text("② 嘉立创EDA专业版点「高级 → 扩展管理器 → 导入扩展」导入 lceda-part-radar.eext，在插件配置里勾选「允许外部交互」，打开 PCB 后点击顶部「立创料盘雷达 → 连接电脑桥接服务」。", style = MaterialTheme.typography.bodySmall)
                    Text("③ 手机和电脑连同一 Wi-Fi，扫码配对后即可一键对比工程 BOM、导出缺料采购单、手焊扫料实时高亮位号！", style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun shareEmbeddedPlugin(
    context: Context,
    onError: (String) -> Unit
) {
    runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outFile = File(exportDir, EMBEDDED_PLUGIN_ASSET)
        context.assets.open(EMBEDDED_PLUGIN_ASSET).use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, EMBEDDED_PLUGIN_ASSET)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享嘉立创EDA专业版插件 (.eext)"))
    }.onFailure { err ->
        onError(err.message ?: "未知错误")
    }
}
