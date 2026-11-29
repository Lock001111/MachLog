package com.example.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.engine.CategoryDiffStats
import com.example.engine.ConflictResolution
import com.example.engine.ExcelImportPreview
import com.example.ui.theme.LocalMachinaColors

@Composable
fun ExcelImportPreviewDialog(
    preview: ExcelImportPreview,
    onDismiss: () -> Unit,
    onConfirm: (replaceExisting: Boolean, conflictResolutions: Map<String, ConflictResolution>) -> Unit
) {
    val diff = preview.diffSummary
    val sem = LocalMachinaColors.current
    var step by remember(preview) { mutableIntStateOf(1) }

    // Default all conflicts (especially 1-2 field diffs) to KEEP_EXISTING until user chooses Update
    val conflictChoices = remember(preview) {
        mutableStateMapOf<String, ConflictResolution>().apply {
            diff?.conflicts?.forEach { c ->
                this[c.conflictKey] = ConflictResolution.KEEP_EXISTING
            }
        }
    }

    fun formatCategoryLine(label: String, rawCount: Int, stats: CategoryDiffStats?): String {
        if (stats == null) return "• $rawCount $label"
        return "• $label ($rawCount): ${stats.newCount} new · ${stats.updatedCount} diff(s) · ${stats.unchangedSkippedCount} duplicate(s) skipped"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.94f)
            .testTag("excel_import_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.TableView, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = if (step == 1) {
                        "Import Excel · Step 1: Confirm Columns"
                    } else {
                        "Import Excel · Step 2: Smart Verification"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 490.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (step == 1) {
                    Text(
                        text = "Verify the detected sheets, header rows, column mappings, and sample rows match your workbook before running smart verification.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (preview.sheetDetections.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Detected ${preview.totalRecords} records across workbook sheets.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        preview.sheetDetections.forEach { sheet ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Sheet: ${sheet.sheetName} -> ${sheet.detectedCategory}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "Row ${sheet.headerRowNumber} · ${sheet.parsedRowCount} rows",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }

                                    if (sheet.rawHeaders.isNotEmpty()) {
                                        Text(
                                            text = "Excel Headers: ${sheet.rawHeaders.filter { it.isNotBlank() }.joinToString(" | ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (sheet.columnMappings.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            sheet.columnMappings.forEach { mapping ->
                                                val ok = mapping.matched
                                                val statusColor = when {
                                                    ok -> sem.operational
                                                    mapping.required -> sem.critical
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Info,
                                                        contentDescription = null,
                                                        tint = statusColor,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = "${mapping.fieldLabel}${if (mapping.required) " *" else ""}: ${mapping.matchedHeader ?: "Not found"}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = statusColor
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (sheet.sampleRows.isNotEmpty()) {
                                        HorizontalDivider()
                                        Text("Sample Row Preview:", style = MaterialTheme.typography.labelSmall)
                                        sheet.sampleRows.take(2).forEachIndexed { idx, row ->
                                            Text(
                                                text = "#${idx + 1}: ${row.filter { it.isNotBlank() }.take(5).joinToString(" · ")}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (preview.warnings.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                preview.warnings.forEach { warn ->
                                    Text(
                                        text = "• $warn",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Step 2: Smart Verification, Deduplication & 1-2 Difference Confirmation
                    val selectedApplyCount = diff?.conflicts?.count {
                        conflictChoices[it.conflictKey] == ConflictResolution.APPLY_INCOMING
                    } ?: 0
                    val selectedKeepCount = (diff?.conflicts?.size ?: 0) - selectedApplyCount

                    if (diff != null) {
                        Surface(
                            color = if (diff.totalNew > 0 || selectedApplyCount > 0) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Verified: +${diff.totalNew} new · ${diff.totalSkippedDuplicates} exact duplicate(s) skipped · $selectedApplyCount to update ($selectedKeepCount existing kept)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            if (preview.groups.isNotEmpty() || diff == null) {
                                Text(formatCategoryLine("Custom Groups", preview.groups.size, diff?.groups), style = MaterialTheme.typography.bodySmall)
                            }
                            if (preview.machines.isNotEmpty() || diff == null) {
                                Text(formatCategoryLine("Machines", preview.machines.size, diff?.machines), style = MaterialTheme.typography.bodySmall)
                            }
                            if (preview.warehouseParts.isNotEmpty() || diff == null) {
                                Text(formatCategoryLine("Warehouse Parts", preview.warehouseParts.size, diff?.warehouseParts), style = MaterialTheme.typography.bodySmall)
                            }
                            if (preview.tasks.isNotEmpty() || diff == null) {
                                Text(formatCategoryLine("Maintenance Tasks", preview.tasks.size, diff?.tasks), style = MaterialTheme.typography.bodySmall)
                            }
                            if (preview.todos.isNotEmpty() || diff == null) {
                                Text(formatCategoryLine("To-Do Reminders", preview.todos.size, diff?.todos), style = MaterialTheme.typography.bodySmall)
                            }
                            if (preview.engineers.isNotEmpty() || diff == null) {
                                Text(formatCategoryLine("Engineers", preview.engineers.size, diff?.engineers), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    val conflicts = diff?.conflicts.orEmpty()
                    if (conflicts.isNotEmpty()) {
                        val minorCount = diff?.minorConflictsCount ?: 0
                        Surface(
                            color = sem.warningContainer,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, sem.warning.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("excel_conflict_notification_banner")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Filled.Warning, contentDescription = null, tint = sem.warning, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = if (minorCount > 0) {
                                            "Confirmation Required: $minorCount item(s) share matching parameters with 1–2 field differences (${conflicts.size} total modified)."
                                        } else {
                                            "Confirmation Required: ${conflicts.size} existing record(s) have differences in Excel."
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = sem.warning,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            conflicts.forEach { conflictChoices[it.conflictKey] = ConflictResolution.KEEP_EXISTING }
                                        },
                                        modifier = Modifier.testTag("excel_conflicts_keep_all")
                                    ) {
                                        Text("Keep All Existing")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            conflicts.forEach { conflictChoices[it.conflictKey] = ConflictResolution.APPLY_INCOMING }
                                        },
                                        modifier = Modifier.testTag("excel_conflicts_update_all")
                                    ) {
                                        Text("Update All from Excel")
                                    }
                                }
                            }
                        }

                        conflicts.forEach { item ->
                            val choice = conflictChoices[item.conflictKey] ?: ConflictResolution.KEEP_EXISTING
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (item.isMinorDiff) sem.warning.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "${item.category}: ${item.summaryTitle}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "${item.differences.size} diff${if (item.differences.size == 1) "" else "s"}${if (item.isMinorDiff) " (1-2 diff)" else ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (item.isMinorDiff) sem.warning else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    item.differences.forEach { d ->
                                        Text(
                                            text = "• ${d.fieldLabel}: \"${d.existingValue}\" -> \"${d.incomingValue}\"",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(
                                            selected = choice == ConflictResolution.KEEP_EXISTING,
                                            onClick = { conflictChoices[item.conflictKey] = ConflictResolution.KEEP_EXISTING },
                                            label = { Text("Keep Existing") },
                                            modifier = Modifier.testTag("conflict_keep_${item.conflictKey}")
                                        )
                                        FilterChip(
                                            selected = choice == ConflictResolution.APPLY_INCOMING,
                                            onClick = { conflictChoices[item.conflictKey] = ConflictResolution.APPLY_INCOMING },
                                            label = { Text("Update from Excel") },
                                            modifier = Modifier.testTag("conflict_apply_${item.conflictKey}")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val missingMachines = diff?.missingMachineCodesForTasks.orEmpty()
                    if (missingMachines.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "• Tasks skipped for unknown machines (import Machine List too): ${missingMachines.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (step == 1) {
                Button(
                    onClick = { step = 2 },
                    enabled = preview.totalRecords > 0,
                    modifier = Modifier.testTag("excel_confirm_columns_button")
                ) {
                    Text("Confirm Columns & Verify Data")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onConfirm(true, emptyMap()) },
                        enabled = preview.totalRecords > 0,
                        modifier = Modifier.testTag("excel_import_replace_button")
                    ) {
                        Text("Replace All")
                    }
                    Button(
                        onClick = { onConfirm(false, conflictChoices.toMap()) },
                        enabled = preview.totalRecords > 0,
                        modifier = Modifier.testTag("excel_import_merge_button")
                    ) {
                        Text("Apply Verified Import")
                    }
                }
            }
        },
        dismissButton = {
            if (step == 2) {
                TextButton(onClick = { step = 1 }) { Text("Back to Columns") }
            } else {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
