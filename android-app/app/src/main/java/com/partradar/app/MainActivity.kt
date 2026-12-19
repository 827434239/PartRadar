package com.partradar.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.partradar.app.ui.PartRadarViewModel
import com.partradar.app.ui.ScanMode
import com.partradar.app.ui.screens.InventoryScreen
import com.partradar.app.ui.screens.ProjectBomScreen
import com.partradar.app.ui.screens.ScannerScreen
import com.partradar.app.ui.screens.SettingsScreen
import com.partradar.app.ui.theme.PartRadarTheme
import kotlinx.coroutines.launch

private enum class AppTab(val label: String) {
    INVENTORY("库存"),
    SCANNER("扫码"),
    PROJECT("工程BOM"),
    CONNECT("连接")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PartRadarTheme {
                PartRadarApp()
            }
        }
    }
}

@Composable
private fun PartRadarApp(vm: PartRadarViewModel = viewModel()) {
    var activeTab by remember { mutableStateOf(AppTab.INVENTORY) }
    val parts by vm.allParts.collectAsState()
    val lastLocation by vm.lastLocationFlow.collectAsState()
    val bridgeState by vm.bridgeState.collectAsState()
    val bomRows by vm.bomRows.collectAsState()
    val bomLoading by vm.bomLoading.collectAsState()
    val scanMode by vm.scanMode.collectAsState()
    val inventoryDraft by vm.inventoryScanDraft.collectAsState()
    val solderFeedback by vm.solderFeedback.collectAsState()
    val toastMessage by vm.toastMessage.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(toastMessage) {
        toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.consumeToast()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = activeTab == AppTab.INVENTORY,
                    onClick = { activeTab = AppTab.INVENTORY },
                    icon = { Icon(Icons.Default.Inventory2, contentDescription = null) },
                    label = { Text(AppTab.INVENTORY.label) }
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.SCANNER,
                    onClick = { activeTab = AppTab.SCANNER },
                    icon = { Icon(Icons.Default.QrCodeScanner, contentDescription = null) },
                    label = { Text(AppTab.SCANNER.label) }
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.PROJECT,
                    onClick = { activeTab = AppTab.PROJECT },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text(AppTab.PROJECT.label) }
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.CONNECT,
                    onClick = { activeTab = AppTab.CONNECT },
                    icon = { Icon(Icons.Default.Link, contentDescription = null) },
                    label = { Text(AppTab.CONNECT.label) }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            when (activeTab) {
                AppTab.INVENTORY -> InventoryScreen(
                    parts = parts,
                    lastLocation = lastLocation,
                    onJumpToScanner = {
                        vm.setScanMode(ScanMode.INVENTORY)
                        activeTab = AppTab.SCANNER
                    },
                    onSavePart = vm::savePart,
                    onDeletePart = vm::deletePart,
                    onAdjustQuantity = vm::adjustPartQuantity
                )

                AppTab.SCANNER -> ScannerScreen(
                    scanMode = scanMode,
                    bridgeState = bridgeState,
                    lastLocation = lastLocation,
                    inventoryDraft = inventoryDraft,
                    solderFeedback = solderFeedback,
                    onSelectMode = vm::setScanMode,
                    onCameraScan = vm::onCameraScan,
                    onManualCodeInput = vm::onBarcodeScanned,
                    onDismissInventoryDraft = vm::dismissInventoryDraft,
                    onSavePart = vm::savePart,
                    onQuickAddQuantity = vm::adjustPartQuantity,
                    onDismissSolderFeedback = vm::dismissSolderFeedback,
                    onConfirmSoldered = vm::toggleSolderedFromScanner,
                    onClearHighlight = vm::clearEdaHighlight,
                    onRefreshBridge = { vm.refreshBridgeStatus() }
                )

                AppTab.PROJECT -> ProjectBomScreen(
                    bridgeState = bridgeState,
                    bomRows = bomRows,
                    isLoading = bomLoading,
                    onSyncBom = vm::syncBomFromEda,
                    onHighlightRow = vm::highlightBomRowInEda,
                    onToggleSoldered = vm::toggleBomRowSoldered,
                    onResetProgress = vm::resetSolderProgress,
                    onShowMessage = { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                )

                AppTab.CONNECT -> SettingsScreen(
                    bridgeState = bridgeState,
                    totalPartCount = parts.size,
                    onSaveBridgeUrl = vm::saveBridgeUrl,
                    onTestConnection = { vm.refreshBridgeStatus() },
                    onScanPairingQr = {
                        vm.setScanMode(ScanMode.INVENTORY)
                        activeTab = AppTab.SCANNER
                    },
                    onExportJson = vm::exportJsonString,
                    onExportCsv = vm::exportCsvString,
                    onImportJson = vm::importJsonString,
                    onShowMessage = { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                )
            }
        }
    }
}
