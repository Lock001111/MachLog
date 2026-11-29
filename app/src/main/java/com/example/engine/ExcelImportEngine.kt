package com.example.engine

import android.content.Context
import android.net.Uri
import com.example.data.AppPreferences
import com.example.data.Cadence
import com.example.data.CustomGroupEntity
import com.example.data.EngineerEntity
import com.example.data.GroupScope
import com.example.data.MachinaDao
import com.example.data.MachineEntity
import com.example.data.MachineStatus
import com.example.data.MaintenanceTaskEntity
import com.example.data.ReminderPriority
import com.example.data.RepeatRule
import com.example.data.SupplierEntity
import com.example.data.TodoReminderEntity
import com.example.data.WarehousePartEntity
import com.example.data.parseEngineerList
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.SAXParserFactory

data class ImportedGroupRow(
    val name: String,
    val scope: GroupScope,
    val colorKey: String
)

data class ImportedMachineRow(
    val assetCode: String,
    val name: String,
    val locationZone: String,
    val modelInfo: String,
    val status: MachineStatus,
    val groupName: String,
    val notes: String
)

data class ImportedTaskRow(
    val assetCode: String,
    val title: String,
    val description: String,
    val cadence: Cadence,
    val deadlineMillis: Long,
    val estimatedMinutes: Int,
    val personInCharge: String,
    val assistantEngineers: String = "",
    val priority: ReminderPriority = ReminderPriority.NORMAL,
    val groupName: String,
    val reminderEnabled: Boolean,
    val reminderLeadHours: Int = 24,
    val hasExplicitDeadline: Boolean = true
)

data class ImportedTodoRow(
    val title: String,
    val notes: String,
    val repeatRule: RepeatRule,
    val dueAtMillis: Long,
    val priority: ReminderPriority,
    val personInCharge: String,
    val assetCode: String,
    val hasExplicitDue: Boolean = true
)

data class ImportedWarehousePartRow(
    val partCode: String,
    val partName: String,
    val partDescription: String,
    val defaultUnit: String,
    val supplierRef: String = "",
    val supplierPartSku: String = "",
    val unitPrice: Double? = null,
    val currency: String = "USD",
    val leadTimeDays: Int? = null
)

data class ImportedEngineerRow(
    val name: String,
    val employeeCode: String = "",
    val role: String = "Maintenance Engineer",
    val shift: String = "Day Shift"
)

data class ExcelColumnMapping(
    val fieldLabel: String,
    val required: Boolean = false,
    val matchedHeader: String? = null
) {
    val matched: Boolean get() = matchedHeader != null
}

data class ExcelSheetDetection(
    val sheetName: String,
    val detectedCategory: String,
    val headerRowNumber: Int,
    val rawHeaders: List<String>,
    val columnMappings: List<ExcelColumnMapping>,
    val parsedRowCount: Int,
    val sampleRows: List<List<String>>
)

enum class ConflictResolution {
    KEEP_EXISTING,
    APPLY_INCOMING
}

data class FieldDifference(
    val fieldLabel: String,
    val existingValue: String,
    val incomingValue: String
)

data class ImportConflictItem(
    val conflictKey: String,
    val category: String,
    val recordLabel: String,
    val summaryTitle: String,
    val differences: List<FieldDifference>,
    val isMinorDiff: Boolean
)

data class CategoryDiffStats(
    val newCount: Int = 0,
    val updatedCount: Int = 0,
    val unchangedSkippedCount: Int = 0
) {
    val totalInWorkbook: Int get() = newCount + updatedCount + unchangedSkippedCount
    val totalApplied: Int get() = newCount + updatedCount
}

data class ExcelDiffSummary(
    val groups: CategoryDiffStats = CategoryDiffStats(),
    val machines: CategoryDiffStats = CategoryDiffStats(),
    val tasks: CategoryDiffStats = CategoryDiffStats(),
    val todos: CategoryDiffStats = CategoryDiffStats(),
    val warehouseParts: CategoryDiffStats = CategoryDiffStats(),
    val engineers: CategoryDiffStats = CategoryDiffStats(),
    val missingMachineCodesForTasks: List<String> = emptyList(),
    val conflicts: List<ImportConflictItem> = emptyList(),
    val skippedConflictsCount: Int = 0
) {
    val totalNew: Int
        get() = groups.newCount + machines.newCount + tasks.newCount + todos.newCount + warehouseParts.newCount + engineers.newCount
    val totalUpdated: Int
        get() = groups.updatedCount + machines.updatedCount + tasks.updatedCount + todos.updatedCount + warehouseParts.updatedCount + engineers.updatedCount
    val totalSkippedDuplicates: Int
        get() = groups.unchangedSkippedCount + machines.unchangedSkippedCount + tasks.unchangedSkippedCount + todos.unchangedSkippedCount + warehouseParts.unchangedSkippedCount + engineers.unchangedSkippedCount
    val totalChanges: Int
        get() = totalNew + totalUpdated
    val minorConflictsCount: Int
        get() = conflicts.count { it.isMinorDiff }
}

data class ExcelCommitResult(
    val summary: ExcelDiffSummary
) {
    fun formatSummaryMessage(): String = buildString {
        append("Added ${summary.totalNew}, Updated ${summary.totalUpdated}, Skipped ${summary.totalSkippedDuplicates} duplicates")
        if (summary.skippedConflictsCount > 0) {
            append(" (${summary.skippedConflictsCount} existing kept)")
        }
    }
}

data class ExcelImportPreview(
    val groups: List<ImportedGroupRow>,
    val machines: List<ImportedMachineRow>,
    val tasks: List<ImportedTaskRow>,
    val todos: List<ImportedTodoRow>,
    val warehouseParts: List<ImportedWarehousePartRow> = emptyList(),
    val warnings: List<String>,
    val engineers: List<ImportedEngineerRow> = emptyList(),
    val sheetDetections: List<ExcelSheetDetection> = emptyList(),
    val diffSummary: ExcelDiffSummary? = null
) {
    val totalRecords: Int get() = groups.size + machines.size + tasks.size + todos.size + warehouseParts.size + engineers.size
}

private enum class SheetCategory(val displayName: String) {
    SKIPPED("Skipped (Report / Reference Sheet)"),
    GROUPS("Custom Groups"),
    MACHINES("Machines"),
    WAREHOUSE_PARTS("Warehouse Spare Parts"),
    TASKS("Maintenance Tasks"),
    TODOS("To-Do Reminders"),
    ENGINEERS("Engineers")
}

private data class IndexedSheetRow(
    val excelRowNumber: Int,
    val cells: List<String>
)

object ExcelImportEngine {

