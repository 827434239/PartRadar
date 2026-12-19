package com.partradar.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.partradar.app.data.PartCategory
import com.partradar.app.data.PartEntity
import com.partradar.app.ui.components.PartEditorSheet
import com.partradar.app.ui.theme.AmberWarn
import com.partradar.app.ui.theme.EmeraldOk
import com.partradar.app.ui.theme.RoseErr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    parts: List<PartEntity>,
    lastLocation: String,
    onJumpToScanner: () -> Unit,
    onSavePart: (PartEntity) -> Unit,
    onDeletePart: (PartEntity) -> Unit,
    onAdjustQuantity: (Long, Int) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<PartCategory?>(null) }
    var selectedPackage by remember { mutableStateOf<String?>(null) }
    var editingPart by remember { mutableStateOf<PartEntity?>(null) }

    val availablePackages = remember(parts) {
        parts.map { it.packageType.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    val filteredParts = remember(parts, searchQuery, selectedCategory, selectedPackage) {
        val q = searchQuery.trim().lowercase()
        parts.filter { p ->
            val catMatch = selectedCategory == null || PartCategory.fromLabelOrName(p.category) == selectedCategory
            val pkgMatch = selectedPackage == null || p.packageType.equals(selectedPackage, ignoreCase = true)
            val textMatch = q.isEmpty() ||
                p.name.lowercase().contains(q) ||
                p.supplierId.lowercase().contains(q) ||
                p.manufacturerId.lowercase().contains(q) ||
                p.packageType.lowercase().contains(q) ||
                p.location.lowercase().contains(q) ||
                p.note.lowercase().contains(q)
            catMatch && pkgMatch && textMatch
        }
    }

    val totalQty = remember(parts) { parts.sumOf { it.quantity } }
    val lowStockCount = remember(parts) { parts.count { it.quantity <= it.minAlert } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("电子元器件库存", fontWeight = FontWeight.Bold)
                        Text(
                            text = "${parts.size} 种物料 · 共 $totalQty 颗" +
                                if (lowStockCount > 0) " · $lowStockCount 种低库存" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = { editingPart = PartEntity(quantity = 10) }
                ) {
                    Icon(Icons.Default.Add, contentDescription = "手动添加")
                }
                ExtendedFloatingActionButton(
                    onClick = onJumpToScanner,
                    icon = { Icon(Icons.Default.QrCodeScanner, contentDescription = null) },
                    text = { Text("扫码入库") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜阻值/容值、立创编号 C25804、封装 0603、位置...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "清空")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            // Category filter row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("全部分类") }
                )
                PartCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        label = { Text(cat.label) }
                    )
                }
            }

            // Package filter row (only when packages exist)
            if (availablePackages.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedPackage == null,
                        onClick = { selectedPackage = null },
                        label = { Text("全部封装") }
                    )
                    availablePackages.forEach { pkg ->
                        FilterChip(
                            selected = selectedPackage == pkg,
                            onClick = { selectedPackage = if (selectedPackage == pkg) null else pkg },
                            label = { Text(pkg) }
                        )
                    }
                }
            }

            if (filteredParts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Text(
                            text = if (parts.isEmpty()) "还没有录入元器件" else "没有符合筛选条件的元器件",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (parts.isEmpty())
                                "点右下角「扫码入库」，对准立创商城料袋二维码即可自动识别并记录"
                            else
                                "可以清空搜索关键词或切换分类查看",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 110.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredParts, key = { it.id }) { part ->
                        PartInventoryCard(
                            part = part,
                            onClick = { editingPart = part },
                            onAdjust = { delta -> onAdjustQuantity(part.id, delta) }
                        )
                    }
                }
            }
        }
    }

    editingPart?.let { target ->
        PartEditorSheet(
            initialPart = target,
            title = if (target.id == 0L) "手动新增元器件" else "编辑元器件信息",
            defaultLocationHint = lastLocation,
            onDismiss = { editingPart = null },
            onSave = {
                onSavePart(it)
                editingPart = null
            },
            onDelete = if (target.id != 0L) {
                {
                    onDeletePart(it)
                    editingPart = null
                }
            } else {
                null
            }
        )
    }
}

@Composable
private fun PartInventoryCard(
    part: PartEntity,
    onClick: () -> Unit,
    onAdjust: (Int) -> Unit
) {
    val category = PartCategory.fromLabelOrName(part.category)
    val stockColor = when {
        part.quantity <= 0 -> RoseErr
        part.quantity <= part.minAlert -> AmberWarn
        else -> EmeraldOk
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(category.colorHex))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = part.name.ifBlank { part.manufacturerId.ifBlank { part.supplierId } },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = stockColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${part.quantity} 颗",
                        color = stockColor,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                TagBadge(category.label)
                if (part.packageType.isNotBlank()) TagBadge(part.packageType)
                if (part.supplierId.isNotBlank()) TagBadge(part.supplierId, monospace = true)
                if (part.manufacturerId.isNotBlank() && part.manufacturerId != part.name) {
                    Text(
                        text = part.manufacturerId,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (part.location.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = part.location,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text(
                        text = "未填存放位置",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = { onAdjust(-1) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "-1", modifier = Modifier.size(16.dp))
                    }
                    FilledTonalIconButton(
                        onClick = { onAdjust(1) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "+1", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun TagBadge(text: String, monospace: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}
