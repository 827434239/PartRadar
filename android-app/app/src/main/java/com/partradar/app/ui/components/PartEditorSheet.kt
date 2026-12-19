package com.partradar.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.partradar.app.data.CommonPackages
import com.partradar.app.data.PartCategory
import com.partradar.app.data.PartEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartEditorSheet(
    initialPart: PartEntity,
    title: String,
    defaultLocationHint: String,
    onDismiss: () -> Unit,
    onSave: (PartEntity) -> Unit,
    onDelete: ((PartEntity) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var name by remember(initialPart) { mutableStateOf(initialPart.name) }
    var supplierId by remember(initialPart) { mutableStateOf(initialPart.supplierId) }
    var manufacturerId by remember(initialPart) { mutableStateOf(initialPart.manufacturerId) }
    var category by remember(initialPart) { mutableStateOf(PartCategory.fromLabelOrName(initialPart.category)) }
    var packageType by remember(initialPart) { mutableStateOf(initialPart.packageType) }
    var quantityText by remember(initialPart) { mutableStateOf(initialPart.quantity.toString()) }
    var minAlertText by remember(initialPart) { mutableStateOf(initialPart.minAlert.toString()) }
    var location by remember(initialPart) {
        mutableStateOf(initialPart.location.ifBlank { defaultLocationHint })
    }
    var note by remember(initialPart) { mutableStateOf(initialPart.note) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名称 / 参数值 *（如 10kΩ 1%、100nF X7R、AMS1117-3.3）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = supplierId,
                    onValueChange = { supplierId = it.uppercase() },
                    label = { Text("立创编号 (Cxxxxx)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("数量") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.75f)
                )
            }

            // Quick quantity adjust buttons
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                listOf(10, 20, 50, 100, 200).forEach { q ->
                    OutlinedButton(onClick = { quantityText = q.toString() }) {
                        Text("$q 颗")
                    }
                }
            }

            Text("元器件分类", style = MaterialTheme.typography.labelLarge)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                PartCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat.label) }
                    )
                }
            }

            OutlinedTextField(
                value = packageType,
                onValueChange = { packageType = it },
                label = { Text("封装（点下方标签快选或自定义）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                CommonPackages.presets.forEach { pkg ->
                    FilterChip(
                        selected = packageType.equals(pkg, ignoreCase = true),
                        onClick = { packageType = pkg },
                        label = { Text(pkg) }
                    )
                }
            }

            OutlinedTextField(
                value = location,
                onValueChange = { location = it },
                label = { Text("存放位置（如 样本本-0603电阻 / 元件盒A-3格）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = manufacturerId,
                    onValueChange = { manufacturerId = it },
                    label = { Text("厂家型号 MPN") },
                    singleLine = true,
                    modifier = Modifier.weight(1.4f)
                )
                OutlinedTextField(
                    value = minAlertText,
                    onValueChange = { minAlertText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("低库存预警") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.75f)
                )
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注（精度、耐压、功率、订单号等）") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (onDelete != null && initialPart.id != 0L) {
                    TextButton(onClick = { onDelete(initialPart) }) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onDismiss) {
                    Text("取消")
                }
                Button(
                    enabled = name.isNotBlank() || supplierId.isNotBlank() || manufacturerId.isNotBlank(),
                    onClick = {
                        onSave(
                            initialPart.copy(
                                name = name.ifBlank { manufacturerId.ifBlank { supplierId } },
                                supplierId = supplierId,
                                manufacturerId = manufacturerId,
                                category = category.name,
                                packageType = packageType,
                                quantity = quantityText.toIntOrNull() ?: 0,
                                minAlert = minAlertText.toIntOrNull() ?: 5,
                                location = location,
                                note = note
                            )
                        )
                    }
                ) {
                    Text("保存入库")
                }
            }
        }
    }
}
