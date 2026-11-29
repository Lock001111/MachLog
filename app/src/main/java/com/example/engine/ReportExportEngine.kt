package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.example.data.Cadence
import com.example.data.CustomGroupEntity
import com.example.data.EngineerEntity
import com.example.data.MachineEntity
import com.example.data.MachineStatus
import com.example.data.MaintenanceTaskEntity
import com.example.data.ReminderPriority
import com.example.data.ServiceEntryType
import com.example.data.ServiceLogWithParts
import com.example.data.SupplierEntity
import com.example.data.TaskOutcome
import com.example.data.TodoReminderEntity
import com.example.data.WarehousePartEntity
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ExportFilterParams(
    val includeMachines: Boolean = false,
    val includeWarehouseParts: Boolean = false,
    val includeTasks: Boolean = true,
    val includeTodos: Boolean = false,
    val includeEngineers: Boolean = false,
    val includeLogs: Boolean = true,
    val machineId: Long? = null,
    val customGroupId: Long? = null,
    val personInCharge: String? = null,
    val cadence: Cadence? = null,
    val entryType: ServiceEntryType? = null,
    val outcome: TaskOutcome? = null,
    val startMillis: Long? = null,
    val endMillis: Long? = null
) {
    val hasAnyCategory: Boolean
        get() = includeMachines || includeWarehouseParts || includeTasks || includeTodos || includeEngineers || includeLogs

    companion object {
        fun forAllMasterAndReports(): ExportFilterParams = ExportFilterParams(
            includeMachines = true,
            includeWarehouseParts = true,
            includeTasks = true,
            includeTodos = true,
            includeEngineers = true,
            includeLogs = true
        )

        fun forMachines(): ExportFilterParams = ExportFilterParams(
            includeMachines = true,
            includeWarehouseParts = false,
            includeTasks = false,
            includeTodos = false,
            includeEngineers = false,
            includeLogs = false
        )

        fun forWarehouseParts(): ExportFilterParams = ExportFilterParams(
            includeMachines = false,
            includeWarehouseParts = true,
            includeTasks = false,
            includeTodos = false,
            includeEngineers = false,
            includeLogs = false
        )

        fun forTasksAndTodos(): ExportFilterParams = ExportFilterParams(
            includeMachines = false,
            includeWarehouseParts = false,
            includeTasks = true,
            includeTodos = true,
            includeEngineers = false,
            includeLogs = false
        )

        fun forEngineers(): ExportFilterParams = ExportFilterParams(
            includeMachines = false,
            includeWarehouseParts = false,
            includeTasks = false,
            includeTodos = false,
            includeEngineers = true,
            includeLogs = false
        )
    }
}

data class ExportDataset(
    val machinesById: Map<Long, MachineEntity>,
    val groupsById: Map<Long, CustomGroupEntity>,
    val tasks: List<MaintenanceTaskEntity>,
    val logs: List<ServiceLogWithParts>,
    val machines: List<MachineEntity> = emptyList(),
    val warehouseParts: List<WarehousePartEntity> = emptyList(),
    val suppliersById: Map<Long, SupplierEntity> = emptyMap(),
    val todos: List<TodoReminderEntity> = emptyList(),
    val engineers: List<EngineerEntity> = emptyList()
)

object ReportExportEngine {

    fun filterDataset(
        params: ExportFilterParams,
        machines: List<MachineEntity>,
        groups: List<CustomGroupEntity>,
        allTasks: List<MaintenanceTaskEntity>,
        allLogs: List<ServiceLogWithParts>,
        allWarehouseParts: List<WarehousePartEntity> = emptyList(),
        suppliers: List<SupplierEntity> = emptyList(),
        allTodos: List<TodoReminderEntity> = emptyList(),
        allEngineers: List<EngineerEntity> = emptyList()
    ): ExportDataset {
        val machineMap = machines.associateBy { it.id }
        val groupMap = groups.associateBy { it.id }
        val supplierMap = suppliers.associateBy { it.id }

        val filteredMachines = if (!params.includeMachines) emptyList() else {
            machines.filter { m ->
                val matchesMachine = params.machineId == null || m.id == params.machineId
                val matchesGroup = params.customGroupId == null || m.groupId == params.customGroupId
                matchesMachine && matchesGroup
            }
        }

        val filteredParts = if (!params.includeWarehouseParts) emptyList() else {
            allWarehouseParts
        }

        val filteredTasks = if (!params.includeTasks) emptyList() else {
            allTasks.filter { task ->
                val machine = machineMap[task.machineId]
                val effectiveGroupId = task.groupId ?: machine?.groupId
                val matchesMachine = params.machineId == null || task.machineId == params.machineId
                val matchesGroup = params.customGroupId == null || effectiveGroupId == params.customGroupId
                val matchesPic = params.personInCharge.isNullOrBlank() ||
                    task.personInCharge.equals(params.personInCharge, ignoreCase = true) ||
                    task.assistantEngineers.contains(params.personInCharge, ignoreCase = true)
                val matchesCadence = params.cadence == null || task.cadence == params.cadence
                val matchesStart = params.startMillis == null || task.deadlineMillis >= params.startMillis
                val matchesEnd = params.endMillis == null || task.deadlineMillis <= params.endMillis
                matchesMachine && matchesGroup && matchesPic && matchesCadence && matchesStart && matchesEnd
            }
        }

        val filteredTodos = if (!params.includeTodos) emptyList() else {
            allTodos.filter { todo ->
                val machine = todo.machineId?.let { machineMap[it] }
                val effectiveGroupId = todo.groupId ?: machine?.groupId
                val matchesMachine = params.machineId == null || todo.machineId == params.machineId
                val matchesGroup = params.customGroupId == null || effectiveGroupId == params.customGroupId
                val matchesPic = params.personInCharge.isNullOrBlank() ||
                    todo.personInCharge.equals(params.personInCharge, ignoreCase = true)
                val matchesStart = params.startMillis == null || todo.dueAtMillis >= params.startMillis
                val matchesEnd = params.endMillis == null || todo.dueAtMillis <= params.endMillis
                matchesMachine && matchesGroup && matchesPic && matchesStart && matchesEnd
            }
        }

        val filteredEngineers = if (!params.includeEngineers) emptyList() else {
            allEngineers.filter { eng ->
                params.personInCharge.isNullOrBlank() ||
                    eng.name.equals(params.personInCharge, ignoreCase = true)
            }
        }

        val filteredLogs = if (!params.includeLogs) emptyList() else {
            allLogs.filter { item ->
                val log = item.log
                val machine = machineMap[log.machineId]
                val matchesMachine = params.machineId == null || log.machineId == params.machineId
                val matchesGroup = params.customGroupId == null || machine?.groupId == params.customGroupId
                val matchesPic = params.personInCharge.isNullOrBlank() ||
                    log.personInCharge.equals(params.personInCharge, ignoreCase = true) ||
                    log.assistantEngineers.contains(params.personInCharge, ignoreCase = true)
                val matchesCadence = params.cadence == null || log.cadenceSnapshot == params.cadence
                val matchesType = params.entryType == null || log.entryType == params.entryType
                val matchesOutcome = params.outcome == null || log.outcome == params.outcome
                val matchesStart = params.startMillis == null || log.completedAtMillis >= params.startMillis
                val matchesEnd = params.endMillis == null || log.completedAtMillis <= params.endMillis
                matchesMachine && matchesGroup && matchesPic && matchesCadence && matchesType && matchesOutcome && matchesStart && matchesEnd
            }
        }

        return ExportDataset(
            machinesById = machineMap,
            groupsById = groupMap,
            tasks = filteredTasks,
            logs = filteredLogs,
            machines = filteredMachines,
            warehouseParts = filteredParts,
            suppliersById = supplierMap,
            todos = filteredTodos,
            engineers = filteredEngineers
        )
    }

