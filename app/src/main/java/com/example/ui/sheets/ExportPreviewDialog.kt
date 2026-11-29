package com.example.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.data.MachineStatus
import com.example.data.ReminderPriority
import com.example.data.TaskOutcome
import com.example.engine.ExportDataset
import com.example.engine.ExportFilterParams
import com.example.engine.Formatters
import com.example.engine.ReportExportEngine

private data class PreviewCell(
    val text: String,
    val width: Dp,
    val bgColor: Color? = null,
    val textColor: Color? = null
)

@Composable
fun ExportPreviewDialog(
    isPdf: Boolean,
    params: ExportFilterParams,
    dataset: ExportDataset,
    onDismiss: () -> Unit,
    onSaveToDevice: () -> Unit,
    onShareReport: () -> Unit
) {
    val fileName = remember(isPdf, params, dataset) {
        ReportExportEngine.generateExportFileName(params, dataset, isPdf)
    }
    val scopeLabel = remember(params) { ReportExportEngine.describeExportScope(params) }
    val nowMs = remember { System.currentTimeMillis() }

    val tableHeaderBg = Color(0xFF1B4965)
    val tableHeaderFg = Color.White
    val stripeBg = Color(0xFFF6F9FC)
    val borderColor = Color(0xFFD0DCE7)

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.95f)
            .testTag("export_preview_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isPdf) Icons.Filled.PictureAsPdf else Icons.Filled.TableView,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isPdf) "PDF Document Preview" else "Excel Workbook Preview",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Running Header Preview
                Surface(
                    color = Color(0xFFF1F5F9),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "HEADER: MachinaLog Export · $scopeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF334155),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = Formatters.formatDateOnly(nowMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF475569)
                        )
                    }
                }

                // Document Title Banner
                Surface(
                    color = Color(0xFF132A4A),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = "MachinaLog Industrial Operations & Maintenance Export",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Sections: $scopeLabel · Generated ${Formatters.formatDateTime(nowMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD6E4F0)
                        )
                    }
                }

                if (!params.hasAnyCategory) {
                    Text(
                        text = "No categories selected. Select at least one section to preview.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // Section 1: Machines
                if (params.includeMachines) {
                    PreviewSectionBlock(
                        title = "Machines Equipment Directory (${dataset.machines.size})",
                        explanation = "Asset inventory, operating zones, models, custom groups, and current operational health status.",
                        headers = listOf(
                            "Asset Code" to 88.dp,
                            "Machine Name" to 140.dp,
                            "Zone" to 92.dp,
                            "Model / SN" to 120.dp,
                            "Group" to 96.dp,
                            "Status" to 98.dp
                        ),
                        rows = dataset.machines.take(20).map { m ->
                            val grp = m.groupId?.let { dataset.groupsById[it]?.name } ?: "Ungrouped"
                            val (stBg, stFg) = when (m.status) {
                                MachineStatus.OPERATIONAL -> Color(0xFFE6F4EA) to Color(0xFF137333)
                                MachineStatus.MAINTENANCE_DUE -> Color(0xFFFEF7E0) to Color(0xFFB06000)
                                MachineStatus.MALFUNCTION -> Color(0xFFFCE8E6) to Color(0xFFC5221F)
                            }
                            listOf(
                                PreviewCell(m.assetCode, 88.dp),
                                PreviewCell(m.name, 140.dp),
                                PreviewCell(m.locationZone, 92.dp),
                                PreviewCell(m.modelInfo, 120.dp),
                                PreviewCell(grp, 96.dp),
                                PreviewCell(m.status.label, 98.dp, stBg, stFg)
                            )
                        },
                        totalCount = dataset.machines.size,
                        tableHeaderBg = tableHeaderBg,
                        tableHeaderFg = tableHeaderFg,
                        stripeBg = stripeBg,
                        borderColor = borderColor
                    )
                }

                // Section 2: Warehouse Spare Parts
                if (params.includeWarehouseParts) {
                    PreviewSectionBlock(
                        title = "Warehouse Spare Parts Catalog (${dataset.warehouseParts.size})",
                        explanation = "Standardized warehouse spare part codes, specifications, linked suppliers, SKU references, and unit pricing.",
                        headers = listOf(
                            "Part Code" to 96.dp,
                            "Part Name" to 132.dp,
                            "Description" to 160.dp,
                            "Unit" to 56.dp,
                            "Supplier" to 120.dp,
                            "Unit Price" to 88.dp
                        ),
                        rows = dataset.warehouseParts.take(20).map { p ->
                            val supName = p.supplierId?.let { dataset.suppliersById[it]?.companyName } ?: "-"
                            val priceTxt = p.unitPrice?.let { "${p.currency} $it" } ?: "-"
                            listOf(
                                PreviewCell(p.partCode, 96.dp),
                                PreviewCell(p.partName.ifEmpty { "-" }, 132.dp),
                                PreviewCell(p.partDescription.ifEmpty { "-" }, 160.dp),
                                PreviewCell(p.defaultUnit, 56.dp),
                                PreviewCell(supName, 120.dp),
                                PreviewCell(priceTxt, 88.dp)
                            )
                        },
                        totalCount = dataset.warehouseParts.size,
                        tableHeaderBg = tableHeaderBg,
                        tableHeaderFg = tableHeaderFg,
                        stripeBg = stripeBg,
                        borderColor = borderColor
                    )
                }

                // Section 3: Maintenance Tasks
                if (params.includeTasks) {
                    PreviewSectionBlock(
                        title = "Active Maintenance Tasks (${dataset.tasks.size})",
                        explanation = "Scheduled preventive and corrective jobs with cadences, target deadlines, assigned PICs, and priorities.",
                        headers = listOf(
                            "Machine" to 88.dp,
                            "Task Title" to 150.dp,
                            "Cadence" to 78.dp,
                            "Priority" to 76.dp,
                            "Deadline" to 116.dp,
                            "PIC" to 108.dp
                        ),
                        rows = dataset.tasks.take(20).map { t ->
                            val mCode = dataset.machinesById[t.machineId]?.assetCode ?: "-"
                            val (pBg, pFg) = when (t.priority) {
                                ReminderPriority.URGENT -> Color(0xFFFCE8E6) to Color(0xFFC5221F)
                                ReminderPriority.HIGH -> Color(0xFFFEF7E0) to Color(0xFFB06000)
                                ReminderPriority.NORMAL -> Color(0xFFE8F0FE) to Color(0xFF1967D2)
                            }
                            listOf(
                                PreviewCell(mCode, 88.dp),
                                PreviewCell(t.title, 150.dp),
                                PreviewCell(t.cadence.label, 78.dp),
                                PreviewCell(t.priority.label, 76.dp, pBg, pFg),
                                PreviewCell(Formatters.formatDateTime(t.deadlineMillis), 116.dp),
                                PreviewCell(t.personInCharge, 108.dp)
                            )
                        },
                        totalCount = dataset.tasks.size,
                        tableHeaderBg = tableHeaderBg,
                        tableHeaderFg = tableHeaderFg,
                        stripeBg = stripeBg,
                        borderColor = borderColor
                    )
                }

                // Section 4: To-Do Reminders
                if (params.includeTodos) {
                    PreviewSectionBlock(
                        title = "To-Do Reminders (${dataset.todos.size})",
                        explanation = "Follow-up reminders and recurring shop-floor checklist items with trigger timestamps and completion status.",
                        headers = listOf(
                            "Status" to 78.dp,
                            "Title" to 150.dp,
                            "Repeat" to 84.dp,
                            "Priority" to 76.dp,
                            "Trigger Date" to 116.dp,
                            "PIC" to 104.dp
                        ),
                        rows = dataset.todos.take(20).map { td ->
                            val (sBg, sFg) = if (td.isCompleted) {
                                Color(0xFFE6F4EA) to Color(0xFF137333)
                            } else {
                                Color(0xFFFEF7E0) to Color(0xFFB06000)
                            }
                            listOf(
                                PreviewCell(if (td.isCompleted) "Done" else "Open", 78.dp, sBg, sFg),
                                PreviewCell(td.title, 150.dp),
                                PreviewCell(td.repeatRule.label, 84.dp),
                                PreviewCell(td.priority.label, 76.dp),
                                PreviewCell(Formatters.formatDateTime(td.dueAtMillis), 116.dp),
                                PreviewCell(td.personInCharge.ifEmpty { "-" }, 104.dp)
                            )
                        },
                        totalCount = dataset.todos.size,
                        tableHeaderBg = tableHeaderBg,
                        tableHeaderFg = tableHeaderFg,
                        stripeBg = stripeBg,
                        borderColor = borderColor
                    )
                }

                // Section 5: Engineers
                if (params.includeEngineers) {
                    PreviewSectionBlock(
                        title = "Engineers Roster (${dataset.engineers.size})",
                        explanation = "Registered maintenance personnel authorized for PIC and assistant assignments across all machines.",
                        headers = listOf(
                            "Employee ID" to 96.dp,
                            "Engineer Name" to 148.dp,
                            "Role" to 144.dp,
                            "Shift" to 110.dp
                        ),
                        rows = dataset.engineers.take(20).map { e ->
                            listOf(
                                PreviewCell(e.employeeCode.ifEmpty { "-" }, 96.dp),
                                PreviewCell(e.name, 148.dp),
                                PreviewCell(e.role, 144.dp),
                                PreviewCell(e.shift, 110.dp)
                            )
                        },
                        totalCount = dataset.engineers.size,
                        tableHeaderBg = tableHeaderBg,
                        tableHeaderFg = tableHeaderFg,
                        stripeBg = stripeBg,
                        borderColor = borderColor
                    )
                }

                // Section 6: Service History
                if (params.includeLogs) {
                    PreviewSectionBlock(
                        title = "Service & Malfunction History (${dataset.logs.size})",
                        explanation = "Recorded Done and Rejected executions with technician notes, durations, and parts consumed.",
                        headers = listOf(
                            "Recorded" to 112.dp,
                            "Outcome" to 82.dp,
                            "Machine" to 84.dp,
                            "Summary Title" to 148.dp,
                            "PIC" to 104.dp,
                            "Min" to 52.dp
                        ),
                        rows = dataset.logs.take(20).map { item ->
                            val l = item.log
                            val mCode = dataset.machinesById[l.machineId]?.assetCode ?: "-"
                            val (oBg, oFg) = if (l.outcome == TaskOutcome.DONE) {
                                Color(0xFFE6F4EA) to Color(0xFF137333)
                            } else {
                                Color(0xFFFCE8E6) to Color(0xFFC5221F)
                            }
                            listOf(
                                PreviewCell(Formatters.formatDateTime(l.completedAtMillis), 112.dp),
                                PreviewCell(l.outcome.label, 82.dp, oBg, oFg),
                                PreviewCell(mCode, 84.dp),
                                PreviewCell(l.summaryTitle, 148.dp),
                                PreviewCell(l.personInCharge, 104.dp),
                                PreviewCell("${l.serviceDurationMinutes}", 52.dp)
                            )
                        },
                        totalCount = dataset.logs.size,
                        tableHeaderBg = tableHeaderBg,
                        tableHeaderFg = tableHeaderFg,
                        stripeBg = stripeBg,
                        borderColor = borderColor
                    )
                }

                // Running Footer Preview
                HorizontalDivider()
                Surface(
                    color = Color(0xFFF1F5F9),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "FOOTER: Confidential · MachinaLog Plant Maintenance System",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF475569),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (isPdf) "Page 1 of N" else "Auto-Fit Columns",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1B4965)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onShareReport,
                    modifier = Modifier.testTag("preview_share_export_button")
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Share")
                }
                Button(
                    onClick = onSaveToDevice,
                    enabled = params.hasAnyCategory,
                    modifier = Modifier.testTag("preview_save_export_button")
                ) {
                    Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPdf) "Generate & Save PDF" else "Generate & Save Excel")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Back") }
        }
    )
}