    fun parseFromUri(context: Context, uri: Uri, defaultEngineer: String): ExcelImportPreview? {
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            parseXlsx(stream, defaultEngineer)
        }
    }

    fun parseXlsx(inputStream: InputStream, defaultEngineer: String = "Service Engineer"): ExcelImportPreview {
        val zipEntries = mutableMapOf<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    zipEntries[entry.name] = zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }

        val sharedStrings = zipEntries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetTargets = resolveWorkbookSheets(zipEntries)

        val groups = mutableListOf<ImportedGroupRow>()
        val machines = mutableListOf<ImportedMachineRow>()
        val tasks = mutableListOf<ImportedTaskRow>()
        val todos = mutableListOf<ImportedTodoRow>()
        val warehouseParts = mutableListOf<ImportedWarehousePartRow>()
        val engineers = mutableListOf<ImportedEngineerRow>()
        val warnings = mutableListOf<String>()
        val sheetDetections = mutableListOf<ExcelSheetDetection>()

        for ((sheetName, path) in sheetTargets) {
            val bytes = zipEntries[path] ?: continue
            val indexedRows = parseWorksheetRowsIndexed(bytes, sharedStrings)
            if (indexedRows.isEmpty()) continue

            val categoryByName = detectCategoryBySheetName(sheetName)
            if (categoryByName == SheetCategory.SKIPPED) {
                sheetDetections += ExcelSheetDetection(
                    sheetName = sheetName,
                    detectedCategory = SheetCategory.SKIPPED.displayName,
                    headerRowNumber = 1,
                    rawHeaders = emptyList(),
                    columnMappings = emptyList(),
                    parsedRowCount = 0,
                    sampleRows = emptyList()
                )
                continue
            }

            val headerIdx = findBestHeaderRowIndex(indexedRows, categoryByName)
            if (headerIdx >= indexedRows.size - 1) continue

            val headerRowObj = indexedRows[headerIdx]
            val rawHeaders = headerRowObj.cells.map { it.trim() }
            val lowerHeaders = rawHeaders.map { it.lowercase() }
            val dataRows = indexedRows.subList(headerIdx + 1, indexedRows.size).map { it.cells }

            val resolvedCategory = categoryByName ?: inferCategoryFromHeaders(lowerHeaders)
            if (resolvedCategory == null || resolvedCategory == SheetCategory.SKIPPED) {
                sheetDetections += ExcelSheetDetection(
                    sheetName = sheetName,
                    detectedCategory = "Unrecognized Sheet",
                    headerRowNumber = headerRowObj.excelRowNumber,
                    rawHeaders = rawHeaders.filter { it.isNotEmpty() },
                    columnMappings = emptyList(),
                    parsedRowCount = 0,
                    sampleRows = dataRows.take(2)
                )
                continue
            }

            val (parsedCount, mappings) = when (resolvedCategory) {
                SheetCategory.GROUPS -> {
                    val before = groups.size
                    parseGroupsSheet(dataRows, lowerHeaders, groups)
                    (groups.size - before) to buildGroupColumnMappings(rawHeaders, lowerHeaders)
                }
                SheetCategory.MACHINES -> {
                    val before = machines.size
                    parseMachinesSheet(dataRows, lowerHeaders, machines, warnings)
                    (machines.size - before) to buildMachineColumnMappings(rawHeaders, lowerHeaders)
                }
                SheetCategory.WAREHOUSE_PARTS -> {
                    val before = warehouseParts.size
                    parseWarehousePartsSheet(dataRows, lowerHeaders, warehouseParts)
                    (warehouseParts.size - before) to buildWarehousePartColumnMappings(rawHeaders, lowerHeaders)
                }
                SheetCategory.TASKS -> {
                    val before = tasks.size
                    parseTasksSheet(dataRows, lowerHeaders, defaultEngineer, tasks, warnings)
                    (tasks.size - before) to buildTaskColumnMappings(rawHeaders, lowerHeaders)
                }
                SheetCategory.TODOS -> {
                    val before = todos.size
                    parseTodosSheet(dataRows, lowerHeaders, defaultEngineer, todos)
                    (todos.size - before) to buildTodoColumnMappings(rawHeaders, lowerHeaders)
                }
                SheetCategory.ENGINEERS -> {
                    val before = engineers.size
                    parseEngineersSheet(dataRows, lowerHeaders, engineers)
                    (engineers.size - before) to buildEngineerColumnMappings(rawHeaders, lowerHeaders)
                }
                SheetCategory.SKIPPED -> 0 to emptyList()
            }

            sheetDetections += ExcelSheetDetection(
                sheetName = sheetName,
                detectedCategory = resolvedCategory.displayName,
                headerRowNumber = headerRowObj.excelRowNumber,
                rawHeaders = rawHeaders,
                columnMappings = mappings,
                parsedRowCount = parsedCount,
                sampleRows = dataRows.filter { row -> row.any { it.isNotBlank() } }.take(3)
            )
        }

        if (groups.isEmpty() && machines.isEmpty() && tasks.isEmpty() && todos.isEmpty() && warehouseParts.isEmpty() && engineers.isEmpty()) {
            warnings += "No recognizable MachinaLog columns found. Download the Excel Template for expected headers."
        }

        return ExcelImportPreview(
            groups = groups,
            machines = machines,
            tasks = tasks,
            todos = todos,
            warehouseParts = warehouseParts,
            warnings = warnings,
            engineers = engineers,
            sheetDetections = sheetDetections
        )
    }

    private fun detectCategoryBySheetName(sheetName: String): SheetCategory? {
        val lower = sheetName.lowercase().trim()
        return when {
            lower.contains("summary") || lower.contains("history") || lower.contains("spare parts used") -> SheetCategory.SKIPPED
            lower.contains("group") -> SheetCategory.GROUPS
            lower.contains("machine") && !lower.contains("task") -> SheetCategory.MACHINES
            lower.contains("engineer") || lower.contains("technician") || lower.contains("roster") || lower.contains("staff") -> SheetCategory.ENGINEERS
            lower.contains("task") || lower.contains("pm") || lower.contains("schedule") -> SheetCategory.TASKS
            lower.contains("todo") || lower.contains("to-do") || lower.contains("reminder") -> SheetCategory.TODOS
            (lower.contains("warehouse") || lower.contains("inventory") || lower.contains("spare") || lower.contains("part")) && !lower.contains("used") ->
                SheetCategory.WAREHOUSE_PARTS
            else -> null
        }
    }

    private fun inferCategoryFromHeaders(headers: List<String>): SheetCategory? {
        return when {
            headers.any {
                it.contains("part code") || it.contains("part id") ||
                    it.contains("part no") || it.contains("part number") ||
                    it.contains("spare part") || it.contains("sku")
            } -> SheetCategory.WAREHOUSE_PARTS
            headers.any {
                it.contains("employee") || it.contains("badge") ||
                    (it.contains("engineer") && (it.contains("role") || it.contains("shift")))
            } -> SheetCategory.ENGINEERS
            headers.any { it.contains("cadence") || it.contains("task") || it.contains("deadline") } &&
                !headers.any { it.contains("repeat") } -> SheetCategory.TASKS
            headers.any { it.contains("repeat") || it.contains("trigger date") } -> SheetCategory.TODOS
            headers.any { it.contains("asset") || it.contains("model") || it.contains("machine") } -> SheetCategory.MACHINES
            headers.any { it.contains("group") } -> SheetCategory.GROUPS
            else -> null
        }
    }

    private fun findBestHeaderRowIndex(rows: List<IndexedSheetRow>, hint: SheetCategory?): Int {
        val keywords = when (hint) {
            SheetCategory.GROUPS -> listOf("group name", "scope", "color", "group")
            SheetCategory.MACHINES -> listOf("asset code", "machine name", "location", "model", "status", "notes")
            SheetCategory.WAREHOUSE_PARTS -> listOf("part code", "part id", "part name", "description", "unit", "supplier", "price", "sku")
            SheetCategory.TASKS -> listOf("asset code", "task title", "title", "cadence", "deadline", "person in charge", "priority", "est")
            SheetCategory.TODOS -> listOf("title", "notes", "repeat", "trigger", "due", "priority", "person in charge")
            SheetCategory.ENGINEERS -> listOf("name", "engineer", "employee", "badge", "role", "shift")
            else -> listOf(
                "asset code", "machine name", "part code", "part name", "task title",
                "cadence", "deadline", "repeat", "trigger", "employee", "shift", "group name", "scope"
            )
        }
        val limit = minOf(rows.size, 10)
        var bestIdx = 0
        var bestScore = -1
        for (i in 0 until limit) {
            val nonEmpty = rows[i].cells.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (nonEmpty.size < 2) continue
            val hits = nonEmpty.count { cell -> keywords.any { kw -> cell == kw || cell.contains(kw) } }
            val score = hits * 10 + minOf(nonEmpty.size, 12)
            if (hits > 0 && score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun matchedHeaderText(rawHeaders: List<String>, lowerHeaders: List<String>, vararg needles: String): String? {
        val idx = findCol(lowerHeaders, *needles)
        return if (idx >= 0) rawHeaders.getOrNull(idx)?.takeIf { it.isNotBlank() } else null
    }

    private fun buildGroupColumnMappings(raw: List<String>, lower: List<String>) = listOf(
        ExcelColumnMapping("Group Name", required = true, matchedHeaderText(raw, lower, "group name", "name", "group")),
        ExcelColumnMapping("Scope", required = false, matchedHeaderText(raw, lower, "scope")),
        ExcelColumnMapping("Color Key", required = false, matchedHeaderText(raw, lower, "color"))
    )

    private fun buildMachineColumnMappings(raw: List<String>, lower: List<String>) = listOf(
        ExcelColumnMapping("Asset Code", required = true, matchedHeaderText(raw, lower, "asset code", "asset", "machine id", "code")),
        ExcelColumnMapping("Machine Name", required = true, matchedHeaderText(raw, lower, "machine name", "name", "machine")),
        ExcelColumnMapping("Location Zone", required = false, matchedHeaderText(raw, lower, "location zone", "location", "zone", "bay", "line")),
        ExcelColumnMapping("Model & SN", required = false, matchedHeaderText(raw, lower, "model", "serial", "sn")),
        ExcelColumnMapping("Status", required = false, matchedHeaderText(raw, lower, "status")),
        ExcelColumnMapping("Custom Group", required = false, matchedHeaderText(raw, lower, "custom group", "group")),
        ExcelColumnMapping("Notes", required = false, matchedHeaderText(raw, lower, "notes", "note", "remark"))
    )

    private fun buildWarehousePartColumnMappings(raw: List<String>, lower: List<String>) = listOf(
        ExcelColumnMapping("Part Code / ID", required = true, matchedHeaderText(raw, lower, "part code", "part id", "part no", "part number", "spare part id", "sku", "code")),
        ExcelColumnMapping("Part Name", required = false, matchedHeaderText(raw, lower, "part name", "name", "title")),
        ExcelColumnMapping("Description", required = false, matchedHeaderText(raw, lower, "description", "part description", "spec", "detail")),
        ExcelColumnMapping("Default Unit", required = false, matchedHeaderText(raw, lower, "default unit", "unit", "uom")),
        ExcelColumnMapping("Supplier", required = false, matchedHeaderText(raw, lower, "supplier name", "supplier", "vendor")),
        ExcelColumnMapping("Unit Price", required = false, matchedHeaderText(raw, lower, "unit price", "price", "cost")),
        ExcelColumnMapping("Currency", required = false, matchedHeaderText(raw, lower, "currency", "curr")),
        ExcelColumnMapping("Supplier SKU", required = false, matchedHeaderText(raw, lower, "supplier sku", "vendor sku")),
        ExcelColumnMapping("Lead Time (Days)", required = false, matchedHeaderText(raw, lower, "lead time", "lead days"))
    )

    private fun buildTaskColumnMappings(raw: List<String>, lower: List<String>) = listOf(
        ExcelColumnMapping("Asset Code / Machine", required = true, matchedHeaderText(raw, lower, "asset code", "asset", "machine code", "machine id", "machine", "equipment")),
        ExcelColumnMapping("Task Title", required = true, matchedHeaderText(raw, lower, "task title", "title", "task", "activity")),
        ExcelColumnMapping("Description", required = false, matchedHeaderText(raw, lower, "description", "checklist", "notes")),
        ExcelColumnMapping("Cadence", required = false, matchedHeaderText(raw, lower, "cadence", "frequency", "period")),
        ExcelColumnMapping("Deadline", required = false, matchedHeaderText(raw, lower, "deadline", "due date", "due")),
        ExcelColumnMapping("Est. Minutes", required = false, matchedHeaderText(raw, lower, "est. minutes", "est", "minutes", "time")),
        ExcelColumnMapping("Person In Charge", required = false, matchedHeaderText(raw, lower, "person in charge", "pic", "engineer", "technician", "assigned")),
        ExcelColumnMapping("Assistant Engineers", required = false, matchedHeaderText(raw, lower, "assistant", "helpers", "co-engineer")),
        ExcelColumnMapping("Priority", required = false, matchedHeaderText(raw, lower, "priority")),
        ExcelColumnMapping("Custom Group", required = false, matchedHeaderText(raw, lower, "custom group", "group")),
        ExcelColumnMapping("Reminder", required = false, matchedHeaderText(raw, lower, "reminder")),
        ExcelColumnMapping("Reminder Lead Hours", required = false, matchedHeaderText(raw, lower, "reminder lead hours", "lead hours", "lead time"))
    )

    private fun buildTodoColumnMappings(raw: List<String>, lower: List<String>) = listOf(
        ExcelColumnMapping("Title", required = true, matchedHeaderText(raw, lower, "title", "reminder")),
        ExcelColumnMapping("Notes", required = false, matchedHeaderText(raw, lower, "notes", "detail")),
        ExcelColumnMapping("Repeat Rule", required = false, matchedHeaderText(raw, lower, "repeat", "frequency")),
        ExcelColumnMapping("Trigger / Due Date", required = false, matchedHeaderText(raw, lower, "trigger", "due", "date")),
        ExcelColumnMapping("Priority", required = false, matchedHeaderText(raw, lower, "priority")),
        ExcelColumnMapping("Person In Charge", required = false, matchedHeaderText(raw, lower, "person in charge", "pic", "engineer")),
        ExcelColumnMapping("Asset Code", required = false, matchedHeaderText(raw, lower, "asset code", "asset", "machine"))
    )

    private fun buildEngineerColumnMappings(raw: List<String>, lower: List<String>) = listOf(
        ExcelColumnMapping("Engineer Name", required = true, matchedHeaderText(raw, lower, "engineer name", "full name", "name", "technician")),
        ExcelColumnMapping("Employee / Badge ID", required = false, matchedHeaderText(raw, lower, "employee id", "employee code", "badge id", "badge", "emp id", "code")),
        ExcelColumnMapping("Role", required = false, matchedHeaderText(raw, lower, "role", "title", "position")),
        ExcelColumnMapping("Shift", required = false, matchedHeaderText(raw, lower, "shift", "schedule"))
    )

    private data class DedupedList<T>(
        val items: List<T>,
        val intraFileDuplicatesSkipped: Int
    )

    private fun <T> deduplicateByKey(
        rows: List<T>,
        keySelector: (T) -> String
    ): DedupedList<T> {
        val ordered = LinkedHashMap<String, T>()
        var intraDuplicates = 0
        for (row in rows) {
            val key = keySelector(row)
            if (ordered.containsKey(key)) {
                intraDuplicates++
            }
            ordered[key] = row
        }
        return DedupedList(ordered.values.toList(), intraDuplicates)
    }

    private fun findMatchedMachine(
        incoming: ImportedMachineRow,
        byCode: Map<String, MachineEntity>,
        byUniqueName: Map<String, MachineEntity>
    ): MachineEntity? {
        val code = incoming.assetCode.trim().uppercase()
        byCode[code]?.let { return it }
        val nameLower = incoming.name.trim().lowercase()
        return if (nameLower.isNotEmpty()) byUniqueName[nameLower] else null
    }

    private fun findMatchedPart(
        incoming: ImportedWarehousePartRow,
        byCode: Map<String, WarehousePartEntity>,
        byUniqueName: Map<String, WarehousePartEntity>
    ): WarehousePartEntity? {
        val code = incoming.partCode.trim().uppercase()
        byCode[code]?.let { return it }
        val nameLower = incoming.partName.trim().lowercase()
        return if (nameLower.isNotEmpty()) byUniqueName[nameLower] else null
    }

    private fun findMatchedEngineer(
        incoming: ImportedEngineerRow,
        byCode: Map<String, EngineerEntity>,
        byName: Map<String, EngineerEntity>
    ): EngineerEntity? {
        val code = incoming.employeeCode.trim().uppercase()
        if (code.isNotEmpty()) {
            byCode[code]?.let { return it }
        }
        return byName[incoming.name.trim().lowercase()]
    }

    fun computeDiffSummary(
        preview: ExcelImportPreview,
        existingGroups: List<CustomGroupEntity>,
        existingMachines: List<MachineEntity>,
        existingTasks: List<MaintenanceTaskEntity>,
        existingTodos: List<TodoReminderEntity>,
        existingWarehouseParts: List<WarehousePartEntity>,
        existingEngineers: List<EngineerEntity> = emptyList(),
        existingSuppliers: List<SupplierEntity> = emptyList(),
        replaceExisting: Boolean = false
    ): ExcelDiffSummary {
        if (replaceExisting) {
            val dGroups = deduplicateByKey(preview.groups) { it.name.trim().lowercase() }
            val dMachines = deduplicateByKey(preview.machines) { it.assetCode.trim().uppercase() }
            val machineCodes = dMachines.items.map { it.assetCode.trim().uppercase() }.toSet()
            val machineNames = dMachines.items.associate { it.name.trim().lowercase() to it.assetCode.trim().uppercase() }
            val validTasks = preview.tasks.filter {
                val c = it.assetCode.trim().uppercase()
                c in machineCodes || it.assetCode.trim().lowercase() in machineNames
            }
            val missingCodes = preview.tasks
                .filter {
                    val c = it.assetCode.trim().uppercase()
                    c !in machineCodes && it.assetCode.trim().lowercase() !in machineNames
                }
                .map { it.assetCode.trim().uppercase() }
                .distinct()
            val dTasks = deduplicateByKey(validTasks) {
                val resolved = if (it.assetCode.trim().uppercase() in machineCodes) {
                    it.assetCode.trim().uppercase()
                } else {
                    machineNames[it.assetCode.trim().lowercase()] ?: it.assetCode.trim().uppercase()
                }
                "$resolved|${it.title.trim().lowercase()}|${it.cadence.name}"
            }
            val dTodos = deduplicateByKey(preview.todos) {
                "${it.assetCode.trim().uppercase()}|${it.title.trim().lowercase()}|${it.repeatRule.name}"
            }
            val dParts = deduplicateByKey(preview.warehouseParts) { it.partCode.trim().uppercase() }
            val dEngs = deduplicateByKey(preview.engineers) {
                it.employeeCode.trim().uppercase().ifEmpty { it.name.trim().lowercase() }
            }

            return ExcelDiffSummary(
                groups = CategoryDiffStats(newCount = dGroups.items.size, unchangedSkippedCount = dGroups.intraFileDuplicatesSkipped),
                machines = CategoryDiffStats(newCount = dMachines.items.size, unchangedSkippedCount = dMachines.intraFileDuplicatesSkipped),
                tasks = CategoryDiffStats(newCount = dTasks.items.size, unchangedSkippedCount = dTasks.intraFileDuplicatesSkipped),
                todos = CategoryDiffStats(newCount = dTodos.items.size, unchangedSkippedCount = dTodos.intraFileDuplicatesSkipped),
                warehouseParts = CategoryDiffStats(newCount = dParts.items.size, unchangedSkippedCount = dParts.intraFileDuplicatesSkipped),
                engineers = CategoryDiffStats(newCount = dEngs.items.size, unchangedSkippedCount = dEngs.intraFileDuplicatesSkipped),
                missingMachineCodesForTasks = missingCodes
            )
        }

        val conflicts = mutableListOf<ImportConflictItem>()
        val existingSupplierByName = existingSuppliers.associateBy { it.companyName.trim().lowercase() }
        val existingSupplierByCode = existingSuppliers.filter { it.supplierCode.isNotBlank() }
            .associateBy { it.supplierCode.trim().uppercase() }
        val existingSupplierNameById = existingSuppliers.associate { it.id to it.companyName }

        // 1. Groups diff
        val existingGroupByLower = existingGroups.associateBy { it.name.trim().lowercase() }
        val existingGroupNameById = existingGroups.associate { it.id to it.name.trim().lowercase() }
        val dGroups = deduplicateByKey(preview.groups) { it.name.trim().lowercase() }
        var gNew = 0
        var gUpd = 0
        var gSkip = dGroups.intraFileDuplicatesSkipped
        for (g in dGroups.items) {
            val ex = existingGroupByLower[g.name.trim().lowercase()]
            if (ex == null) {
                gNew++
            } else {
                val diffs = mutableListOf<FieldDifference>()
                if (ex.scope != g.scope) diffs += FieldDifference("Scope", ex.scope.label, g.scope.label)
                if (!ex.colorKey.equals(g.colorKey, ignoreCase = true)) diffs += FieldDifference("Color", ex.colorKey, g.colorKey)
                if (diffs.isNotEmpty()) {
                    gUpd++
                    conflicts += ImportConflictItem(
                        conflictKey = "GROUP:${g.name.trim().lowercase()}",
                        category = "Custom Group",
                        recordLabel = g.name.trim(),
                        summaryTitle = "Custom Group · ${g.name.trim()}",
                        differences = diffs,
                        isMinorDiff = diffs.size in 1..2
                    )
                } else {
                    gSkip++
                }
            }
        }

        // 2. Machines diff
        val existingMachineByCode = existingMachines.associateBy { it.assetCode.trim().uppercase() }
        val existingMachineByName = existingMachines.associateBy { it.name.trim().lowercase() }
        val uniqueMachineByName = existingMachines.groupBy { it.name.trim().lowercase() }
            .filterValues { it.size == 1 }
            .mapValues { it.value.first() }
        val dMachines = deduplicateByKey(preview.machines) { it.assetCode.trim().uppercase() }
        val incomingMachineCodeSet = dMachines.items.map { it.assetCode.trim().uppercase() }.toSet()
        val incomingMachineNameToCode = dMachines.items.associate { it.name.trim().lowercase() to it.assetCode.trim().uppercase() }
        var mNew = 0
        var mUpd = 0
        var mSkip = dMachines.intraFileDuplicatesSkipped
        for (m in dMachines.items) {
            val code = m.assetCode.trim().uppercase()
            val ex = findMatchedMachine(m, existingMachineByCode, uniqueMachineByName)
            if (ex == null) {
                mNew++
            } else {
                val diffs = mutableListOf<FieldDifference>()
                if (code != ex.assetCode.trim().uppercase()) diffs += FieldDifference("Asset Code", ex.assetCode, code)
                if (m.name.trim() != ex.name.trim()) diffs += FieldDifference("Machine Name", ex.name, m.name.trim())
                if (m.locationZone.trim() != ex.locationZone.trim()) diffs += FieldDifference("Location", ex.locationZone, m.locationZone.trim())
                if (m.modelInfo.trim() != ex.modelInfo.trim()) diffs += FieldDifference("Model / SN", ex.modelInfo, m.modelInfo.trim())
                if (m.status != ex.status) diffs += FieldDifference("Status", ex.status.label, m.status.label)
                val targetGroupLower = m.groupName.trim().lowercase().takeIf { it.isNotEmpty() && it != "ungrouped" }
                val exGroupLower = ex.groupId?.let { existingGroupNameById[it] }
                if (targetGroupLower != null && targetGroupLower != exGroupLower) {
                    diffs += FieldDifference("Custom Group", exGroupLower ?: "Ungrouped", m.groupName.trim())
                }
                if (m.notes.trim() != ex.notes.trim()) diffs += FieldDifference("Notes", ex.notes.ifEmpty { "-" }, m.notes.trim().ifEmpty { "-" })

                if (diffs.isNotEmpty()) {
                    mUpd++
                    conflicts += ImportConflictItem(
                        conflictKey = "MACHINE:$code",
                        category = "Machine",
                        recordLabel = "${ex.assetCode} · ${ex.name}",
                        summaryTitle = "$code · ${m.name.trim()}",
                        differences = diffs,
                        isMinorDiff = diffs.size in 1..2
                    )
                } else {
                    mSkip++
                }
            }
        }

        // Helper to resolve Asset Code or Machine Name -> canonical Asset Code
        fun resolveTaskMachineCode(rawMachineRef: String): Pair<String?, MachineEntity?> {
            val upper = rawMachineRef.trim().uppercase()
            val lower = rawMachineRef.trim().lowercase()
            existingMachineByCode[upper]?.let { return upper to it }
            existingMachineByName[lower]?.let { return it.assetCode.trim().uppercase() to it }
            if (upper in incomingMachineCodeSet) return upper to null
            incomingMachineNameToCode[lower]?.let { return it to null }
            return null to null
        }

        // 3. Maintenance Tasks diff
        val existingTaskByKey = existingTasks.associateBy { t ->
            "${t.machineId}|${t.title.trim().lowercase()}|${t.cadence.name}"
        }
        val uniqueTaskByMachineTitle = existingTasks.groupBy { t ->
            "${t.machineId}|${t.title.trim().lowercase()}"
        }.filterValues { it.size == 1 }.mapValues { it.value.first() }

        val missingMachineCodes = mutableSetOf<String>()
        val resolvedTasks = preview.tasks.mapNotNull { t ->
            val (code, existingMachine) = resolveTaskMachineCode(t.assetCode)
            if (code == null) {
                if (t.assetCode.isNotBlank()) missingMachineCodes += t.assetCode.trim().uppercase()
                null
            } else {
                Triple(code, existingMachine, t)
            }
        }
        val dTasks = deduplicateByKey(resolvedTasks) { (code, _, t) ->
            "$code|${t.title.trim().lowercase()}|${t.cadence.name}"
        }
        var tNew = 0
        var tUpd = 0
        var tSkip = dTasks.intraFileDuplicatesSkipped
        for ((code, existingMachine, t) in dTasks.items) {
            if (existingMachine == null) {
                tNew++
            } else {
                val exactKey = "${existingMachine.id}|${t.title.trim().lowercase()}|${t.cadence.name}"
                val titleKey = "${existingMachine.id}|${t.title.trim().lowercase()}"
                val ex = existingTaskByKey[exactKey] ?: uniqueTaskByMachineTitle[titleKey]
                if (ex == null) {
                    tNew++
                } else {
                    val diffs = mutableListOf<FieldDifference>()
                    if (ex.cadence != t.cadence) diffs += FieldDifference("Cadence", ex.cadence.label, t.cadence.label)
                    val targetGroupLower = t.groupName.trim().lowercase().takeIf { it.isNotEmpty() && it != "ungrouped" }
                    val exGroupLower = ex.groupId?.let { existingGroupNameById[it] }
                    if (targetGroupLower != null && targetGroupLower != exGroupLower) {
                        diffs += FieldDifference("Custom Group", exGroupLower ?: "Ungrouped", t.groupName.trim())
                    }
                    if (t.hasExplicitDeadline && kotlin.math.abs(t.deadlineMillis - ex.deadlineMillis) > 60_000L) {
                        diffs += FieldDifference("Deadline", Formatters.formatDateTime(ex.deadlineMillis), Formatters.formatDateTime(t.deadlineMillis))
                    }
                    if (t.description.trim() != ex.description.trim()) {
                        diffs += FieldDifference("Description", ex.description.ifEmpty { "-" }, t.description.trim().ifEmpty { "-" })
                    }
                    if (t.estimatedMinutes.coerceAtLeast(1) != ex.estimatedMinutes) {
                        diffs += FieldDifference("Est. Minutes", "${ex.estimatedMinutes}m", "${t.estimatedMinutes.coerceAtLeast(1)}m")
                    }
                    if (t.personInCharge.trim() != ex.personInCharge.trim()) {
                        diffs += FieldDifference("Person In Charge", ex.personInCharge, t.personInCharge.trim())
                    }
                    if (t.assistantEngineers.trim() != ex.assistantEngineers.trim()) {
                        diffs += FieldDifference("Assistants", ex.assistantEngineers.ifEmpty { "-" }, t.assistantEngineers.trim().ifEmpty { "-" })
                    }
                    if (t.priority != ex.priority) {
                        diffs += FieldDifference("Priority", ex.priority.label, t.priority.label)
                    }
                    if (t.reminderEnabled != ex.reminderEnabled) {
                        diffs += FieldDifference("Reminder", if (ex.reminderEnabled) "On" else "Off", if (t.reminderEnabled) "On" else "Off")
                    }
                    if (t.reminderLeadHours != ex.reminderLeadHours) {
                        diffs += FieldDifference("Reminder Lead", "${ex.reminderLeadHours}h", "${t.reminderLeadHours}h")
                    }

                    if (diffs.isNotEmpty()) {
                        tUpd++
                        conflicts += ImportConflictItem(
                            conflictKey = "TASK:$code|${t.title.trim().lowercase()}|${t.cadence.name}",
                            category = "Maintenance Task",
                            recordLabel = "$code · ${t.title.trim()}",
                            summaryTitle = "$code · ${t.title.trim()}",
                            differences = diffs,
                            isMinorDiff = diffs.size in 1..2
                        )
                    } else {
                        tSkip++
                    }
                }
            }
        }

        // 4. To-Do Reminders diff
        val existingMachineCodeById = existingMachines.associate { it.id to it.assetCode.trim().uppercase() }
        val existingTodoByKey = existingTodos.associateBy { td ->
            val mCode = td.machineId?.let { existingMachineCodeById[it] }.orEmpty()
            "$mCode|${td.title.trim().lowercase()}|${td.repeatRule.name}"
        }
        val uniqueTodoByMachineTitle = existingTodos.groupBy { td ->
            val mCode = td.machineId?.let { existingMachineCodeById[it] }.orEmpty()
            "$mCode|${td.title.trim().lowercase()}"
        }.filterValues { it.size == 1 }.mapValues { it.value.first() }

        val dTodos = deduplicateByKey(preview.todos) { td ->
            val (code, _) = if (td.assetCode.isBlank()) ("" to null) else resolveTaskMachineCode(td.assetCode)
            "${code.orEmpty()}|${td.title.trim().lowercase()}|${td.repeatRule.name}"
        }
        var tdNew = 0
        var tdUpd = 0
        var tdSkip = dTodos.intraFileDuplicatesSkipped
        for (td in dTodos.items) {
            val (code, _) = if (td.assetCode.isBlank()) ("" to null) else resolveTaskMachineCode(td.assetCode)
            val mCode = code.orEmpty()
            val key = "$mCode|${td.title.trim().lowercase()}|${td.repeatRule.name}"
            val ex = existingTodoByKey[key] ?: uniqueTodoByMachineTitle["$mCode|${td.title.trim().lowercase()}"]
            if (ex == null) {
                tdNew++
            } else {
                val diffs = mutableListOf<FieldDifference>()
                if (ex.repeatRule != td.repeatRule) diffs += FieldDifference("Repeat Rule", ex.repeatRule.label, td.repeatRule.label)
                if (td.hasExplicitDue && kotlin.math.abs(td.dueAtMillis - ex.dueAtMillis) > 60_000L) {
                    diffs += FieldDifference("Due Date", Formatters.formatDateTime(ex.dueAtMillis), Formatters.formatDateTime(td.dueAtMillis))
                }
                if (td.notes.trim() != ex.notes.trim()) diffs += FieldDifference("Notes", ex.notes.ifEmpty { "-" }, td.notes.trim().ifEmpty { "-" })
                if (td.priority != ex.priority) diffs += FieldDifference("Priority", ex.priority.label, td.priority.label)
                if (td.personInCharge.trim() != ex.personInCharge.trim()) diffs += FieldDifference("Person In Charge", ex.personInCharge, td.personInCharge.trim())

                if (diffs.isNotEmpty()) {
                    tdUpd++
                    conflicts += ImportConflictItem(
                        conflictKey = "TODO:$key",
                        category = "To-Do Reminder",
                        recordLabel = td.title.trim(),
                        summaryTitle = td.title.trim(),
                        differences = diffs,
                        isMinorDiff = diffs.size in 1..2
                    )
                } else {
                    tdSkip++
                }
            }
        }

        // 5. Warehouse Spare Parts diff
        val existingPartByCode = existingWarehouseParts.associateBy { it.partCode.trim().uppercase() }
        val uniquePartByName = existingWarehouseParts.filter { it.partName.isNotBlank() }
            .groupBy { it.partName.trim().lowercase() }
            .filterValues { it.size == 1 }
            .mapValues { it.value.first() }
        val dParts = deduplicateByKey(preview.warehouseParts) { it.partCode.trim().uppercase() }
        var wpNew = 0
        var wpUpd = 0
        var wpSkip = dParts.intraFileDuplicatesSkipped
        for (wp in dParts.items) {
            val code = wp.partCode.trim().uppercase()
            val ex = findMatchedPart(wp, existingPartByCode, uniquePartByName)
            if (ex == null) {
                wpNew++
            } else {
                val diffs = mutableListOf<FieldDifference>()
                if (code != ex.partCode.trim().uppercase()) diffs += FieldDifference("Part Code", ex.partCode, code)
                val targetName = wp.partName.trim().ifEmpty { ex.partName.trim() }
                val targetDesc = wp.partDescription.trim().ifEmpty { ex.partDescription.trim() }
                val targetUnit = wp.defaultUnit.trim().ifEmpty { ex.defaultUnit.trim() }
                if (targetName != ex.partName.trim()) diffs += FieldDifference("Part Name", ex.partName, targetName)
                if (targetDesc != ex.partDescription.trim()) diffs += FieldDifference("Description", ex.partDescription, targetDesc)
                if (targetUnit != ex.defaultUnit.trim()) diffs += FieldDifference("Default Unit", ex.defaultUnit, targetUnit)

                if (wp.supplierRef.isNotBlank()) {
                    val refLower = wp.supplierRef.trim().lowercase()
                    val refUpper = wp.supplierRef.trim().uppercase()
                    val resolvedSup = existingSupplierByCode[refUpper] ?: existingSupplierByName[refLower]
                    val exSupName = ex.supplierId?.let { existingSupplierNameById[it] }.orEmpty()
                    if (resolvedSup == null || resolvedSup.id != ex.supplierId) {
                        if (!exSupName.equals(wp.supplierRef.trim(), ignoreCase = true)) {
                            diffs += FieldDifference("Supplier", exSupName.ifEmpty { "-" }, wp.supplierRef.trim())
                        }
                    }
                }
                if (wp.unitPrice != null && wp.unitPrice != ex.unitPrice) {
                    diffs += FieldDifference("Unit Price", ex.unitPrice?.toString() ?: "-", wp.unitPrice.toString())
                }
                if (wp.supplierPartSku.isNotBlank() && wp.supplierPartSku.trim() != ex.supplierPartSku.trim()) {
                    diffs += FieldDifference("Supplier SKU", ex.supplierPartSku.ifEmpty { "-" }, wp.supplierPartSku.trim())
                }
                if (wp.leadTimeDays != null && wp.leadTimeDays != ex.leadTimeDays) {
                    diffs += FieldDifference("Lead Days", ex.leadTimeDays?.toString() ?: "-", wp.leadTimeDays.toString())
                }

                if (diffs.isNotEmpty()) {
                    wpUpd++
                    conflicts += ImportConflictItem(
                        conflictKey = "PART:$code",
                        category = "Warehouse Part",
                        recordLabel = "$code · ${targetName.ifEmpty { ex.partName }}",
                        summaryTitle = "$code · $targetName",
                        differences = diffs,
                        isMinorDiff = diffs.size in 1..2
                    )
                } else {
                    wpSkip++
                }
            }
        }

        // 6. Engineers diff
        val existingEngByCode = existingEngineers.filter { it.employeeCode.isNotBlank() }
            .associateBy { it.employeeCode.trim().uppercase() }
        val existingEngByName = existingEngineers.associateBy { it.name.trim().lowercase() }
        val dEngs = deduplicateByKey(preview.engineers) {
            it.employeeCode.trim().uppercase().ifEmpty { it.name.trim().lowercase() }
        }
        var engNew = 0
        var engUpd = 0
        var engSkip = dEngs.intraFileDuplicatesSkipped
        for (eng in dEngs.items) {
            val ex = findMatchedEngineer(eng, existingEngByCode, existingEngByName)
            if (ex == null) {
                engNew++
            } else {
                val diffs = mutableListOf<FieldDifference>()
                if (eng.name.trim() != ex.name.trim()) diffs += FieldDifference("Name", ex.name, eng.name.trim())
                if (eng.employeeCode.isNotBlank() && eng.employeeCode.trim().uppercase() != ex.employeeCode.trim().uppercase()) {
                    diffs += FieldDifference("Employee ID", ex.employeeCode.ifEmpty { "-" }, eng.employeeCode.trim().uppercase())
                }
                if (eng.role.isNotBlank() && eng.role.trim() != ex.role.trim()) {
                    diffs += FieldDifference("Role", ex.role, eng.role.trim())
                }
                if (eng.shift.isNotBlank() && eng.shift.trim() != ex.shift.trim()) {
                    diffs += FieldDifference("Shift", ex.shift, eng.shift.trim())
                }
                if (diffs.isNotEmpty()) {
                    engUpd++
                    val cKey = "ENGINEER:${eng.employeeCode.trim().uppercase().ifEmpty { eng.name.trim().lowercase() }}"
                    conflicts += ImportConflictItem(
                        conflictKey = cKey,
                        category = "Engineer",
                        recordLabel = eng.name.trim(),
                        summaryTitle = "${eng.name.trim()} (${eng.employeeCode.trim().ifEmpty { "No ID" }})",
                        differences = diffs,
                        isMinorDiff = diffs.size in 1..2
                    )
                } else {
                    engSkip++
                }
            }
        }

        return ExcelDiffSummary(
            groups = CategoryDiffStats(gNew, gUpd, gSkip),
            machines = CategoryDiffStats(mNew, mUpd, mSkip),
            tasks = CategoryDiffStats(tNew, tUpd, tSkip),
            todos = CategoryDiffStats(tdNew, tdUpd, tdSkip),
            warehouseParts = CategoryDiffStats(wpNew, wpUpd, wpSkip),
            engineers = CategoryDiffStats(engNew, engUpd, engSkip),
            missingMachineCodesForTasks = missingMachineCodes.sorted(),
            conflicts = conflicts
        )
    }

    suspend fun commitImport(
        dao: MachinaDao,
        prefs: AppPreferences,
        preview: ExcelImportPreview,
        replaceExisting: Boolean,
        conflictResolutions: Map<String, ConflictResolution> = emptyMap()
    ): ExcelCommitResult {
        if (replaceExisting) {
            dao.clearAllData()
        }

        fun shouldApplyConflict(key: String): Boolean {
            if (replaceExisting) return true
            val decision = conflictResolutions[key] ?: return true
            return decision == ConflictResolution.APPLY_INCOMING
        }

        var skippedConflicts = 0
        val now = System.currentTimeMillis()
        val existingGroupsList = dao.getAllGroupsSync()
        val existingGroups = existingGroupsList.associateBy { it.name.trim().lowercase() }.toMutableMap()
        val groupIdByLowerName = existingGroups.mapValues { it.value.id }.toMutableMap()
        val groupNameById = existingGroupsList.associate { it.id to it.name.trim().lowercase() }.toMutableMap()

        suspend fun ensureGroupId(name: String): Long? {
            val clean = name.trim()
            if (clean.isEmpty() || clean.equals("Ungrouped", ignoreCase = true)) return null
            val key = clean.lowercase()
            groupIdByLowerName[key]?.let { return it }
            val newGroup = CustomGroupEntity(
                name = clean,
                scope = GroupScope.ALL,
                colorKey = "COBALT",
                updatedAtMillis = now
            )
            val id = dao.insertGroup(newGroup)
            existingGroups[key] = newGroup.copy(id = id)
            groupIdByLowerName[key] = id
            groupNameById[id] = key
            return id
        }

        // 1. Custom Groups
        val dGroups = deduplicateByKey(preview.groups) { it.name.trim().lowercase() }
        var gNew = 0
        var gUpd = 0
        var gSkip = dGroups.intraFileDuplicatesSkipped
        for (g in dGroups.items) {
            val key = g.name.trim().lowercase()
            val existing = existingGroups[key]
            if (existing == null) {
                val entity = CustomGroupEntity(
                    name = g.name.trim(),
                    scope = g.scope,
                    colorKey = g.colorKey,
                    updatedAtMillis = now
                )
                val id = dao.insertGroup(entity)
                existingGroups[key] = entity.copy(id = id)
                groupIdByLowerName[key] = id
                groupNameById[id] = key
                gNew++
            } else if (existing.scope != g.scope || !existing.colorKey.equals(g.colorKey, ignoreCase = true)) {
                if (shouldApplyConflict("GROUP:$key")) {
                    val updated = existing.copy(scope = g.scope, colorKey = g.colorKey, updatedAtMillis = now)
                    dao.updateGroup(updated)
                    existingGroups[key] = updated
                    gUpd++
                } else {
                    gSkip++
                    skippedConflicts++
                }
            } else {
                gSkip++
            }
        }

        // 2. Machines
        val existingMachinesList = dao.getAllMachinesSync()
        val existingMachines = existingMachinesList.associateBy { it.assetCode.trim().uppercase() }.toMutableMap()
        val uniqueMachineByName = existingMachinesList.groupBy { it.name.trim().lowercase() }
            .filterValues { it.size == 1 }
            .mapValues { it.value.first() }
        val machineIdByCode = existingMachines.mapValues { it.value.id }.toMutableMap()
        val machineIdByName = existingMachinesList.associate { it.name.trim().lowercase() to it.id }.toMutableMap()
        val machineCodeById = existingMachinesList.associate { it.id to it.assetCode.trim().uppercase() }.toMutableMap()

        val dMachines = deduplicateByKey(preview.machines) { it.assetCode.trim().uppercase() }
        var mNew = 0
        var mUpd = 0
        var mSkip = dMachines.intraFileDuplicatesSkipped
        for (m in dMachines.items) {
            val code = m.assetCode.trim().uppercase()
            val existing = findMatchedMachine(m, existingMachines, uniqueMachineByName)
            if (existing == null) {
                val gid = ensureGroupId(m.groupName)
                val entity = MachineEntity(
                    groupId = gid,
                    assetCode = code,
                    name = m.name.trim(),
                    locationZone = m.locationZone.trim(),
                    modelInfo = m.modelInfo.trim(),
                    status = m.status,
                    notes = m.notes.trim(),
                    updatedAtMillis = now
                )
                val id = dao.insertMachine(entity)
                val saved = entity.copy(id = id)
                existingMachines[code] = saved
                machineIdByCode[code] = id
                machineIdByName[saved.name.trim().lowercase()] = id
                machineCodeById[id] = code
                mNew++
            } else {
                val targetGroupLower = m.groupName.trim().lowercase().takeIf { it.isNotEmpty() && it != "ungrouped" }
                val exGroupLower = existing.groupId?.let { groupNameById[it] }
                val groupChanged = targetGroupLower != null && targetGroupLower != exGroupLower
                val changed = groupChanged ||
                    code != existing.assetCode.trim().uppercase() ||
                    m.name.trim() != existing.name.trim() ||
                    m.locationZone.trim() != existing.locationZone.trim() ||
                    m.modelInfo.trim() != existing.modelInfo.trim() ||
                    m.status != existing.status ||
                    m.notes.trim() != existing.notes.trim()

                if (changed) {
                    if (shouldApplyConflict("MACHINE:$code")) {
                        val gid = if (m.groupName.isNotBlank()) ensureGroupId(m.groupName) else existing.groupId
                        val updated = existing.copy(
                            groupId = gid ?: existing.groupId,
                            assetCode = code,
                            name = m.name.trim(),
                            locationZone = m.locationZone.trim(),
                            modelInfo = m.modelInfo.trim(),
                            status = m.status,
                            notes = m.notes.trim(),
                            updatedAtMillis = now
                        )
                        dao.updateMachine(updated)
                        existingMachines[code] = updated
                        machineIdByCode[code] = updated.id
                        machineIdByName[updated.name.trim().lowercase()] = updated.id
                        machineCodeById[updated.id] = code
                        mUpd++
                    } else {
                        mSkip++
                        skippedConflicts++
                    }
                } else {
                    mSkip++
                }
            }
        }

        // 3. Maintenance Tasks
        val allExistingTasks = dao.getAllTasksSync()
        val existingTasksByKey = allExistingTasks.associateBy { t ->
            "${t.machineId}|${t.title.trim().lowercase()}|${t.cadence.name}"
        }.toMutableMap()
        val uniqueTaskByMachineTitle = allExistingTasks.groupBy { t ->
            "${t.machineId}|${t.title.trim().lowercase()}"
        }.filterValues { it.size == 1 }.mapValues { it.value.first() }

        val missingMachineCodes = mutableSetOf<String>()
        val validTasks = preview.tasks.mapNotNull { t ->
            val code = t.assetCode.trim().uppercase()
            val mid = machineIdByCode[code] ?: machineIdByName[t.assetCode.trim().lowercase()]
            if (mid == null) {
                if (code.isNotEmpty()) missingMachineCodes += code
                null
            } else {
                val canonicalCode = machineCodeById[mid] ?: code
                Triple(canonicalCode, mid, t)
            }
        }
        val dTasks = deduplicateByKey(validTasks) { (code, _, t) ->
            "$code|${t.title.trim().lowercase()}|${t.cadence.name}"
        }
        var tNew = 0
        var tUpd = 0
        var tSkip = dTasks.intraFileDuplicatesSkipped
        for ((canonicalCode, machineId, t) in dTasks.items) {
            val taskKey = "$machineId|${t.title.trim().lowercase()}|${t.cadence.name}"
            val titleKey = "$machineId|${t.title.trim().lowercase()}"
            val existing = existingTasksByKey[taskKey] ?: uniqueTaskByMachineTitle[titleKey]
            if (existing == null) {
                val gid = ensureGroupId(t.groupName)
                val entity = MaintenanceTaskEntity(
                    machineId = machineId,
                    groupId = gid,
                    title = t.title.trim(),
                    description = t.description.trim(),
                    cadence = t.cadence,
                    deadlineMillis = t.deadlineMillis,
                    estimatedMinutes = t.estimatedMinutes.coerceAtLeast(1),
                    personInCharge = t.personInCharge.trim(),
                    assistantEngineers = t.assistantEngineers.trim(),
                    priority = t.priority,
                    reminderEnabled = t.reminderEnabled,
                    reminderLeadHours = t.reminderLeadHours.coerceAtLeast(1),
                    createdAtMillis = now,
                    updatedAtMillis = now
                )
                val id = dao.insertTask(entity)
                existingTasksByKey[taskKey] = entity.copy(id = id)
                tNew++
            } else {
                val targetGroupLower = t.groupName.trim().lowercase().takeIf { it.isNotEmpty() && it != "ungrouped" }
                val exGroupLower = existing.groupId?.let { groupNameById[it] }
                val groupChanged = targetGroupLower != null && targetGroupLower != exGroupLower
                val deadlineChanged = t.hasExplicitDeadline &&
                    kotlin.math.abs(t.deadlineMillis - existing.deadlineMillis) > 60_000L
                val changed = groupChanged ||
                    deadlineChanged ||
                    t.cadence != existing.cadence ||
                    t.description.trim() != existing.description.trim() ||
                    t.estimatedMinutes.coerceAtLeast(1) != existing.estimatedMinutes ||
                    t.personInCharge.trim() != existing.personInCharge.trim() ||
                    t.assistantEngineers.trim() != existing.assistantEngineers.trim() ||
                    t.priority != existing.priority ||
                    t.reminderEnabled != existing.reminderEnabled ||
                    t.reminderLeadHours != existing.reminderLeadHours

                if (changed) {
                    val conflictKey = "TASK:$canonicalCode|${t.title.trim().lowercase()}|${t.cadence.name}"
                    if (shouldApplyConflict(conflictKey)) {
                        val gid = if (t.groupName.isNotBlank()) ensureGroupId(t.groupName) else existing.groupId
                        val updated = existing.copy(
                            groupId = gid ?: existing.groupId,
                            cadence = t.cadence,
                            description = t.description.trim(),
                            deadlineMillis = if (t.hasExplicitDeadline) t.deadlineMillis else existing.deadlineMillis,
                            estimatedMinutes = t.estimatedMinutes.coerceAtLeast(1),
                            personInCharge = t.personInCharge.trim(),
                            assistantEngineers = t.assistantEngineers.trim(),
                            priority = t.priority,
                            reminderEnabled = t.reminderEnabled,
                            reminderLeadHours = t.reminderLeadHours.coerceAtLeast(1),
                            updatedAtMillis = now
                        )
                        dao.updateTask(updated)
                        existingTasksByKey[taskKey] = updated
                        tUpd++
                    } else {
                        tSkip++
                        skippedConflicts++
                    }
                } else {
                    tSkip++
                }
            }
        }

        // 4. To-Do Reminders
        val allExistingTodos = dao.getAllTodosSync()
        val existingTodoByKey = allExistingTodos.associateBy { td ->
            val mCode = td.machineId?.let { machineCodeById[it] }.orEmpty()
            "$mCode|${td.title.trim().lowercase()}|${td.repeatRule.name}"
        }.toMutableMap()
        val uniqueTodoByMachineTitle = allExistingTodos.groupBy { td ->
            val mCode = td.machineId?.let { machineCodeById[it] }.orEmpty()
            "$mCode|${td.title.trim().lowercase()}"
        }.filterValues { it.size == 1 }.mapValues { it.value.first() }

        val dTodos = deduplicateByKey(preview.todos) { td ->
            val mid = td.assetCode.trim().takeIf { it.isNotEmpty() }?.let {
                machineIdByCode[it.uppercase()] ?: machineIdByName[it.lowercase()]
            }
            val canonicalCode = mid?.let { machineCodeById[it] } ?: td.assetCode.trim().uppercase()
            "$canonicalCode|${td.title.trim().lowercase()}|${td.repeatRule.name}"
        }
        var tdNew = 0
        var tdUpd = 0
        var tdSkip = dTodos.intraFileDuplicatesSkipped
        for (td in dTodos.items) {
            val mid = td.assetCode.trim().takeIf { it.isNotEmpty() }?.let {
                machineIdByCode[it.uppercase()] ?: machineIdByName[it.lowercase()]
            }
            val canonicalCode = mid?.let { machineCodeById[it] } ?: td.assetCode.trim().uppercase()
            val todoKey = "$canonicalCode|${td.title.trim().lowercase()}|${td.repeatRule.name}"
            val existing = existingTodoByKey[todoKey] ?: uniqueTodoByMachineTitle["$canonicalCode|${td.title.trim().lowercase()}"]
            if (existing == null) {
                val entity = TodoReminderEntity(
                    title = td.title.trim(),
                    notes = td.notes.trim(),
                    machineId = mid,
                    personInCharge = td.personInCharge.trim(),
                    repeatRule = td.repeatRule,
                    dueAtMillis = td.dueAtMillis,
                    priority = td.priority,
                    reminderEnabled = true,
                    createdAtMillis = now,
                    updatedAtMillis = now
                )
                val id = dao.insertTodo(entity)
                existingTodoByKey[todoKey] = entity.copy(id = id)
                tdNew++
            } else {
                val dueChanged = td.hasExplicitDue &&
                    kotlin.math.abs(td.dueAtMillis - existing.dueAtMillis) > 60_000L
                val changed = dueChanged ||
                    td.repeatRule != existing.repeatRule ||
                    td.notes.trim() != existing.notes.trim() ||
                    td.priority != existing.priority ||
                    td.personInCharge.trim() != existing.personInCharge.trim()
                if (changed) {
                    if (shouldApplyConflict("TODO:$todoKey")) {
                        val updated = existing.copy(
                            notes = td.notes.trim(),
                            repeatRule = td.repeatRule,
                            dueAtMillis = if (td.hasExplicitDue) td.dueAtMillis else existing.dueAtMillis,
                            priority = td.priority,
                            personInCharge = td.personInCharge.trim(),
                            updatedAtMillis = now
                        )
                        dao.updateTodo(updated)
                        existingTodoByKey[todoKey] = updated
                        tdUpd++
                    } else {
                        tdSkip++
                        skippedConflicts++
                    }
                } else {
                    tdSkip++
                }
            }
        }

        // 5. Warehouse Spare Parts (with optional Supplier & Price linking)
        val existingSuppliersList = dao.getAllSuppliersSync()
        val supplierByName = existingSuppliersList.associateBy { it.companyName.trim().lowercase() }.toMutableMap()
        val supplierByCode = existingSuppliersList.filter { it.supplierCode.isNotBlank() }
            .associateBy { it.supplierCode.trim().uppercase() }.toMutableMap()

        suspend fun resolveOrCreateSupplierId(ref: String): Long? {
            val clean = ref.trim()
            if (clean.isEmpty() || clean == "-") return null
            supplierByCode[clean.uppercase()]?.let { return it.id }
            supplierByName[clean.lowercase()]?.let { return it.id }
            val created = SupplierEntity(companyName = clean, updatedAtMillis = now)
            val id = dao.insertSupplier(created)
            val saved = created.copy(id = id)
            supplierByName[clean.lowercase()] = saved
            return id
        }

        val existingWarehouseList = dao.getAllWarehousePartsSync()
        val existingWarehouse = existingWarehouseList.associateBy { it.partCode.trim().uppercase() }.toMutableMap()
        val uniquePartByName = existingWarehouseList.filter { it.partName.isNotBlank() }
            .groupBy { it.partName.trim().lowercase() }
            .filterValues { it.size == 1 }
            .mapValues { it.value.first() }
        val dParts = deduplicateByKey(preview.warehouseParts) { it.partCode.trim().uppercase() }
        var wpNew = 0
        var wpUpd = 0
        var wpSkip = dParts.intraFileDuplicatesSkipped
        for (wp in dParts.items) {
            val code = wp.partCode.trim().uppercase()
            val existing = findMatchedPart(wp, existingWarehouse, uniquePartByName)
            if (existing == null) {
                val supId = resolveOrCreateSupplierId(wp.supplierRef)
                val inserted = WarehousePartEntity(
                    partCode = code,
                    partName = wp.partName.trim(),
                    partDescription = wp.partDescription.trim(),
                    defaultUnit = wp.defaultUnit.trim().ifEmpty { "pcs" },
                    supplierId = supId,
                    supplierPartSku = wp.supplierPartSku.trim(),
                    unitPrice = wp.unitPrice,
                    currency = wp.currency.trim().uppercase().ifEmpty { "USD" },
                    leadTimeDays = wp.leadTimeDays,
                    updatedAtMillis = now
                )
                val id = dao.insertWarehousePart(inserted)
                existingWarehouse[code] = inserted.copy(id = id)
                wpNew++
            } else {
                val targetName = wp.partName.trim().ifEmpty { existing.partName.trim() }
                val targetDesc = wp.partDescription.trim().ifEmpty { existing.partDescription.trim() }
                val targetUnit = wp.defaultUnit.trim().ifEmpty { existing.defaultUnit.trim() }
                val targetSupId = if (wp.supplierRef.isNotBlank() && wp.supplierRef != "-") {
                    resolveOrCreateSupplierId(wp.supplierRef) ?: existing.supplierId
                } else existing.supplierId
                val targetSku = wp.supplierPartSku.trim().ifEmpty { existing.supplierPartSku }
                val targetPrice = wp.unitPrice ?: existing.unitPrice
                val targetCurr = wp.currency.trim().uppercase().ifEmpty { existing.currency }
                val targetLead = wp.leadTimeDays ?: existing.leadTimeDays

                val changed = code != existing.partCode.trim().uppercase() ||
                    targetName != existing.partName.trim() ||
                    targetDesc != existing.partDescription.trim() ||
                    targetUnit != existing.defaultUnit.trim() ||
                    targetSupId != existing.supplierId ||
                    targetSku != existing.supplierPartSku.trim() ||
                    targetPrice != existing.unitPrice ||
                    targetLead != existing.leadTimeDays

                if (changed) {
                    if (shouldApplyConflict("PART:$code")) {
                        val updated = existing.copy(
                            partCode = code,
                            partName = targetName,
                            partDescription = targetDesc,
                            defaultUnit = targetUnit,
                            supplierId = targetSupId,
                            supplierPartSku = targetSku,
                            unitPrice = targetPrice,
                            currency = targetCurr,
                            leadTimeDays = targetLead,
                            updatedAtMillis = now
                        )
                        dao.updateWarehousePart(updated)
                        existingWarehouse[code] = updated
                        wpUpd++
                    } else {
                        wpSkip++
                        skippedConflicts++
                    }
                } else {
                    wpSkip++
                }
            }
        }

        // 6. Engineers Roster
        val existingEngList = dao.getAllEngineersSync()
        val engByCode = existingEngList.filter { it.employeeCode.isNotBlank() }
            .associateBy { it.employeeCode.trim().uppercase() }.toMutableMap()
        val engByName = existingEngList.associateBy { it.name.trim().lowercase() }.toMutableMap()
        val dEngs = deduplicateByKey(preview.engineers) {
            it.employeeCode.trim().uppercase().ifEmpty { it.name.trim().lowercase() }
        }
        var engNew = 0
        var engUpd = 0
        var engSkip = dEngs.intraFileDuplicatesSkipped
        for (eng in dEngs.items) {
            val cleanName = eng.name.trim()
            if (cleanName.isEmpty()) continue
            val cleanCode = eng.employeeCode.trim().uppercase()
            val cleanRole = eng.role.trim().ifEmpty { "Maintenance Engineer" }
            val cleanShift = eng.shift.trim().ifEmpty { "Day Shift" }
            val existing = findMatchedEngineer(eng, engByCode, engByName)
            if (existing == null) {
                val entity = EngineerEntity(
                    name = cleanName,
                    employeeCode = cleanCode,
                    role = cleanRole,
                    shift = cleanShift,
                    updatedAtMillis = now
                )
                val id = dao.insertEngineer(entity)
                val saved = entity.copy(id = id)
                if (cleanCode.isNotEmpty()) engByCode[cleanCode] = saved
                engByName[cleanName.lowercase()] = saved
                engNew++
            } else {
                val changed = cleanName != existing.name.trim() ||
                    (cleanCode.isNotEmpty() && cleanCode != existing.employeeCode.trim().uppercase()) ||
                    (eng.role.isNotBlank() && cleanRole != existing.role.trim()) ||
                    (eng.shift.isNotBlank() && cleanShift != existing.shift.trim())
                if (changed) {
                    val cKey = "ENGINEER:${cleanCode.ifEmpty { cleanName.lowercase() }}"
                    if (shouldApplyConflict(cKey)) {
                        val updated = existing.copy(
                            name = cleanName,
                            employeeCode = cleanCode.ifEmpty { existing.employeeCode },
                            role = if (eng.role.isNotBlank()) cleanRole else existing.role,
                            shift = if (eng.shift.isNotBlank()) cleanShift else existing.shift,
                            updatedAtMillis = now
                        )
                        dao.updateEngineer(updated)
                        if (updated.employeeCode.isNotBlank()) engByCode[updated.employeeCode.uppercase()] = updated
                        engByName[updated.name.lowercase()] = updated
                        engUpd++
                    } else {
                        engSkip++
                        skippedConflicts++
                    }
                } else {
                    engSkip++
                }
            }
        }

        // Auto-register any newly seen engineers from imported tasks/todos so strict PIC selection works seamlessly
        val existingEngineerNames = engByName.keys.toMutableSet()
        val importedNames = buildSet {
            dTasks.items.forEach { (_, _, t) ->
                if (t.personInCharge.isNotBlank()) add(t.personInCharge.trim())
                parseEngineerList(t.assistantEngineers).forEach { add(it) }
            }
            dTodos.items.forEach { td -> if (td.personInCharge.isNotBlank()) add(td.personInCharge.trim()) }
        }
        for (name in importedNames) {
            if (name.lowercase() !in existingEngineerNames) {
                dao.insertEngineer(EngineerEntity(name = name, updatedAtMillis = now))
                existingEngineerNames += name.lowercase()
                engNew++
            }
        }

        prefs.setSampleDataSeeded(true)

        return ExcelCommitResult(
            summary = ExcelDiffSummary(
                groups = CategoryDiffStats(gNew, gUpd, gSkip),
                machines = CategoryDiffStats(mNew, mUpd, mSkip),
                tasks = CategoryDiffStats(tNew, tUpd, tSkip),
                todos = CategoryDiffStats(tdNew, tdUpd, tdSkip),
                warehouseParts = CategoryDiffStats(wpNew, wpUpd, wpSkip),
                engineers = CategoryDiffStats(engNew, engUpd, engSkip),
                missingMachineCodesForTasks = missingMachineCodes.sorted(),
                skippedConflictsCount = skippedConflicts
            )
        )
    }

    fun writeImportTemplateXlsx(out: OutputStream) {
        val groupRows = listOf(
            listOf("Group Name", "Scope (ALL / MACHINE / TASK)", "Color (COBALT / TEAL / AMBER / EMERALD / CRIMSON / VIOLET)"),
            listOf("Assembly Line B", "ALL", "COBALT"),
            listOf("Boiler & Cooling", "ALL", "AMBER")
        )
        val machineRows = listOf(
            listOf("Asset Code", "Machine Name", "Location Zone", "Model & SN", "Status (OPERATIONAL / MAINTENANCE_DUE / MALFUNCTION)", "Custom Group", "Notes"),
            listOf("MCH-601", "Laser Cutter Trumpf 3030", "Bay 3", "TruLaser 3030 SN-4412", "OPERATIONAL", "Assembly Line B", "Check assist gas pressure daily"),
            listOf("MCH-602", "Chiller Unit Carrier 30XA", "Utility Roof", "Carrier 30XA SN-8810", "OPERATIONAL", "Boiler & Cooling", "Glycol 30% mix")
        )
        val taskRows = listOf(
            listOf("Asset Code", "Task Title", "Description", "Cadence (ONCE / DAILY / WEEKLY / MONTHLY / YEARLY)", "Deadline (yyyy-MM-dd HH:mm)", "Est. Minutes", "Person In Charge", "Assistant Engineers", "Priority (NORMAL / HIGH / URGENT)", "Custom Group", "Reminder (YES/NO)", "Reminder Lead Hours"),
            listOf("MCH-601", "Optics Lens & Nozzle Inspection", "Clean protective glass and inspect copper nozzle tip", "DAILY", "2026-12-01 08:00", "20", "Elena Vance", "Marcus Chen", "HIGH", "Assembly Line B", "YES", "2"),
            listOf("MCH-602", "Condenser Coil Wash", "Wash fin coils and verify approach temperature", "MONTHLY", "2026-12-15 10:00", "60", "Marcus Chen", "", "NORMAL", "Boiler & Cooling", "YES", "48")
        )
        val todoRows = listOf(
            listOf("Title", "Notes", "Repeat Rule (ONCE / DAILY / WEEKLY / MONTHLY / YEARLY)", "Trigger Date (yyyy-MM-dd HH:mm)", "Priority (NORMAL / HIGH / URGENT)", "Person In Charge", "Asset Code (Optional)"),
            listOf("Restock Laser Nozzle Tips 1.5mm", "Check min bin count in warehouse", "ONCE", "2026-12-02 09:00", "HIGH", "Elena Vance", "MCH-601"),
            listOf("Weekly Chiller Log Audit", "Review glycol pressure trends", "WEEKLY", "2026-12-05 08:30", "NORMAL", "Marcus Chen", "MCH-602")
        )
        val warehousePartRows = listOf(
            listOf("Part Code / ID", "Part Name", "Description", "Default Unit", "Supplier", "Unit Price", "Currency", "Supplier SKU", "Lead Time Days"),
            listOf("TR-NZL-15", "Copper Laser Nozzle 1.5mm", "Single-layer chrome plated cutting nozzle Dia 1.5mm", "pcs", "Trumpf Genuine Parts", "18.50", "USD", "TRP-150-CH", "7"),
            listOf("CAR-FLT-30XA", "Chiller Oil Filter Element", "Screw compressor internal oil filter cartridge", "pcs", "Carrier Industrial Supply", "64.00", "USD", "CAR-30XA-OF", "10")
        )
        val engineerRows = listOf(
            listOf("Engineer Name", "Employee ID", "Role", "Shift"),
            listOf("Elena Vance", "ENG-101", "Lead Mechanical Engineer", "Day Shift"),
            listOf("Marcus Chen", "ENG-102", "Electrical & PLC Technician", "Afternoon Shift")
        )

        ZipOutputStream(out).use { zip ->
            writeZip(zip, "[Content_Types].xml", templateContentTypesXml())
            writeZip(zip, "_rels/.rels", templateRootRelsXml())
            writeZip(zip, "xl/workbook.xml", templateWorkbookXml())
            writeZip(zip, "xl/_rels/workbook.xml.rels", templateWorkbookRelsXml())
            writeZip(zip, "xl/styles.xml", templateStylesXml())
            writeZip(zip, "xl/worksheets/sheet1.xml", buildStyledTemplateSheetXml("Custom Groups Master List", groupRows))
            writeZip(zip, "xl/worksheets/sheet2.xml", buildStyledTemplateSheetXml("Machines Asset List", machineRows))
            writeZip(zip, "xl/worksheets/sheet3.xml", buildStyledTemplateSheetXml("Maintenance Tasks Schedule", taskRows))
            writeZip(zip, "xl/worksheets/sheet4.xml", buildStyledTemplateSheetXml("To-Do Reminders", todoRows))
            writeZip(zip, "xl/worksheets/sheet5.xml", buildStyledTemplateSheetXml("Warehouse Spare Parts Catalog", warehousePartRows))
            writeZip(zip, "xl/worksheets/sheet6.xml", buildStyledTemplateSheetXml("Engineers Roster", engineerRows))
        }
    }

    private fun parseGroupsSheet(
        rows: List<List<String>>,
        headers: List<String>,
        out: MutableList<ImportedGroupRow>
    ) {
        val nameCol = findCol(headers, "group name", "name", "group").coerceAtLeast(0)
        val scopeCol = findCol(headers, "scope")
        val colorCol = findCol(headers, "color")

        rows.forEach { row ->
            val name = row.getOrNull(nameCol)?.trim().orEmpty()
            if (name.isEmpty()) return@forEach
            val scopeRaw = row.getOrNull(scopeCol)?.trim()?.uppercase().orEmpty()
            val scope = runCatching { GroupScope.valueOf(scopeRaw) }.getOrDefault(GroupScope.ALL)
            val color = row.getOrNull(colorCol)?.trim()?.uppercase()?.ifEmpty { "COBALT" } ?: "COBALT"
            out += ImportedGroupRow(name = name, scope = scope, colorKey = color)
        }
    }

    private fun parseMachinesSheet(
        rows: List<List<String>>,
        headers: List<String>,
        out: MutableList<ImportedMachineRow>,
        warnings: MutableList<String>
    ) {
        val codeCol = findCol(headers, "asset code", "asset", "machine id", "code")
        val nameCol = findCol(headers, "machine name", "name", "machine")
        val zoneCol = findCol(headers, "location zone", "location", "zone", "bay", "line")
        val modelCol = findCol(headers, "model", "serial", "sn")
        val statusCol = findCol(headers, "status")
        val groupCol = findCol(headers, "custom group", "group")
        val notesCol = findCol(headers, "notes", "note", "remark")

        if (codeCol < 0 && nameCol < 0) {
            warnings += "Machines sheet is missing 'Asset Code' or 'Machine Name' columns."
            return
        }

        rows.forEachIndexed { idx, row ->
            val rawName = row.getOrNull(if (nameCol >= 0) nameCol else codeCol)?.trim().orEmpty()
            val rawCode = row.getOrNull(if (codeCol >= 0) codeCol else nameCol)?.trim().orEmpty()
            if (rawName.isEmpty() && rawCode.isEmpty()) return@forEachIndexed
            val assetCode = (rawCode.ifEmpty { "MCH-${100 + idx}" }).uppercase()
            val machineName = rawName.ifEmpty { assetCode }
            val statusStr = row.getOrNull(statusCol)?.trim()?.uppercase().orEmpty()
            val status = when {
                statusStr.contains("MALFUNCTION") || statusStr.contains("DOWN") -> MachineStatus.MALFUNCTION
                statusStr.contains("DUE") -> MachineStatus.MAINTENANCE_DUE
                else -> MachineStatus.OPERATIONAL
            }
            out += ImportedMachineRow(
                assetCode = assetCode,
                name = machineName,
                locationZone = row.getOrNull(zoneCol)?.trim()?.ifEmpty { "Main Floor" } ?: "Main Floor",
                modelInfo = row.getOrNull(modelCol)?.trim()?.ifEmpty { "Standard Unit" } ?: "Standard Unit",
                status = status,
                groupName = row.getOrNull(groupCol)?.trim().orEmpty(),
                notes = row.getOrNull(notesCol)?.trim().orEmpty()
            )
        }
    }

    private fun parseTasksSheet(
        rows: List<List<String>>,
        headers: List<String>,
        defaultEngineer: String,
        out: MutableList<ImportedTaskRow>,
        warnings: MutableList<String>
    ) {
        val codeCol = findCol(headers, "asset code", "asset", "machine code", "machine id", "machine", "equipment")
        val titleCol = findCol(headers, "task title", "title", "task", "activity")
        val descCol = findCol(headers, "description", "checklist", "notes")
        val cadenceCol = findCol(headers, "cadence", "frequency", "period")
        val deadlineCol = findCol(headers, "deadline", "due date", "due")
        val estCol = findCol(headers, "est. minutes", "est", "minutes", "time")
        val picCol = findCol(headers, "person in charge", "pic", "engineer", "technician", "assigned")
        val assistantCol = findCol(headers, "assistant", "helpers", "co-engineer")
        val prioCol = findCol(headers, "priority")
        val groupCol = findCol(headers, "custom group", "group")
        val remCol = findCol(headers, "reminder")
        val leadHoursCol = findCol(headers, "reminder lead hours", "lead hours", "lead time")

        if (titleCol < 0 || codeCol < 0) {
            warnings += "Tasks sheet requires 'Asset Code' (or 'Machine') and 'Task Title' columns."
            return
        }

        val defaultDeadline = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(8)
        rows.forEach { row ->
            val assetCode = row.getOrNull(codeCol)?.trim().orEmpty()
            val title = row.getOrNull(titleCol)?.trim().orEmpty()
            if (assetCode.isEmpty() || title.isEmpty()) return@forEach

            val cadRaw = row.getOrNull(cadenceCol)?.trim()?.uppercase().orEmpty()
            val cadence = when {
                cadRaw.contains("ONCE") || cadRaw.contains("ONE") || cadRaw.contains("SINGLE") -> Cadence.ONCE
                cadRaw.contains("YEAR") || cadRaw.contains("ANNUAL") -> Cadence.YEARLY
                cadRaw.contains("MONTH") -> Cadence.MONTHLY
                cadRaw.contains("WEEK") -> Cadence.WEEKLY
                else -> Cadence.DAILY
            }

            val prioRaw = row.getOrNull(prioCol)?.trim()?.uppercase().orEmpty()
            val priority = when {
                prioRaw.contains("URGENT") || prioRaw.contains("CRITICAL") -> ReminderPriority.URGENT
                prioRaw.contains("HIGH") -> ReminderPriority.HIGH
                else -> ReminderPriority.NORMAL
            }

            val parsedDeadline = parseFlexibleDateMillis(row.getOrNull(deadlineCol))
            val estMin = row.getOrNull(estCol)?.trim()?.toDoubleOrNull()?.toInt()?.coerceAtLeast(1) ?: 30
            val pic = row.getOrNull(picCol)?.trim()?.ifEmpty { defaultEngineer } ?: defaultEngineer
            val assistants = row.getOrNull(assistantCol)?.trim().orEmpty()
            val remStr = row.getOrNull(remCol)?.trim()?.uppercase().orEmpty()
            val remOn = !(remStr == "NO" || remStr == "FALSE" || remStr == "OFF" || remStr == "0")
            val leadHours = row.getOrNull(leadHoursCol)?.trim()?.toDoubleOrNull()?.toInt()?.coerceAtLeast(1) ?: 24

            out += ImportedTaskRow(
                assetCode = assetCode.uppercase(),
                title = title,
                description = row.getOrNull(descCol)?.trim().orEmpty(),
                cadence = cadence,
                deadlineMillis = parsedDeadline ?: defaultDeadline,
                estimatedMinutes = estMin,
                personInCharge = pic,
                assistantEngineers = assistants,
                priority = priority,
                groupName = row.getOrNull(groupCol)?.trim().orEmpty(),
                reminderEnabled = remOn,
                reminderLeadHours = leadHours,
                hasExplicitDeadline = parsedDeadline != null
            )
        }
    }

    private fun parseTodosSheet(
        rows: List<List<String>>,
        headers: List<String>,
        defaultEngineer: String,
        out: MutableList<ImportedTodoRow>
    ) {
        val titleCol = findCol(headers, "title", "reminder")
        val notesCol = findCol(headers, "notes", "detail")
        val repeatCol = findCol(headers, "repeat", "frequency")
        val dueCol = findCol(headers, "trigger", "due", "date")
        val prioCol = findCol(headers, "priority")
        val picCol = findCol(headers, "person in charge", "pic", "engineer")
        val codeCol = findCol(headers, "asset code", "asset", "machine")

        if (titleCol < 0) return

        val defaultDue = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(4)
        rows.forEach { row ->
            val title = row.getOrNull(titleCol)?.trim().orEmpty()
            if (title.isEmpty()) return@forEach

            val repRaw = row.getOrNull(repeatCol)?.trim()?.uppercase().orEmpty()
            val repeatRule = when {
                repRaw.contains("DAY") || repRaw.contains("DAILY") -> RepeatRule.DAILY
                repRaw.contains("WEEK") -> RepeatRule.WEEKLY
                repRaw.contains("MONTH") -> RepeatRule.MONTHLY
                repRaw.contains("YEAR") -> RepeatRule.YEARLY
                else -> RepeatRule.ONCE
            }
            val prioRaw = row.getOrNull(prioCol)?.trim()?.uppercase().orEmpty()
            val priority = when {
                prioRaw.contains("URGENT") -> ReminderPriority.URGENT
                prioRaw.contains("HIGH") -> ReminderPriority.HIGH
                else -> ReminderPriority.NORMAL
            }
            val parsedDue = parseFlexibleDateMillis(row.getOrNull(dueCol))
            out += ImportedTodoRow(
                title = title,
                notes = row.getOrNull(notesCol)?.trim().orEmpty(),
                repeatRule = repeatRule,
                dueAtMillis = parsedDue ?: defaultDue,
                priority = priority,
                personInCharge = row.getOrNull(picCol)?.trim()?.ifEmpty { defaultEngineer } ?: defaultEngineer,
                assetCode = row.getOrNull(codeCol)?.trim().orEmpty().let { if (it == "-") "" else it },
                hasExplicitDue = parsedDue != null
            )
        }
    }

    private fun parseWarehousePartsSheet(
        rows: List<List<String>>,
        headers: List<String>,
        out: MutableList<ImportedWarehousePartRow>
    ) {
        val codeCol = findCol(headers, "part code", "part id", "part no", "part number", "spare part id", "sku", "code")
        val nameCol = findCol(headers, "part name", "name", "title")
        val descCol = findCol(headers, "description", "part description", "spec", "detail")
        val unitCol = findCol(headers, "default unit", "unit", "uom")
        val supplierCol = findCol(headers, "supplier name", "supplier", "vendor")
        val priceCol = findCol(headers, "unit price", "price", "cost")
        val currCol = findCol(headers, "currency", "curr")
        val supSkuCol = findCol(headers, "supplier sku", "vendor sku")
        val leadCol = findCol(headers, "lead time", "lead days")

        if (codeCol < 0 && descCol < 0 && nameCol < 0) return

        rows.forEachIndexed { idx, row ->
            val rawCode = row.getOrNull(if (codeCol >= 0) codeCol else if (nameCol >= 0) nameCol else descCol)?.trim().orEmpty()
            val rawDesc = row.getOrNull(descCol)?.trim().orEmpty()
            val rawName = row.getOrNull(nameCol)?.trim().orEmpty()
            if (rawCode.isEmpty() && rawDesc.isEmpty() && rawName.isEmpty()) return@forEachIndexed
            val code = (rawCode.ifEmpty { "PART-${1000 + idx}" }).uppercase()
            val unit = row.getOrNull(unitCol)?.trim()?.ifEmpty { "pcs" } ?: "pcs"
            val supRef = row.getOrNull(supplierCol)?.trim()?.takeIf { it != "-" }.orEmpty()
            val price = row.getOrNull(priceCol)?.trim()?.replace(Regex("[^0-9.-]"), "")?.toDoubleOrNull()
            val curr = row.getOrNull(currCol)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "-" } ?: "USD"
            val supSku = row.getOrNull(supSkuCol)?.trim()?.takeIf { it != "-" }.orEmpty()
            val lead = row.getOrNull(leadCol)?.trim()?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
            out += ImportedWarehousePartRow(
                partCode = code,
                partName = rawName,
                partDescription = rawDesc.ifEmpty { rawName },
                defaultUnit = unit,
                supplierRef = supRef,
                supplierPartSku = supSku,
                unitPrice = price,
                currency = curr,
                leadTimeDays = lead
            )
        }
    }

    private fun parseEngineersSheet(
        rows: List<List<String>>,
        headers: List<String>,
        out: MutableList<ImportedEngineerRow>
    ) {
        val nameCol = findCol(headers, "engineer name", "full name", "name", "technician", "engineer")
        val codeCol = findCol(headers, "employee id", "employee code", "badge id", "badge", "emp id", "code")
        val roleCol = findCol(headers, "role", "title", "position")
        val shiftCol = findCol(headers, "shift", "schedule")

        if (nameCol < 0 && codeCol < 0) return

        rows.forEach { row ->
            val rawName = row.getOrNull(if (nameCol >= 0) nameCol else codeCol)?.trim().orEmpty()
            if (rawName.isEmpty()) return@forEach
            val rawCode = row.getOrNull(codeCol)?.trim()?.takeIf { it != "-" }.orEmpty().uppercase()
            val rawRole = row.getOrNull(roleCol)?.trim()?.ifEmpty { "Maintenance Engineer" } ?: "Maintenance Engineer"
            val rawShift = row.getOrNull(shiftCol)?.trim()?.ifEmpty { "Day Shift" } ?: "Day Shift"
            out += ImportedEngineerRow(
                name = rawName,
                employeeCode = rawCode,
                role = rawRole,
                shift = rawShift
            )
        }
    }

    private fun findCol(headers: List<String>, vararg needles: String): Int {
        for (needle in needles) {
            val exact = headers.indexOfFirst { it == needle }
            if (exact >= 0) return exact
            val partial = headers.indexOfFirst { it.contains(needle) }
            if (partial >= 0) return partial
        }
        return -1
    }

    private fun parseFlexibleDateMillis(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "-") return null

        text.toDoubleOrNull()?.let { serial ->
            if (serial > 20000.0 && serial < 90000.0) {
                val cal = Calendar.getInstance().apply {
                    set(1899, Calendar.DECEMBER, 30, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val days = serial.toInt()
                val fracMs = ((serial - days) * 86_400_000.0).toLong()
                cal.add(Calendar.DAY_OF_YEAR, days)
                return cal.timeInMillis + fracMs
            }
        }

        val formats = listOf(
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd",
            "dd/MM/yyyy HH:mm",
            "dd/MM/yyyy",
            "MM/dd/yyyy HH:mm",
            "MM/dd/yyyy",
            "dd MMM yyyy, HH:mm",
            "dd MMM yyyy"
        )
        for (pattern in formats) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun parseXmlBytes(bytes: ByteArray, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
    }

    // --- OOXML Readers ---
    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val result = mutableListOf<String>()
        parseXmlBytes(
            bytes,
            object : DefaultHandler() {
                private var inSi = false
                private var inT = false
                private val currentSi = StringBuilder()

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    val tag = localName?.ifEmpty { null } ?: qName.orEmpty()
                    when (tag) {
                        "si" -> {
                            inSi = true
                            currentSi.clear()
                        }
                        "t" -> if (inSi) inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inSi && inT) currentSi.appendRange(ch, start, start + length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = localName?.ifEmpty { null } ?: qName.orEmpty()
                    when (tag) {
                        "t" -> inT = false
                        "si" -> {
                            inSi = false
                            result += currentSi.toString()
                        }
                    }
                }
            }
        )
        return result
    }

    private fun resolveWorkbookSheets(entries: Map<String, ByteArray>): List<Pair<String, String>> {
        val relsBytes = entries["xl/_rels/workbook.xml.rels"]
        val wbBytes = entries["xl/workbook.xml"]
        if (relsBytes == null || wbBytes == null) {
            return entries.keys
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .map { it.substringAfterLast('/') to it }
        }

        val targetByRelId = mutableMapOf<String, String>()
        parseXmlBytes(
            relsBytes,
            object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    val tag = localName?.ifEmpty { null } ?: qName.orEmpty()
                    if (tag == "Relationship" && attributes != null) {
                        val id = attributes.getValue("Id")
                        val target = attributes.getValue("Target")
                        if (id != null && target != null) {
                            val norm = if (target.startsWith("/")) target.drop(1) else if (target.startsWith("xl/")) target else "xl/$target"
                            targetByRelId[id] = norm
                        }
                    }
                }
            }
        )

        val sheets = mutableListOf<Pair<String, String>>()
        parseXmlBytes(
            wbBytes,
            object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    val tag = localName?.ifEmpty { null } ?: qName.orEmpty()
                    if (tag == "sheet" && attributes != null) {
                        val name = attributes.getValue("name") ?: "Sheet"
                        val rid = attributes.getValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                            ?: attributes.getValue("r:id")
                        val path = rid?.let { targetByRelId[it] }
                        if (path != null) sheets += name to path
                    }
                }
            }
        )
        return sheets
    }

    private fun parseWorksheetRowsIndexed(bytes: ByteArray, sharedStrings: List<String>): List<IndexedSheetRow> {
        val rows = mutableListOf<IndexedSheetRow>()
        parseXmlBytes(
            bytes,
            object : DefaultHandler() {
                private var currentRow = mutableMapOf<Int, String>()
                private var currentRowNum = 0
                private var currentCol = -1
                private var currentType: String? = null
                private var inV = false
                private var inIs = false
                private var inT = false
                private val textBuf = StringBuilder()

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    val tag = localName?.ifEmpty { null } ?: qName.orEmpty()
                    when (tag) {
                        "row" -> {
                            currentRow = mutableMapOf()
                            currentRowNum = attributes?.getValue("r")?.toIntOrNull() ?: (rows.size + 1)
                        }
                        "c" -> {
                            val ref = attributes?.getValue("r")
                            currentCol = if (ref != null) parseColIndex(ref) else (currentRow.keys.maxOrNull() ?: -1) + 1
                            currentType = attributes?.getValue("t")
                            textBuf.clear()
                        }
                        "v" -> {
                            inV = true
                            textBuf.clear()
                        }
                        "is" -> {
                            inIs = true
                            textBuf.clear()
                        }
                        "t" -> if (inIs) inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inV || (inIs && inT)) textBuf.appendRange(ch, start, start + length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = localName?.ifEmpty { null } ?: qName.orEmpty()
                    when (tag) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "is" -> inIs = false
                        "c" -> {
                            val raw = textBuf.toString()
                            val value = when (currentType) {
                                "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: raw
                                else -> raw
                            }
                            if (currentCol >= 0) currentRow[currentCol] = value
                        }
                        "row" -> {
                            if (currentRow.isNotEmpty()) {
                                val maxCol = currentRow.keys.maxOrNull() ?: 0
                                val dense = (0..maxCol).map { currentRow[it].orEmpty() }
                                if (dense.any { it.isNotBlank() }) {
                                    rows += IndexedSheetRow(currentRowNum, dense)
                                }
                            }
                        }
                    }
                }
            }
        )
        return rows
    }

    private fun parseColIndex(cellRef: String): Int {
        var idx = 0
        for (ch in cellRef) {
            if (ch in 'A'..'Z') {
                idx = idx * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                idx = idx * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return idx - 1
    }

    // --- Styled Template Writer Helpers ---
    private fun writeZip(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun colLetter(idx: Int): String {
        var n = idx
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.toString()
    }

    private fun buildStyledTemplateSheetXml(bannerTitle: String, tableRows: List<List<String>>): String {
        val colCount = (tableRows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="3" topLeftCell="A4" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        sb.append("<cols>")
        for (c in 0 until colCount) {
            val maxLen = tableRows.maxOfOrNull { it.getOrNull(c)?.length ?: 0 } ?: 12
            val w = (maxLen + 5).coerceIn(14, 42)
            sb.append("""<col min="${c + 1}" max="${c + 1}" width="$w" customWidth="1"/>""")
        }
        sb.append("</cols><sheetData>")
        // Row 1: Title Banner
        sb.append("""<row r="1" ht="26" customHeight="1"><c r="A1" t="inlineStr" s="1"><is><t>${esc("MachinaLog Import Template — $bannerTitle")}</t></is></c></row>""")
        // Row 2: Subtitle / Hint
        sb.append("""<row r="2" ht="20" customHeight="1"><c r="A2" t="inlineStr" s="2"><is><t>${esc("Keep column headers in Row 3. Exact duplicates are skipped; 1-2 field differences prompt confirmation before updating.")}</t></is></c></row>""")
        // Rows 3+: Headers & Samples
        tableRows.forEachIndexed { rIdx, row ->
            val rNum = rIdx + 3
            val isHeader = rIdx == 0
            val style = if (isHeader) "3" else if (rIdx % 2 == 1) "4" else "5"
            sb.append("""<row r="$rNum"${if (isHeader) """ ht="24" customHeight="1"""" else ""}>""")
            row.forEachIndexed { cIdx, v ->
                val ref = "${colLetter(cIdx)}$rNum"
                sb.append("""<c r="$ref" t="inlineStr" s="$style"><is><t>${esc(v)}</t></is></c>""")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData>")
        if (colCount > 1) {
            val endCol = colLetter(colCount - 1)
            sb.append("""<mergeCells count="2"><mergeCell ref="A1:${endCol}1"/><mergeCell ref="A2:${endCol}2"/></mergeCells>""")
        }
        sb.append("""<autoFilter ref="A3:${colLetter(colCount - 1)}${tableRows.size + 2}"/>""")
        sb.append("</worksheet>")
        return sb.toString()
    }

    private fun templateContentTypesXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet3.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet4.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet5.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet6.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
</Types>"""

    private fun templateRootRelsXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private fun templateWorkbookXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="Custom Groups" sheetId="1" r:id="rId1"/>
    <sheet name="Machines" sheetId="2" r:id="rId2"/>
    <sheet name="Maintenance Tasks" sheetId="3" r:id="rId3"/>
    <sheet name="To-Do Reminders" sheetId="4" r:id="rId4"/>
    <sheet name="Warehouse Parts" sheetId="5" r:id="rId5"/>
    <sheet name="Engineers" sheetId="6" r:id="rId6"/>
  </sheets>
</workbook>"""

    private fun templateWorkbookRelsXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet3.xml"/>
  <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet4.xml"/>
  <Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet5.xml"/>
  <Relationship Id="rId6" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet6.xml"/>
  <Relationship Id="rId7" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

    private fun templateStylesXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="4">
    <font><sz val="11"/><color rgb="FF1A2530"/><name val="Calibri"/></font>
    <font><b/><sz val="13"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><i/><sz val="10"/><color rgb="FF334155"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
  </fonts>
  <fills count="6">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF132A4A"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFEBF3FA"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1B4965"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF8FAFC"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFD0DCE7"/></left>
      <right style="thin"><color rgb="FFD0DCE7"/></right>
      <top style="thin"><color rgb="FFD0DCE7"/></top>
      <bottom style="thin"><color rgb="FFD0DCE7"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="6">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="2" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="3" fillId="4" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="5" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
  </cellXfs>
</styleSheet>"""
}