    fun generateExportFileName(
        params: ExportFilterParams,
        dataset: ExportDataset,
        isPdf: Boolean,
        timestampMillis: Long = System.currentTimeMillis()
    ): String {
        val selected = buildList {
            if (params.includeMachines) add("Machines")
            if (params.includeWarehouseParts) add("SpareParts")
            if (params.includeTasks) add("Tasks")
            if (params.includeTodos) add("TodoReminders")
            if (params.includeEngineers) add("Engineers")
            if (params.includeLogs) add("ServiceReport")
        }
        val scopeSlug = when {
            selected.isEmpty() -> "Report"
            selected.size == 6 -> "Full_Directory_Report"
            selected.size == 1 -> selected.first()
            selected.size == 2 && params.includeTasks && params.includeLogs && !params.includeMachines && !params.includeWarehouseParts && !params.includeTodos && !params.includeEngineers ->
                "Maintenance_Report"
            selected.size <= 3 -> selected.joinToString("_")
            else -> "Selected_Operations"
        }

        val qualifierParts = mutableListOf<String>()
        params.machineId?.let { id ->
            dataset.machinesById[id]?.assetCode?.let { qualifierParts += sanitizeFileToken(it) }
        }
        params.customGroupId?.let { id ->
            dataset.groupsById[id]?.name?.let { qualifierParts += sanitizeFileToken(it) }
        }
        params.personInCharge?.takeIf { it.isNotBlank() }?.let { pic ->
            qualifierParts += sanitizeFileToken(pic)
        }
        params.cadence?.let { qualifierParts += it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
        params.outcome?.let { qualifierParts += it.label }

        val qualifier = if (qualifierParts.isEmpty()) "" else "_" + qualifierParts.take(2).joinToString("_")
        val stamp = Formatters.formatFileStamp(timestampMillis)
        val ext = if (isPdf) "pdf" else "xlsx"
        return "MachinaLog_${scopeSlug}${qualifier}_$stamp.$ext"
    }

    private fun sanitizeFileToken(raw: String): String =
        raw.trim()
            .replace(Regex("[^A-Za-z0-9_-]+"), "_")
            .trim('_')
            .take(24)
            .ifEmpty { "Filter" }

    fun describeExportScope(params: ExportFilterParams): String {
        val parts = buildList {
            if (params.includeMachines) add("Machines")
            if (params.includeWarehouseParts) add("Warehouse Spare Parts")
            if (params.includeTasks) add("Maintenance Tasks")
            if (params.includeTodos) add("To-Do Reminders")
            if (params.includeEngineers) add("Engineers")
            if (params.includeLogs) add("Service History")
        }
        return if (parts.isEmpty()) "Maintenance Report" else parts.joinToString(" · ")
    }

    fun exportToCacheFile(
        context: Context,
        fileName: String,
        isPdf: Boolean,
        params: ExportFilterParams,
        dataset: ExportDataset
    ): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, fileName)
        FileOutputStream(file).use { out ->
            if (isPdf) {
                writePdf(out, params, dataset)
            } else {
                writeXlsx(out, params, dataset)
            }
        }
        return file
    }

    // =========================================================================
    // STYLED EXCEL (.xlsx) EXPORT
    // =========================================================================

    private enum class XStyle(val id: Int) {
        DEFAULT(0),
        TITLE_BANNER(1),
        EXPLANATION_BANNER(2),
        TABLE_HEADER(3),
        DATA_EVEN_TEXT(4),
        DATA_ODD_TEXT(5),
        DATA_EVEN_NUM(6),
        DATA_ODD_NUM(7),
        BADGE_CRITICAL(8),
        BADGE_OK(9),
        BADGE_WARN(10),
        KPI_LABEL(11),
        KPI_VALUE(12)
    }

    private data class StyledCell(
        val text: String = "",
        val num: Double? = null,
        val style: XStyle = XStyle.DATA_EVEN_TEXT
    ) {
        val displayLen: Int get() = (num?.toString() ?: text).length
    }

    private data class ExportSheetSpec(
        val sheetName: String,
        val title: String,
        val explanation: String,
        val headers: List<String>,
        val rows: List<List<StyledCell>>,
        val isSummarySheet: Boolean = false
    )

    fun writeXlsx(out: OutputStream, params: ExportFilterParams, dataset: ExportDataset) {
        val now = System.currentTimeMillis()
        val scopeDesc = describeExportScope(params)
        val sheets = mutableListOf<ExportSheetSpec>()

        // Sheet 1: Executive Summary & Explanations
        val totalMinutes = dataset.logs.sumOf { it.log.serviceDurationMinutes }
        val doneCount = dataset.logs.count { it.log.outcome == TaskOutcome.DONE }
        val rejectedCount = dataset.logs.count { it.log.outcome == TaskOutcome.REJECTED }
        val overdueTasks = dataset.tasks.count { it.deadlineMillis < now }
        val openTodos = dataset.todos.count { !it.isCompleted }

        val summaryRows = mutableListOf<List<StyledCell>>()
        fun addMeta(label: String, value: String, highlight: XStyle = XStyle.KPI_VALUE) {
            summaryRows += listOf(
                StyledCell(text = label, style = XStyle.KPI_LABEL),
                StyledCell(text = value, style = highlight),
                StyledCell(text = "", style = XStyle.DATA_EVEN_TEXT)
            )
        }
        addMeta("Generated At", Formatters.formatIsoDateTime(now))
        addMeta("Exported Scope", scopeDesc)
        addMeta("Machine Filter", params.machineId?.let { dataset.machinesById[it]?.let { m -> "${m.assetCode} · ${m.name}" } } ?: "All Machines")
        addMeta("Custom Group Filter", params.customGroupId?.let { dataset.groupsById[it]?.name } ?: "All Groups")
        addMeta("Engineer (PIC) Filter", params.personInCharge?.takeIf { it.isNotBlank() } ?: "All Engineers")
        addMeta("Cadence Filter", params.cadence?.label ?: "All Cadences")
        addMeta("Outcome Filter", params.outcome?.label ?: "All Outcomes (Done & Rejected)")
        addMeta("Date Range", "${params.startMillis?.let { Formatters.formatDateOnly(it) } ?: "Beginning"} to ${params.endMillis?.let { Formatters.formatDateOnly(it) } ?: "Present"}")

        summaryRows += listOf(
            StyledCell(text = "Category / KPI Metric", style = XStyle.TABLE_HEADER),
            StyledCell(text = "Matched Count / Value", style = XStyle.TABLE_HEADER),
            StyledCell(text = "Menu & Section Explanation", style = XStyle.TABLE_HEADER)
        )
        if (params.includeMachines) {
            summaryRows += listOf(
                StyledCell("Machines Fleet", style = XStyle.KPI_LABEL),
                StyledCell(num = dataset.machines.size.toDouble(), style = XStyle.KPI_VALUE),
                StyledCell("Registered plant equipment with asset codes, zones, models, groups, and live health statuses.", style = XStyle.DATA_EVEN_TEXT)
            )
        }
        if (params.includeWarehouseParts) {
            summaryRows += listOf(
                StyledCell("Warehouse Spare Parts", style = XStyle.KPI_LABEL),
                StyledCell(num = dataset.warehouseParts.size.toDouble(), style = XStyle.KPI_VALUE),
                StyledCell("Master catalog of part codes, specifications, supplier contacts, SKUs, lead times, and unit pricing.", style = XStyle.DATA_ODD_TEXT)
            )
        }
        if (params.includeTasks) {
            summaryRows += listOf(
                StyledCell("Maintenance Tasks (Overdue: $overdueTasks)", style = XStyle.KPI_LABEL),
                StyledCell(num = dataset.tasks.size.toDouble(), style = if (overdueTasks > 0) XStyle.BADGE_WARN else XStyle.KPI_VALUE),
                StyledCell("Scheduled preventive maintenance jobs with cadences, deadlines, assigned PIC, assistants, and reminders.", style = XStyle.DATA_EVEN_TEXT)
            )
        }
        if (params.includeTodos) {
            summaryRows += listOf(
                StyledCell("To-Do Reminders (Open: $openTodos)", style = XStyle.KPI_LABEL),
                StyledCell(num = dataset.todos.size.toDouble(), style = XStyle.KPI_VALUE),
                StyledCell("Personal or shop-floor follow-up checklists with repeat rules, priorities, and due triggers.", style = XStyle.DATA_ODD_TEXT)
            )
        }
        if (params.includeEngineers) {
            summaryRows += listOf(
                StyledCell("Engineers Roster", style = XStyle.KPI_LABEL),
                StyledCell(num = dataset.engineers.size.toDouble(), style = XStyle.KPI_VALUE),
                StyledCell("Maintenance technicians directory with badge codes, roles, shifts, and assigned task counts.", style = XStyle.DATA_EVEN_TEXT)
            )
        }
        if (params.includeLogs) {
            summaryRows += listOf(
                StyledCell("Service History ($doneCount Done · $rejectedCount Rejected)", style = XStyle.KPI_LABEL),
                StyledCell(num = dataset.logs.size.toDouble(), style = XStyle.KPI_VALUE),
                StyledCell("Completed & rejected job reports (${Formatters.formatDuration(totalMinutes)} total service duration) with spare parts used.", style = XStyle.DATA_ODD_TEXT)
            )
        }

        sheets += ExportSheetSpec(
            sheetName = "Summary",
            title = "MachinaLog — Facility Operations & Maintenance Export",
            explanation = "Overview of active export filters, section explanations, and live counts across selected MachinaLog menus.",
            headers = emptyList(),
            rows = summaryRows,
            isSummarySheet = true
        )

        // Sheet: Machines
        if (params.includeMachines) {
            val rows = dataset.machines.mapIndexed { idx, m ->
                val zebra = if (idx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                val groupName = m.groupId?.let { dataset.groupsById[it]?.name } ?: "Ungrouped"
                val statusStyle = when (m.status) {
                    MachineStatus.OPERATIONAL -> XStyle.BADGE_OK
                    MachineStatus.MAINTENANCE_DUE -> XStyle.BADGE_WARN
                    MachineStatus.MALFUNCTION -> XStyle.BADGE_CRITICAL
                }
                listOf(
                    StyledCell(m.assetCode, style = zebra),
                    StyledCell(m.name, style = zebra),
                    StyledCell(m.locationZone, style = zebra),
                    StyledCell(m.modelInfo, style = zebra),
                    StyledCell(m.status.name, style = statusStyle),
                    StyledCell(groupName, style = zebra),
                    StyledCell(m.notes.ifBlank { "-" }, style = zebra)
                )
            }
            val op = dataset.machines.count { it.status == MachineStatus.OPERATIONAL }
            val due = dataset.machines.count { it.status == MachineStatus.MAINTENANCE_DUE }
            val down = dataset.machines.count { it.status == MachineStatus.MALFUNCTION }
            sheets += ExportSheetSpec(
                sheetName = "Machines",
                title = "MachinaLog — Machines Fleet Directory (${dataset.machines.size})",
                explanation = "Plant equipment grouped by zone & custom group ($op Operational, $due Maint. Due, $down Malfunction). Column headers match Excel Import.",
                headers = listOf("Asset Code", "Machine Name", "Location Zone", "Model & SN", "Status", "Custom Group", "Notes"),
                rows = rows
            )
        }

        // Sheet: Warehouse Spare Parts
        if (params.includeWarehouseParts) {
            val rows = dataset.warehouseParts.mapIndexed { idx, p ->
                val zebra = if (idx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                val zebraNum = if (idx % 2 == 0) XStyle.DATA_EVEN_NUM else XStyle.DATA_ODD_NUM
                val sup = p.supplierId?.let { dataset.suppliersById[it] }
                listOf(
                    StyledCell(p.partCode, style = zebra),
                    StyledCell(p.partName.ifBlank { "-" }, style = zebra),
                    StyledCell(p.partDescription.ifBlank { "-" }, style = zebra),
                    StyledCell(p.defaultUnit, style = zebra),
                    StyledCell(sup?.companyName ?: "-", style = zebra),
                    StyledCell(sup?.supplierCode ?: "-", style = zebra),
                    StyledCell(p.supplierPartSku.ifBlank { "-" }, style = zebra),
                    if (p.unitPrice != null) StyledCell(num = p.unitPrice, style = zebraNum) else StyledCell("-", style = zebra),
                    StyledCell(p.currency.ifBlank { "USD" }, style = zebra),
                    if (p.leadTimeDays != null) StyledCell(num = p.leadTimeDays.toDouble(), style = zebraNum) else StyledCell("-", style = zebra)
                )
            }
            sheets += ExportSheetSpec(
                sheetName = "Warehouse Parts",
                title = "MachinaLog — Warehouse Spare Parts Catalog (${dataset.warehouseParts.size})",
                explanation = "Master spare parts inventory codes, technical specifications, linked suppliers, SKUs, pricing, and delivery lead times.",
                headers = listOf("Part Code / ID", "Part Name", "Description", "Default Unit", "Supplier Company", "Supplier Code", "Supplier SKU", "Unit Price", "Currency", "Lead Time (Days)"),
                rows = rows
            )
        }

        // Sheet: Maintenance Tasks
        if (params.includeTasks) {
            val rows = dataset.tasks.mapIndexed { idx, t ->
                val zebra = if (idx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                val zebraNum = if (idx % 2 == 0) XStyle.DATA_EVEN_NUM else XStyle.DATA_ODD_NUM
                val m = dataset.machinesById[t.machineId]
                val g = (t.groupId ?: m?.groupId)?.let { dataset.groupsById[it]?.name } ?: "Ungrouped"
                val prioStyle = when (t.priority) {
                    ReminderPriority.URGENT -> XStyle.BADGE_CRITICAL
                    ReminderPriority.HIGH -> XStyle.BADGE_WARN
                    ReminderPriority.NORMAL -> zebra
                }
                val isOverdue = t.deadlineMillis < now
                listOf(
                    StyledCell(m?.assetCode ?: "-", style = zebra),
                    StyledCell(m?.name ?: "Unknown", style = zebra),
                    StyledCell(t.title, style = zebra),
                    StyledCell(t.description.ifBlank { "-" }, style = zebra),
                    StyledCell(t.cadence.name, style = zebra),
                    StyledCell(Formatters.formatIsoDateTime(t.deadlineMillis), style = if (isOverdue) XStyle.BADGE_CRITICAL else zebra),
                    StyledCell(num = t.estimatedMinutes.toDouble(), style = zebraNum),
                    StyledCell(t.personInCharge, style = zebra),
                    StyledCell(t.assistantEngineers.ifBlank { "-" }, style = zebra),
                    StyledCell(t.priority.name, style = prioStyle),
                    StyledCell(g, style = zebra),
                    StyledCell(if (t.reminderEnabled) "YES" else "NO", style = if (t.reminderEnabled) XStyle.BADGE_OK else zebra),
                    StyledCell(num = t.reminderLeadHours.toDouble(), style = zebraNum)
                )
            }
            sheets += ExportSheetSpec(
                sheetName = "Maintenance Tasks",
                title = "MachinaLog — Active Maintenance Tasks (${dataset.tasks.size})",
                explanation = "Scheduled equipment tasks ($overdueTasks overdue). Repeatable cadences automatically regenerate after completion.",
                headers = listOf("Asset Code", "Machine", "Task Title", "Description", "Cadence", "Deadline", "Est. Minutes", "Person In Charge", "Assistant Engineers", "Priority", "Custom Group", "Reminder", "Reminder Lead Hours"),
                rows = rows
            )
        }

        // Sheet: To-Do Reminders
        if (params.includeTodos) {
            val rows = dataset.todos.mapIndexed { idx, td ->
                val zebra = if (idx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                val m = td.machineId?.let { dataset.machinesById[it] }
                val prioStyle = when (td.priority) {
                    ReminderPriority.URGENT -> XStyle.BADGE_CRITICAL
                    ReminderPriority.HIGH -> XStyle.BADGE_WARN
                    ReminderPriority.NORMAL -> zebra
                }
                listOf(
                    StyledCell(td.title, style = zebra),
                    StyledCell(td.notes.ifBlank { "-" }, style = zebra),
                    StyledCell(td.repeatRule.name, style = zebra),
                    StyledCell(Formatters.formatIsoDateTime(td.dueAtMillis), style = if (!td.isCompleted && td.dueAtMillis < now) XStyle.BADGE_CRITICAL else zebra),
                    StyledCell(td.priority.name, style = prioStyle),
                    StyledCell(td.personInCharge.ifBlank { "-" }, style = zebra),
                    StyledCell(m?.assetCode ?: "-", style = zebra),
                    StyledCell(if (td.isCompleted) "Completed" else "Open", style = if (td.isCompleted) XStyle.BADGE_OK else XStyle.BADGE_WARN)
                )
            }
            sheets += ExportSheetSpec(
                sheetName = "To-Do Reminders",
                title = "MachinaLog — To-Do Reminders (${dataset.todos.size})",
                explanation = "Checklist reminders ($openTodos open, ${dataset.todos.size - openTodos} completed) with repeat schedule and machine links.",
                headers = listOf("Title", "Notes", "Repeat Rule", "Trigger Date", "Priority", "Person In Charge", "Asset Code", "Status"),
                rows = rows
            )
        }

        // Sheet: Engineers
        if (params.includeEngineers) {
            val rows = dataset.engineers.mapIndexed { idx, eng ->
                val zebra = if (idx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                listOf(
                    StyledCell(eng.name, style = zebra),
                    StyledCell(eng.employeeCode.ifBlank { "-" }, style = zebra),
                    StyledCell(eng.role, style = zebra),
                    StyledCell(eng.shift, style = zebra)
                )
            }
            sheets += ExportSheetSpec(
                sheetName = "Engineers",
                title = "MachinaLog — Engineers Roster (${dataset.engineers.size})",
                explanation = "Registered maintenance engineers, employee badge codes, specializations, and shift assignments.",
                headers = listOf("Engineer Name", "Employee Code", "Role", "Shift"),
                rows = rows
            )
        }

        // Sheet: Service History & Spare Parts Used
        if (params.includeLogs) {
            val logRows = dataset.logs.mapIndexed { idx, item ->
                val zebra = if (idx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                val zebraNum = if (idx % 2 == 0) XStyle.DATA_EVEN_NUM else XStyle.DATA_ODD_NUM
                val l = item.log
                val m = dataset.machinesById[l.machineId]
                val g = m?.groupId?.let { dataset.groupsById[it]?.name } ?: "Ungrouped"
                val partsSummary = if (item.parts.isEmpty()) "None" else {
                    item.parts.joinToString("; ") { p ->
                        val idStr = if (p.partCode.isNotBlank()) "[${p.partCode}] " else ""
                        val srcStr = if (p.fromWarehouse) " [WH]" else ""
                        "$idStr${p.partName}$srcStr x${p.quantity} ${p.unit}"
                    }
                }
                val detailsCombined = if (l.outcome == TaskOutcome.REJECTED) {
                    listOfNotNull(
                        l.rejectionReason.takeIf { it.isNotBlank() }?.let { "Rejected: $it" },
                        l.malfunctionDetails.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                } else {
                    l.malfunctionDetails.ifBlank { "-" }
                }
                listOf(
                    StyledCell(Formatters.formatIsoDateTime(l.completedAtMillis), style = zebra),
                    StyledCell(l.outcome.label, style = if (l.outcome == TaskOutcome.DONE) XStyle.BADGE_OK else XStyle.BADGE_CRITICAL),
                    StyledCell(l.prioritySnapshot?.label ?: "-", style = zebra),
                    StyledCell(l.entryType.label, style = if (l.entryType == ServiceEntryType.MALFUNCTION_REPAIR) XStyle.BADGE_WARN else zebra),
                    StyledCell(l.severity.label, style = zebra),
                    StyledCell(m?.assetCode ?: "-", style = zebra),
                    StyledCell(m?.name ?: "Unknown", style = zebra),
                    StyledCell(g, style = zebra),
                    StyledCell(l.summaryTitle, style = zebra),
                    StyledCell(detailsCombined, style = zebra),
                    StyledCell(l.personInCharge, style = zebra),
                    StyledCell(l.assistantEngineers.ifBlank { "-" }, style = zebra),
                    StyledCell(num = l.serviceDurationMinutes.toDouble(), style = zebraNum),
                    StyledCell(if (l.outcome == TaskOutcome.REJECTED) "N/A" else if (l.deadlineWasMet) "Yes" else "Late", style = zebra),
                    StyledCell(partsSummary, style = zebra)
                )
            }
            sheets += ExportSheetSpec(
                sheetName = "Service History",
                title = "MachinaLog — Service & Malfunction History (${dataset.logs.size})",
                explanation = "Automated audit log of completed maintenance jobs and rejected requests ($doneCount Done, $rejectedCount Rejected).",
                headers = listOf("Recorded Date", "Outcome", "Priority", "Type", "Severity", "Asset Code", "Machine", "Custom Group", "Task Summary", "Details / Rejection Reason", "Person In Charge", "Assistant Engineers", "Service Time (min)", "On Time", "Spare Parts Used"),
                rows = logRows
            )

            val usedPartsRows = mutableListOf<List<StyledCell>>()
            var pIdx = 0
            dataset.logs.forEach { item ->
                val l = item.log
                val m = dataset.machinesById[l.machineId]
                item.parts.forEach { p ->
                    val zebra = if (pIdx % 2 == 0) XStyle.DATA_EVEN_TEXT else XStyle.DATA_ODD_TEXT
                    val zebraNum = if (pIdx % 2 == 0) XStyle.DATA_EVEN_NUM else XStyle.DATA_ODD_NUM
                    pIdx++
                    usedPartsRows += listOf(
                        StyledCell(Formatters.formatIsoDateTime(l.completedAtMillis), style = zebra),
                        StyledCell(m?.assetCode ?: "-", style = zebra),
                        StyledCell(m?.name ?: "Unknown", style = zebra),
                        StyledCell(p.partCode.ifBlank { "-" }, style = zebra),
                        StyledCell(p.partName, style = zebra),
                        StyledCell(p.partDescription.ifBlank { "-" }, style = zebra),
                        StyledCell(if (p.fromWarehouse) "Yes" else "No", style = if (p.fromWarehouse) XStyle.BADGE_OK else zebra),
                        StyledCell(num = p.quantity.toDouble(), style = zebraNum),
                        StyledCell(p.unit, style = zebra),
                        StyledCell(l.personInCharge, style = zebra)
                    )
                }
            }
            sheets += ExportSheetSpec(
                sheetName = "Spare Parts Used",
                title = "MachinaLog — Spare Parts Consumption Log ($pIdx entries)",
                explanation = "Line-by-line parts consumed across maintenance tasks and repairs, linked to source machines and technicians.",
                headers = listOf("Date", "Asset Code", "Machine", "Spare Part ID / No.", "Spare Part Name", "Spare Part Description", "From Warehouse", "Quantity", "Unit", "Technician (PIC)"),
                rows = usedPartsRows
            )
        }

        ZipOutputStream(out).use { zip ->
            writeZipEntry(zip, "[Content_Types].xml", contentTypesXml(sheets.size))
            writeZipEntry(zip, "_rels/.rels", rootRelsXml())
            writeZipEntry(zip, "xl/workbook.xml", workbookXml(sheets.map { it.sheetName }))
            writeZipEntry(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml(sheets.size))
            writeZipEntry(zip, "xl/styles.xml", stylesXml())
            sheets.forEachIndexed { idx, spec ->
                writeZipEntry(zip, "xl/worksheets/sheet${idx + 1}.xml", buildStyledSheetXml(spec))
            }
        }
    }

    private fun buildStyledSheetXml(spec: ExportSheetSpec): String {
        val colCount = maxOf(
            spec.headers.size,
            spec.rows.maxOfOrNull { it.size } ?: 0,
            3
        )
        val colWidths = IntArray(colCount) { 14 }
        spec.headers.forEachIndexed { cIdx, h ->
            colWidths[cIdx] = maxOf(colWidths[cIdx], h.length + 4)
        }
        spec.rows.forEach { row ->
            row.forEachIndexed { cIdx, cell ->
                if (cIdx < colCount) {
                    colWidths[cIdx] = maxOf(colWidths[cIdx], cell.displayLen + 3)
                }
            }
        }

        val allRows = mutableListOf<Pair<Int, List<StyledCell>>>()
        // Row 1: Title Banner
        allRows += 28 to (0 until colCount).map { cIdx ->
            StyledCell(text = if (cIdx == 0) spec.title else "", style = XStyle.TITLE_BANNER)
        }
        // Row 2: Explanation Banner
        allRows += 24 to (0 until colCount).map { cIdx ->
            StyledCell(text = if (cIdx == 0) spec.explanation else "", style = XStyle.EXPLANATION_BANNER)
        }
        // Row 3: Spacer
        allRows += 8 to emptyList()

        val headerRowNumber = if (spec.headers.isNotEmpty()) 4 else null
        if (spec.headers.isNotEmpty()) {
            allRows += 24 to spec.headers.map { StyledCell(text = it, style = XStyle.TABLE_HEADER) }
        }
        spec.rows.forEach { row ->
            val maxLen = row.maxOfOrNull { it.displayLen } ?: 0
            val ht = if (maxLen > 45) 30 else 20
            allRows += ht to row
        }

        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")

        if (headerRowNumber != null) {
            sb.append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="$headerRowNumber" topLeftCell="A${headerRowNumber + 1}" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        } else {
            sb.append("""<sheetViews><sheetView workbookViewId="0"/></sheetViews>""")
        }

        sb.append("<cols>")
        for (c in 0 until colCount) {
            val w = colWidths[c].coerceIn(12, 46)
            sb.append("""<col min="${c + 1}" max="${c + 1}" width="$w" customWidth="1"/>""")
        }
        sb.append("</cols>")

        sb.append("<sheetData>")
        allRows.forEachIndexed { rIdx, (heightPt, row) ->
            val rowNum = rIdx + 1
            sb.append("""<row r="$rowNum" ht="$heightPt" customHeight="1">""")
            row.forEachIndexed { cIdx, cell ->
                val ref = "${colRef(cIdx)}$rowNum"
                val sId = cell.style.id
                if (cell.num != null) {
                    sb.append("""<c r="$ref" s="$sId"><v>${cell.num}</v></c>""")
                } else {
                    sb.append("""<c r="$ref" t="inlineStr" s="$sId"><is><t>${escapeXml(cell.text)}</t></is></c>""")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData>")

        val lastCol = colRef(colCount - 1)
        sb.append("""<mergeCells count="2">""")
        sb.append("""<mergeCell ref="A1:${lastCol}1"/>""")
        sb.append("""<mergeCell ref="A2:${lastCol}2"/>""")
        sb.append("""</mergeCells>""")

        if (headerRowNumber != null) {
            val lastDataRow = maxOf(headerRowNumber, allRows.size)
            sb.append("""<autoFilter ref="A${headerRowNumber}:${lastCol}$lastDataRow"/>""")
        }

        sb.append("</worksheet>")
        return sb.toString()
    }

    // =========================================================================
    // STYLED PDF EXPORT (Title, Running Header & Footer, Explanations, Tables)
    // =========================================================================

    private data class PdfTableColumn(
        val header: String,
        val weight: Float,
        val alignRight: Boolean = false
    )

    private data class PdfTableCell(
        val text: String,
        val bgColor: Int? = null,
        val textColor: Int? = null,
        val bold: Boolean = false
    )

    fun writePdf(out: OutputStream, params: ExportFilterParams, dataset: ExportDataset) {
        val totalPages = renderPdfInternal(doc = null, params = params, dataset = dataset, totalPages = 1)
        val doc = PdfDocument()
        renderPdfInternal(doc = doc, params = params, dataset = dataset, totalPages = totalPages)
        doc.writeTo(out)
        doc.close()
    }

    private fun renderPdfInternal(
        doc: PdfDocument?,
        params: ExportFilterParams,
        dataset: ExportDataset,
        totalPages: Int
    ): Int {
        val now = System.currentTimeMillis()
        val scopeLabel = describeExportScope(params)
        val pageWidth = 595 // A4 points
        val pageHeight = 842
        val margin = 32f
        val contentWidth = pageWidth - margin * 2f
        val headerHeight = 44f
        val footerLimitY = pageHeight - 38f

        val navyColor = Color.parseColor("#1B4965")
        val slateHeaderBg = Color.parseColor("#1E3A5F")
        val stripeBg = Color.parseColor("#F8FAFC")
        val cardBg = Color.parseColor("#EFF6FF")
        val explainBg = Color.parseColor("#F1F5F9")
        val borderColor = Color.parseColor("#CBD5E1")
        val darkBorderColor = Color.parseColor("#94A3B8")

        val okBg = Color.parseColor("#DCFCE7")
        val okFg = Color.parseColor("#166534")
        val warnBg = Color.parseColor("#FEF3C7")
        val warnFg = Color.parseColor("#92400E")
        val errBg = Color.parseColor("#FEE2E2")
        val errFg = Color.parseColor("#991B1B")

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitleWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DBEAFE")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val runningHeaderLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = navyColor
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val runningHeaderRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val sectionTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = navyColor
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val explainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 8.2f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        }
        val tableHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 7.8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val cellBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 7.8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val boldBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val fillPaint = Paint().apply { style = Paint.Style.FILL }
        val strokePaint = Paint().apply {
            style = Paint.Style.STROKE
            color = borderColor
            strokeWidth = 0.7f
        }

        val dummyBitmap = if (doc == null) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) else null
        var currentPageObj: PdfDocument.Page? = null
        var canvas: Canvas = if (doc != null) {
            currentPageObj = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
            currentPageObj.canvas
        } else {
            Canvas(dummyBitmap!!)
        }
        var pageNum = 1
        var y = margin

        fun drawRunningHeaderAndFooter(c: Canvas, pNum: Int) {
            if (doc == null) return
            // Running Header
            fillPaint.color = navyColor
            c.drawRect(0f, 0f, pageWidth.toFloat(), 5f, fillPaint)
            c.drawText("MachinaLog CMMS · $scopeLabel", margin, 22f, runningHeaderLeftPaint)
            val stampStr = "Generated ${Formatters.formatDateTime(now)}"
            val sw = runningHeaderRightPaint.measureText(stampStr)
            c.drawText(stampStr, pageWidth - margin - sw, 22f, runningHeaderRightPaint)
            strokePaint.color = borderColor
            c.drawLine(margin, 29f, pageWidth - margin, 29f, strokePaint)

            // Running Footer
            val footerTop = pageHeight - 28f
            c.drawLine(margin, footerTop, pageWidth - margin, footerTop, strokePaint)
            c.drawText("MachinaLog Facility Export · Confidential Internal Maintenance Record", margin, pageHeight - 14f, runningHeaderRightPaint)
            val pageStr = "Page $pNum of $totalPages"
            val pw = runningHeaderLeftPaint.measureText(pageStr)
            c.drawText(pageStr, pageWidth - margin - pw, pageHeight - 14f, runningHeaderLeftPaint)
        }

        drawRunningHeaderAndFooter(canvas, 1)
        y = headerHeight

        fun startNewPage() {
            if (doc != null && currentPageObj != null) {
                doc.finishPage(currentPageObj)
            }
            pageNum++
            if (doc != null) {
                currentPageObj = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                canvas = currentPageObj!!.canvas
                drawRunningHeaderAndFooter(canvas, pageNum)
            }
            y = headerHeight
        }

        fun ensureSpace(needed: Float): Boolean {
            if (y + needed > footerLimitY) {
                startNewPage()
                return true
            }
            return false
        }

        fun wrapLines(text: String, maxWidth: Float, paint: Paint, maxLines: Int = 6): List<String> {
            val clean = text.replace("\n", " ").replace("\r", "").trim()
            if (clean.isEmpty()) return listOf("-")
            val words = clean.split(Regex("\\s+"))
            val outLines = mutableListOf<String>()
            val cur = StringBuilder()
            for (word in words) {
                if (paint.measureText(word) > maxWidth) {
                    if (cur.isNotEmpty()) {
                        outLines += cur.toString()
                        cur.clear()
                    }
                    var chunk = word
                    while (paint.measureText(chunk) > maxWidth && chunk.length > 3) {
                        var cut = chunk.length - 1
                        while (cut > 1 && paint.measureText(chunk.substring(0, cut)) > maxWidth) cut--
                        outLines += chunk.substring(0, cut)
                        chunk = chunk.substring(cut)
                        if (outLines.size >= maxLines) break
                    }
                    if (outLines.size < maxLines) cur.append(chunk)
                } else {
                    val cand = if (cur.isEmpty()) word else "$cur $word"
                    if (paint.measureText(cand) <= maxWidth) {
                        cur.clear().append(cand)
                    } else {
                        outLines += cur.toString()
                        cur.clear().append(word)
                    }
                }
                if (outLines.size >= maxLines) break
            }
            if (cur.isNotEmpty() && outLines.size < maxLines) {
                outLines += cur.toString()
            }
            return if (outLines.isEmpty()) listOf("-") else outLines.take(maxLines)
        }

        // Document Title Banner on Page 1
        val titleBannerH = 48f
        if (doc != null) {
            fillPaint.color = navyColor
            canvas.drawRoundRect(margin, y, margin + contentWidth, y + titleBannerH, 6f, 6f, fillPaint)
            canvas.drawText("MachinaLog — Equipment, Inventory & Maintenance Report", margin + 12f, y + 21f, titlePaint)
            canvas.drawText("Scope: $scopeLabel", margin + 12f, y + 37f, subtitleWhitePaint)
        }
        y += titleBannerH + 10f

        // Executive Filter & KPI Summary Card
        val machineLabel = params.machineId?.let { dataset.machinesById[it]?.let { m -> "${m.assetCode} ${m.name}" } } ?: "All Machines"
        val groupLabel = params.customGroupId?.let { dataset.groupsById[it]?.name } ?: "All Groups"
        val picLabel = params.personInCharge?.takeIf { it.isNotBlank() } ?: "All Engineers"
        val cadenceLabel = params.cadence?.label ?: "All Cadences"
        val outcomeLabel = params.outcome?.label ?: "All Outcomes"
        val periodLabel = "${params.startMillis?.let { Formatters.formatDateOnly(it) } ?: "Any"} to ${params.endMillis?.let { Formatters.formatDateOnly(it) } ?: "Present"}"

        val kpiParts = buildList {
            if (params.includeMachines) add("Machines: ${dataset.machines.size}")
            if (params.includeWarehouseParts) add("Spare Parts: ${dataset.warehouseParts.size}")
            if (params.includeTasks) add("Tasks: ${dataset.tasks.size}")
            if (params.includeTodos) add("To-Dos: ${dataset.todos.size}")
            if (params.includeEngineers) add("Engineers: ${dataset.engineers.size}")
            if (params.includeLogs) add("History: ${dataset.logs.size}")
        }.joinToString("  |  ")

        val summaryBoxH = 54f
        if (doc != null) {
            fillPaint.color = cardBg
            canvas.drawRoundRect(margin, y, margin + contentWidth, y + summaryBoxH, 5f, 5f, fillPaint)
            strokePaint.color = Color.parseColor("#BFDBFE")
            canvas.drawRoundRect(margin, y, margin + contentWidth, y + summaryBoxH, 5f, 5f, strokePaint)
            canvas.drawText("Filters: Machine=$machineLabel  ·  Group=$groupLabel  ·  Engineer=$picLabel", margin + 10f, y + 15f, bodyPaint)
            canvas.drawText("Cadence=$cadenceLabel  ·  Outcome=$outcomeLabel  ·  Period=$periodLabel", margin + 10f, y + 29f, bodyPaint)
            canvas.drawText("Totals: $kpiParts", margin + 10f, y + 44f, boldBodyPaint)
        }
        y += summaryBoxH + 14f

        fun drawSectionHeaderAndExplanation(sectionNum: Int, title: String, explanation: String) {
            val expLines = wrapLines(explanation, contentWidth - 16f, explainPaint, maxLines = 4)
            val expBoxH = 12f + expLines.size * 10.5f
            ensureSpace(22f + expBoxH + 34f)

            if (doc != null) {
                fillPaint.color = navyColor
                canvas.drawRect(margin, y, margin + 4f, y + 14f, fillPaint)
                canvas.drawText("$sectionNum. $title", margin + 10f, y + 12f, sectionTitlePaint)
            }
            y += 19f

            if (doc != null) {
                fillPaint.color = explainBg
                canvas.drawRoundRect(margin, y, margin + contentWidth, y + expBoxH, 4f, 4f, fillPaint)
                strokePaint.color = borderColor
                canvas.drawRoundRect(margin, y, margin + contentWidth, y + expBoxH, 4f, 4f, strokePaint)
                var ey = y + 13f
                expLines.forEach { line ->
                    canvas.drawText(line, margin + 8f, ey, explainPaint)
                    ey += 10.5f
                }
            }
            y += expBoxH + 8f
        }

        fun drawStyledTable(columns: List<PdfTableColumn>, rows: List<List<PdfTableCell>>, emptyText: String) {
            if (rows.isEmpty()) {
                ensureSpace(24f)
                if (doc != null) {
                    fillPaint.color = stripeBg
                    canvas.drawRect(margin, y, margin + contentWidth, y + 20f, fillPaint)
                    strokePaint.color = borderColor
                    canvas.drawRect(margin, y, margin + contentWidth, y + 20f, strokePaint)
                    canvas.drawText(emptyText, margin + 8f, y + 13f, explainPaint)
                }
                y += 28f
                return
            }

            val totalWeight = columns.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1f)
            val colWidths = columns.map { (it.weight / totalWeight) * contentWidth }
            val tableHeaderH = 20f

            fun drawTableHeaderRow() {
                if (doc != null) {
                    var x = margin
                    columns.forEachIndexed { idx, col ->
                        val w = colWidths[idx]
                        fillPaint.color = slateHeaderBg
                        canvas.drawRect(x, y, x + w, y + tableHeaderH, fillPaint)
                        strokePaint.color = darkBorderColor
                        canvas.drawRect(x, y, x + w, y + tableHeaderH, strokePaint)
                        val clipped = wrapLines(col.header, w - 8f, tableHeaderPaint, maxLines = 1).firstOrNull().orEmpty()
                        canvas.drawText(clipped, x + 4f, y + 13.5f, tableHeaderPaint)
                        x += w
                    }
                }
                y += tableHeaderH
            }

            ensureSpace(tableHeaderH + 20f)
            drawTableHeaderRow()

            rows.forEachIndexed { rIdx, cells ->
                val wrappedPerCol = columns.indices.map { cIdx ->
                    val cell = cells.getOrNull(cIdx) ?: PdfTableCell("-")
                    val p = if (cell.bold) cellBoldPaint else cellPaint
                    wrapLines(cell.text, colWidths[cIdx] - 8f, p, maxLines = 4)
                }
                val maxLines = wrappedPerCol.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
                val rowH = 8f + maxLines * 9.8f
                if (ensureSpace(rowH)) {
                    drawTableHeaderRow()
                }
                if (doc != null) {
                    val baseBg = if (rIdx % 2 == 0) Color.WHITE else stripeBg
                    var x = margin
                    columns.forEachIndexed { cIdx, col ->
                        val w = colWidths[cIdx]
                        val cell = cells.getOrNull(cIdx) ?: PdfTableCell("-")
                        fillPaint.color = cell.bgColor ?: baseBg
                        canvas.drawRect(x, y, x + w, y + rowH, fillPaint)
                        strokePaint.color = borderColor
                        canvas.drawRect(x, y, x + w, y + rowH, strokePaint)

                        val textP = if (cell.bold) Paint(cellBoldPaint) else Paint(cellPaint)
                        if (cell.textColor != null) textP.color = cell.textColor
                        var ty = y + 11.5f
                        wrappedPerCol[cIdx].forEach { line ->
                            val tx = if (col.alignRight) {
                                x + w - 4f - textP.measureText(line)
                            } else {
                                x + 4f
                            }
                            canvas.drawText(line, tx, ty, textP)
                            ty += 9.8f
                        }
                        x += w
                    }
                }
                y += rowH
            }
            y += 12f
        }

        var secIndex = 1

        // 1. Machines
        if (params.includeMachines) {
            val op = dataset.machines.count { it.status == MachineStatus.OPERATIONAL }
            val due = dataset.machines.count { it.status == MachineStatus.MAINTENANCE_DUE }
            val down = dataset.machines.count { it.status == MachineStatus.MALFUNCTION }
            val groupSummary = dataset.machines.groupBy { m -> m.groupId?.let { dataset.groupsById[it]?.name } ?: "Ungrouped" }
                .entries.take(4).joinToString(", ") { "${it.key} (${it.value.size})" }
            drawSectionHeaderAndExplanation(
                sectionNum = secIndex++,
                title = "Machines Fleet Directory (${dataset.machines.size})",
                explanation = "Plant equipment inventory showing asset codes, locations, models, custom groups ($groupSummary), and real-time health statuses ($op Operational, $due Maint. Due, $down Malfunction)."
            )
            val cols = listOf(
                PdfTableColumn("Code", 1.1f),
                PdfTableColumn("Machine Name", 2.0f),
                PdfTableColumn("Group", 1.4f),
                PdfTableColumn("Zone", 1.3f),
                PdfTableColumn("Model / SN", 1.5f),
                PdfTableColumn("Status", 1.2f),
                PdfTableColumn("Notes", 1.7f)
            )
            val rows = dataset.machines.map { m ->
                val gName = m.groupId?.let { dataset.groupsById[it]?.name } ?: "Ungrouped"
                val (sBg, sFg) = when (m.status) {
                    MachineStatus.OPERATIONAL -> okBg to okFg
                    MachineStatus.MAINTENANCE_DUE -> warnBg to warnFg
                    MachineStatus.MALFUNCTION -> errBg to errFg
                }
                listOf(
                    PdfTableCell(m.assetCode, bold = true),
                    PdfTableCell(m.name),
                    PdfTableCell(gName),
                    PdfTableCell(m.locationZone),
                    PdfTableCell(m.modelInfo),
                    PdfTableCell(m.status.label, bgColor = sBg, textColor = sFg, bold = true),
                    PdfTableCell(m.notes.ifBlank { "-" })
                )
            }
            drawStyledTable(cols, rows, "No machines matched the selected filters.")
        }

        // 2. Warehouse Spare Parts
        if (params.includeWarehouseParts) {
            val linkedCount = dataset.warehouseParts.count { it.supplierId != null }
            drawSectionHeaderAndExplanation(
                sectionNum = secIndex++,
                title = "Warehouse Spare Parts Catalog (${dataset.warehouseParts.size})",
                explanation = "Master spare parts reference list ($linkedCount linked to suppliers) detailing part codes, technical descriptions, approved suppliers, SKUs, unit prices, and lead times."
            )
            val cols = listOf(
                PdfTableColumn("Part Code", 1.3f),
                PdfTableColumn("Part Name", 1.8f),
                PdfTableColumn("Description", 2.3f),
                PdfTableColumn("Supplier", 1.7f),
                PdfTableColumn("Unit Price", 1.1f, alignRight = true),
                PdfTableColumn("Unit", 0.7f),
                PdfTableColumn("Lead", 0.7f, alignRight = true)
            )
            val rows = dataset.warehouseParts.map { p ->
                val sup = p.supplierId?.let { dataset.suppliersById[it]?.companyName } ?: "Not linked"
                listOf(
                    PdfTableCell(p.partCode, bold = true),
                    PdfTableCell(p.partName.ifBlank { "-" }),
                    PdfTableCell(p.partDescription.ifBlank { "-" }),
                    PdfTableCell(sup),
                    PdfTableCell(Formatters.formatCurrencyPrice(p.unitPrice, p.currency), bold = p.unitPrice != null),
                    PdfTableCell(p.defaultUnit),
                    PdfTableCell(p.leadTimeDays?.let { "${it}d" } ?: "-")
                )
            }
            drawStyledTable(cols, rows, "No warehouse spare parts are currently registered.")
        }

        // 3. Maintenance Tasks
        if (params.includeTasks) {
            val overdue = dataset.tasks.count { it.deadlineMillis < now }
            drawSectionHeaderAndExplanation(
                sectionNum = secIndex++,
                title = "Active Maintenance Tasks (${dataset.tasks.size})",
                explanation = "Upcoming and overdue scheduled maintenance jobs ($overdue overdue). Repeating cadences automatically schedule the next cycle once completed."
            )
            val cols = listOf(
                PdfTableColumn("Machine", 1.5f),
                PdfTableColumn("Task Title", 2.2f),
                PdfTableColumn("Group", 1.3f),
                PdfTableColumn("Cadence / Prio", 1.4f),
                PdfTableColumn("Deadline", 1.6f),
                PdfTableColumn("Engineers", 1.6f),
                PdfTableColumn("Est.", 0.7f, alignRight = true)
            )
            val rows = dataset.tasks.map { t ->
                val m = dataset.machinesById[t.machineId]
                val g = (t.groupId ?: m?.groupId)?.let { dataset.groupsById[it]?.name } ?: "Ungrouped"
                val isOverdue = t.deadlineMillis < now
                val prioBg = when (t.priority) {
                    ReminderPriority.URGENT -> errBg
                    ReminderPriority.HIGH -> warnBg
                    ReminderPriority.NORMAL -> null
                }
                val prioFg = when (t.priority) {
                    ReminderPriority.URGENT -> errFg
                    ReminderPriority.HIGH -> warnFg
                    ReminderPriority.NORMAL -> null
                }
                val asst = if (t.assistantEngineers.isNotBlank()) " (+ ${t.assistantEngineers})" else ""
                listOf(
                    PdfTableCell(m?.let { "${it.assetCode} ${it.name}" } ?: "-"),
                    PdfTableCell(t.title, bold = true),
                    PdfTableCell(g),
                    PdfTableCell("${t.cadence.label} · ${t.priority.label}", bgColor = prioBg, textColor = prioFg, bold = t.priority != ReminderPriority.NORMAL),
                    PdfTableCell("${Formatters.formatDateTime(t.deadlineMillis)}${if (isOverdue) " [OVERDUE]" else ""}", bgColor = if (isOverdue) errBg else null, textColor = if (isOverdue) errFg else null, bold = isOverdue),
                    PdfTableCell("${t.personInCharge}$asst"),
                    PdfTableCell("${t.estimatedMinutes}m")
                )
            }
            drawStyledTable(cols, rows, "No active maintenance tasks matched the selected filters.")
        }

        // 4. To-Do Reminders
        if (params.includeTodos) {
            val openCount = dataset.todos.count { !it.isCompleted }
            drawSectionHeaderAndExplanation(
                sectionNum = secIndex++,
                title = "To-Do Reminders ($openCount Open / ${dataset.todos.size} Total)",
                explanation = "Shop-floor checklists and follow-up reminders with optional machine links, repeat rules, priorities, and completion statuses."
            )
            val cols = listOf(
                PdfTableColumn("Reminder Title", 2.2f),
                PdfTableColumn("Notes", 2.0f),
                PdfTableColumn("Machine", 1.4f),
                PdfTableColumn("Repeat / Prio", 1.3f),
                PdfTableColumn("Due Date", 1.6f),
                PdfTableColumn("PIC", 1.2f),
                PdfTableColumn("Status", 0.9f)
            )
            val rows = dataset.todos.map { td ->
                val m = td.machineId?.let { dataset.machinesById[it] }
                val stBg = if (td.isCompleted) okBg else if (td.dueAtMillis < now) errBg else warnBg
                val stFg = if (td.isCompleted) okFg else if (td.dueAtMillis < now) errFg else warnFg
                listOf(
                    PdfTableCell(td.title, bold = true),
                    PdfTableCell(td.notes.ifBlank { "-" }),
                    PdfTableCell(m?.let { "${it.assetCode} ${it.name}" } ?: "General"),
                    PdfTableCell("${td.repeatRule.label} · ${td.priority.label}"),
                    PdfTableCell(Formatters.formatDateTime(td.dueAtMillis)),
                    PdfTableCell(td.personInCharge.ifBlank { "-" }),
                    PdfTableCell(if (td.isCompleted) "Done" else "Open", bgColor = stBg, textColor = stFg, bold = true)
                )
            }
            drawStyledTable(cols, rows, "No to-do reminders matched the selected filters.")
        }

        // 5. Engineers
        if (params.includeEngineers) {
            drawSectionHeaderAndExplanation(
                sectionNum = secIndex++,
                title = "Engineers Roster (${dataset.engineers.size})",
                explanation = "Maintenance personnel directory showing employee badge codes, specializations, shifts, and workload visibility."
            )
            val cols = listOf(
                PdfTableColumn("Badge Code", 1.3f),
                PdfTableColumn("Engineer Name", 2.2f),
                PdfTableColumn("Role / Specialty", 2.4f),
                PdfTableColumn("Shift", 1.6f)
            )
            val rows = dataset.engineers.map { eng ->
                listOf(
                    PdfTableCell(eng.employeeCode.ifBlank { "-" }, bold = true),
                    PdfTableCell(eng.name, bold = true),
                    PdfTableCell(eng.role),
                    PdfTableCell(eng.shift)
                )
            }
            drawStyledTable(cols, rows, "No engineers matched the selected filters.")
        }

        // 6. Service & Malfunction History
        if (params.includeLogs) {
            val doneCount = dataset.logs.count { it.log.outcome == TaskOutcome.DONE }
            val rejCount = dataset.logs.count { it.log.outcome == TaskOutcome.REJECTED }
            drawSectionHeaderAndExplanation(
                sectionNum = secIndex,
                title = "Service & Malfunction History (${dataset.logs.size})",
                explanation = "Automated maintenance audit trail ($doneCount Done, $rejCount Rejected) capturing recorded work, malfunction/rejection notes, engineers, duration, and spare parts consumed."
            )
            val cols = listOf(
                PdfTableColumn("Recorded", 1.4f),
                PdfTableColumn("Outcome", 1.0f),
                PdfTableColumn("Machine", 1.5f),
                PdfTableColumn("Summary & Details", 2.7f),
                PdfTableColumn("Engineers", 1.5f),
                PdfTableColumn("Parts / Time", 1.8f)
            )
            val rows = dataset.logs.map { item ->
                val l = item.log
                val m = dataset.machinesById[l.machineId]
                val isDone = l.outcome == TaskOutcome.DONE
                val detailText = buildString {
                    append(l.summaryTitle)
                    if (!isDone && l.rejectionReason.isNotBlank()) append(" — Rejected: ${l.rejectionReason}")
                    if (l.malfunctionDetails.isNotBlank()) append(" — ${l.malfunctionDetails}")
                }
                val partsStr = if (item.parts.isEmpty()) {
                    "${Formatters.formatDuration(l.serviceDurationMinutes)}"
                } else {
                    val pList = item.parts.joinToString("; ") { "${it.partCode.ifBlank { it.partName }} ×${it.quantity}" }
                    "${Formatters.formatDuration(l.serviceDurationMinutes)} · $pList"
                }
                val asst = if (l.assistantEngineers.isNotBlank()) " (+ ${l.assistantEngineers})" else ""
                listOf(
                    PdfTableCell(Formatters.formatDateTime(l.completedAtMillis)),
                    PdfTableCell(
                        "${l.outcome.label}${if (l.entryType == ServiceEntryType.MALFUNCTION_REPAIR) " (Malfunction)" else ""}",
                        bgColor = if (isDone) okBg else errBg,
                        textColor = if (isDone) okFg else errFg,
                        bold = true
                    ),
                    PdfTableCell(m?.let { "${it.assetCode} ${it.name}" } ?: "-"),
                    PdfTableCell(detailText),
                    PdfTableCell("${l.personInCharge}$asst"),
                    PdfTableCell(partsStr)
                )
            }
            drawStyledTable(cols, rows, "No task reports matched the selected filters.")
        }

        if (doc != null && currentPageObj != null) {
            doc.finishPage(currentPageObj)
        }
        dummyBitmap?.recycle()
        return pageNum
    }

    private fun writeZipEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun escapeXml(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> if (ch.code >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun colRef(colIndexZeroBased: Int): String {
        var idx = colIndexZeroBased
        val sb = StringBuilder()
        while (idx >= 0) {
            sb.insert(0, ('A'.code + (idx % 26)).toChar())
            idx = (idx / 26) - 1
        }
        return sb.toString()
    }

    private fun contentTypesXml(sheetCount: Int): String {
        val overrides = (1..sheetCount).joinToString("\n  ") { i ->
            """<Override PartName="/xl/worksheets/sheet$i.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
  $overrides
</Types>"""
    }

    private fun rootRelsXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private fun workbookXml(sheetNames: List<String>): String {
        val sheetsXml = sheetNames.mapIndexed { idx, name ->
            val cleanName = escapeXml(name.take(31))
            """<sheet name="$cleanName" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
        }.joinToString("\n    ")
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    $sheetsXml
  </sheets>
</workbook>"""
    }

    private fun workbookRelsXml(sheetCount: Int): String {
        val rels = (1..sheetCount).joinToString("\n  ") { i ->
            """<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$i.xml"/>"""
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  $rels
  <Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""
    }

    private fun stylesXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="7">
    <font><sz val="10"/><color rgb="FF1E293B"/><name val="Calibri"/></font>
    <font><b/><sz val="14"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><i/><sz val="10"/><color rgb="FF1E3A8A"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><b/><sz val="10"/><color rgb="FF991B1B"/><name val="Calibri"/></font>
    <font><b/><sz val="10"/><color rgb="FF166534"/><name val="Calibri"/></font>
    <font><b/><sz val="10"/><color rgb="FF92400E"/><name val="Calibri"/></font>
  </fonts>
  <fills count="10">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1B4965"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFEFF6FF"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1E3A5F"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF8FAFC"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFEE2E2"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDCFCE7"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFEF3C7"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFE0F2FE"/></patternFill></fill>
  </fills>
  <borders count="3">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFCBD5E1"/></left>
      <right style="thin"><color rgb="FFCBD5E1"/></right>
      <top style="thin"><color rgb="FFCBD5E1"/></top>
      <bottom style="thin"><color rgb="FFCBD5E1"/></bottom>
      <diagonal/>
    </border>
    <border>
      <left style="thin"><color rgb="FF0F172A"/></left>
      <right style="thin"><color rgb="FF0F172A"/></right>
      <top style="thin"><color rgb="FF0F172A"/></top>
      <bottom style="medium"><color rgb="FF0F172A"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="13">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment horizontal="left" vertical="center"/></xf>
    <xf numFmtId="0" fontId="2" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="3" fillId="4" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="5" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="5" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="0" fontId="4" fillId="6" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="5" fillId="7" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="6" fillId="8" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="9" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
  </cellXfs>
</styleSheet>"""
}