@Composable
private fun PreviewSectionBlock(
    title: String,
    explanation: String,
    headers: List<Pair<String, Dp>>,
    rows: List<List<PreviewCell>>,
    totalCount: Int,
    tableHeaderBg: Color,
    tableHeaderFg: Color,
    stripeBg: Color,
    borderColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF132A4A)
        )
        Surface(
            color = Color(0xFFEBF3FA),
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = explanation,
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = Color(0xFF2B4358),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        if (rows.isEmpty()) {
            Text(
                text = "No matching records in this section for current filters.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            ) {
                Row(modifier = Modifier.background(tableHeaderBg)) {
                    headers.forEach { (hText, w) ->
                        Box(
                            modifier = Modifier
                                .width(w)
                                .border(0.5.dp, borderColor.copy(alpha = 0.4f))
                                .padding(horizontal = 8.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = hText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tableHeaderFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                rows.forEachIndexed { idx, row ->
                    val defaultRowBg = if (idx % 2 == 1) stripeBg else Color.White
                    Row(modifier = Modifier.background(defaultRowBg)) {
                        row.forEach { cell ->
                            Box(
                                modifier = Modifier
                                    .width(cell.width)
                                    .background(cell.bgColor ?: defaultRowBg)
                                    .border(0.5.dp, borderColor)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = cell.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cell.textColor ?: Color(0xFF1A2530),
                                    fontWeight = if (cell.textColor != null) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
            if (totalCount > rows.size) {
                Text(
                    text = "Showing first ${rows.size} of $totalCount records in preview (all $totalCount will be exported).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
