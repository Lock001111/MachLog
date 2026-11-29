package com.example

import com.example.data.Cadence
import com.example.data.CustomGroupEntity
import com.example.data.EngineerEntity
import com.example.data.MachineEntity
import com.example.data.MaintenanceRepository
import com.example.data.MaintenanceTaskEntity
import com.example.data.RepeatRule
import com.example.data.ServiceEntryType
import com.example.data.ServiceLogEntity
import com.example.data.ServiceLogWithParts
import com.example.data.SparePartUsedEntity
import com.example.data.SupplierEntity
import com.example.data.WarehousePartEntity
import com.example.engine.BackupSyncManager
import com.example.engine.ExcelImportEngine
import com.example.engine.ExcelImportPreview
import com.example.engine.ExportFilterParams
import com.example.engine.ImportedEngineerRow
import com.example.engine.ImportedMachineRow
import com.example.engine.ImportedTaskRow
import com.example.engine.ImportedTodoRow
import com.example.engine.ImportedWarehousePartRow
import com.example.engine.LocalWebServerManager
import com.example.engine.PortableBackupPackage
import com.example.engine.ReportExportEngine
import com.example.data.MachineStatus
import com.example.data.ReminderPriority
import com.example.data.TaskOutcome
import com.example.data.TodoReminderEntity
import com.example.data.formatEngineerList
import com.example.data.parseEngineerList
import com.example.engine.AppUpdateChecker
import com.example.engine.Formatters
import com.example.engine.SupplierBackupDto
import com.example.engine.WarehousePartBackupDto
import com.example.ui.HistoryFilterState
import com.example.ui.TodoFilterState
import com.example.ui.TodoGroupBy
import com.example.ui.components.CalendarItemFilter
import com.example.ui.components.buildCalendarDayEntries
import com.example.ui.components.filterMachinesByQuery
import com.example.ui.components.localDayKey
import com.example.ui.countApproachingOrOverdueTasks
import com.example.ui.screens.COMPLETED_TODO_GROUP_TITLE
import com.example.ui.screens.TodoFeedItem
import com.example.ui.screens.buildTodoFeedItems
import com.example.ui.screens.filterAndSortHistoryLogs
import com.example.ui.screens.filterWarehouseParts
import com.example.ui.screens.findSparePartUsageHistory
import com.example.ui.screens.groupTodoFeedItems
import com.example.ui.screens.paginateItems
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.zip.ZipInputStream

class MachinaLogicTest {

    @Test
    fun `recurring cadence rollover advances into future while preserving time`() {
        val baseCal = Calendar.getInstance().apply {
            set(2026, Calendar.JANUARY, 10, 8, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowCal = Calendar.getInstance().apply {
            set(2026, Calendar.JANUARY, 12, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val nextDaily = MaintenanceRepository.computeNextCadenceMillis(baseCal.timeInMillis, nowCal.timeInMillis, Cadence.DAILY)
        assertTrue(nextDaily > nowCal.timeInMillis)
        val resCal = Calendar.getInstance().apply { timeInMillis = nextDaily }
        assertEquals(8, resCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, resCal.get(Calendar.MINUTE))

        val nextYearly = MaintenanceRepository.computeNextRepeatMillis(baseCal.timeInMillis, nowCal.timeInMillis, RepeatRule.YEARLY)
        val yearCal = Calendar.getInstance().apply { timeInMillis = nextYearly }
        assertEquals(2027, yearCal.get(Calendar.YEAR))
    }

    @Test
    fun `excel export creates valid multi-sheet xlsx zip package with parameter filters`() {
        val group = CustomGroupEntity(id = 1L, name = "Line A")
        val m1 = MachineEntity(id = 10L, groupId = 1L, assetCode = "MCH-10", name = "Lathe", locationZone = "Bay 1", modelInfo = "L-10")
        val m2 = MachineEntity(id = 20L, groupId = null, assetCode = "MCH-20", name = "Compressor", locationZone = "Utility", modelInfo = "C-20")
        val t1 = MaintenanceTaskEntity(id = 100L, machineId = 10L, title = "Oil Check", cadence = Cadence.DAILY, deadlineMillis = 1700000000000L, personInCharge = "Elena")
        val t2 = MaintenanceTaskEntity(id = 101L, machineId = 20L, title = "Belt Swap", cadence = Cadence.WEEKLY, deadlineMillis = 1700000000000L, personInCharge = "Marcus")

        val log1 = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 500L,
                machineId = 10L,
                entryType = ServiceEntryType.MALFUNCTION_REPAIR,
                summaryTitle = "Coolant Leak",
                malfunctionDetails = "Replaced cracked hose",
                personInCharge = "Elena",
                serviceDurationMinutes = 45,
                completedAtMillis = 1700000000000L
            ),
            parts = listOf(
                SparePartUsedEntity(
                    id = 1L,
                    serviceLogId = 500L,
                    partName = "Coolant Hose",
                    partCode = "WH-CH-10",
                    partDescription = "Braided EPDM high-pressure 12mm coolant line",
                    fromWarehouse = true,
                    quantity = 2,
                    unit = "pcs"
                )
            )
        )

        val params = ExportFilterParams(personInCharge = "Elena")
        val dataset = ReportExportEngine.filterDataset(params, listOf(m1, m2), listOf(group), listOf(t1, t2), listOf(log1))
        assertEquals(1, dataset.tasks.size)
        assertEquals(1, dataset.logs.size)

        val baos = ByteArrayOutputStream()
        ReportExportEngine.writeXlsx(baos, params, dataset)

        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                entry = zis.nextEntry
            }
        }
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("xl/workbook.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet1.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet4.xml"))
        val sheet4 = entries["xl/worksheets/sheet4.xml"].orEmpty()
        assertTrue(sheet4.contains("Spare Part ID / No."))
        assertTrue(sheet4.contains("Spare Part Description"))
        assertTrue(sheet4.contains("From Warehouse"))
        assertTrue(sheet4.contains("WH-CH-10"))
        assertTrue(sheet4.contains("Braided EPDM high-pressure 12mm coolant line"))
    }

    @Test
    fun `excel import engine parses generated template workbook accurately`() {
        val baos = ByteArrayOutputStream()
        ExcelImportEngine.writeImportTemplateXlsx(baos)

        val preview = ExcelImportEngine.parseXlsx(
            inputStream = ByteArrayInputStream(baos.toByteArray()),
            defaultEngineer = "Alex Rivera"
        )
        assertEquals(2, preview.groups.size)
        assertEquals(2, preview.machines.size)
        assertEquals(2, preview.tasks.size)
        assertEquals(2, preview.todos.size)
        assertEquals(2, preview.warehouseParts.size)
        assertEquals("MCH-601", preview.machines.first().assetCode)
        assertEquals(Cadence.MONTHLY, preview.tasks[1].cadence)
        assertEquals(RepeatRule.WEEKLY, preview.todos[1].repeatRule)
        assertEquals("TR-NZL-15", preview.warehouseParts.first().partCode)
    }

    @Test
    fun `warehouse catalog filter matches multi-token queries across code and description`() {
        val parts = listOf(
            WarehousePartEntity(id = 1L, partCode = "BRG-6205-2RS", partName = "Deep Groove Bearing", partDescription = "SKF 25x52x15mm double-sealed conveyor bearing"),
            WarehousePartEntity(id = 2L, partCode = "HF-40-10UM", partName = "Hydraulic Return Filter", partDescription = "10-micron spin-on return tank filter"),
            WarehousePartEntity(id = 3L, partCode = "SOL-24DC-52", partName = "Pneumatic Solenoid", partDescription = "24V DC NAMUR directional valve")
        )

        val byCode = filterWarehouseParts(parts, "brg 6205")
        assertEquals(1, byCode.size)
        assertEquals("BRG-6205-2RS", byCode.first().partCode)

        val byDesc = filterWarehouseParts(parts, "10-micron tank")
        assertEquals(1, byDesc.size)
        assertEquals("HF-40-10UM", byDesc.first().partCode)

        assertEquals(3, filterWarehouseParts(parts, "   ").size)
    }

    @Test
    fun `backup json parser decodes empty portable package`() {
        val sampleJson = """
            {
              "schemaVersion": 1,
              "exportedAtMillis": 1700000000000,
              "deviceLabel": "Pixel Tablet",
              "groups": [],
              "machines": [],
              "tasks": [],
              "todos": [],
              "serviceLogs": [],
              "warehouseParts": [
                {
                  "uuid": "wp-1",
                  "partCode": "HF-40-10UM",
                  "partName": "Hydraulic Return Filter",
                  "partDescription": "10-micron return element",
                  "defaultUnit": "pcs",
                  "updatedAtMillis": 1700000000000
                }
              ]
            }
        """.trimIndent()
        val parsed: PortableBackupPackage? = BackupSyncManager.parseBackupJson(sampleJson)
        assertNotNull(parsed)
        assertEquals("Pixel Tablet", parsed?.deviceLabel)
        assertEquals(1, parsed?.warehouseParts?.size)
        assertEquals("HF-40-10UM", parsed?.warehouseParts?.firstOrNull()?.partCode)
    }

    @Test
    fun `local web server http parser handles query strings and exact binary content length`() {
        val binaryPayload = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01, 0x7F, -128)
        val header = buildString {
            append("POST /api/excel/import?replace=true&pin=4821 HTTP/1.1\r\n")
            append("Host: 192.168.1.42:8080\r\n")
            append("X-Machina-Pin: 4821\r\n")
            append("Content-Length: ${binaryPayload.size}\r\n")
            append("\r\n")
        }.toByteArray(Charsets.ISO_8859_1)

        val stream = BufferedInputStream(ByteArrayInputStream(header + binaryPayload))
        val parsed = LocalWebServerManager.readHttpRequest(stream)
        assertNotNull(parsed)
        assertEquals("POST", parsed?.method)
        assertEquals("/api/excel/import", parsed?.path)
        assertEquals("true", parsed?.query?.get("replace"))
        assertEquals("4821", parsed?.headers?.get("x-machina-pin"))
        assertArrayEquals(binaryPayload, parsed?.body)

        // Ensure network discovery safely returns non-null list
        val ips = LocalWebServerManager.discoverLocalIpv4Addresses()
        assertNotNull(ips)
    }

    @Test
    fun `excel diff summary detects new and modified machines, tasks, and warehouse parts while skipping duplicates`() {
        val existingMachines = listOf(
            MachineEntity(
                id = 10L,
                assetCode = "MCH-100",
                name = "CNC Lathe A",
                locationZone = "Bay 1",
                modelInfo = "Haas ST-10",
                status = MachineStatus.OPERATIONAL,
                notes = "Primary lathe"
            )
        )
        val existingTasks = listOf(
            MaintenanceTaskEntity(
                id = 20L,
                machineId = 10L,
                title = "Check Spindle Coolant",
                description = "Inspect coolant level",
                cadence = Cadence.DAILY,
                deadlineMillis = 1700000000000L,
                estimatedMinutes = 15,
                personInCharge = "Elena",
                reminderEnabled = true
            ),
            MaintenanceTaskEntity(
                id = 21L,
                machineId = 10L,
                title = "Filter Flush",
                description = "Old description",
                cadence = Cadence.WEEKLY,
                deadlineMillis = 1700000000000L,
                estimatedMinutes = 30,
                personInCharge = "Elena",
                reminderEnabled = true
            )
        )
        val existingParts = listOf(
            WarehousePartEntity(
                id = 30L,
                partCode = "BRG-6205",
                partName = "Bearing 6205",
                partDescription = "Standard sealed bearing",
                defaultUnit = "pcs"
            ),
            WarehousePartEntity(
                id = 31L,
                partCode = "FLT-10",
                partName = "Return Filter",
                partDescription = "25-micron filter",
                defaultUnit = "pcs"
            )
        )

        val preview = ExcelImportPreview(
            groups = emptyList(),
            machines = listOf(
                // Exact duplicate of MCH-100 (plus extra duplicate row inside workbook) -> both skipped
                ImportedMachineRow("mch-100", "CNC Lathe A", "Bay 1", "Haas ST-10", MachineStatus.OPERATIONAL, "", "Primary lathe"),
                ImportedMachineRow("MCH-100", "CNC Lathe A", "Bay 1", "Haas ST-10", MachineStatus.OPERATIONAL, "", "Primary lathe"),
                // Brand new machine -> 1 new
                ImportedMachineRow("MCH-200", "Hydraulic Press", "Bay 2", "Schuler 200T", MachineStatus.OPERATIONAL, "", "")
            ),
            tasks = listOf(
                // Identical task (without explicit deadline column) -> skipped duplicate
                ImportedTaskRow("MCH-100", "Check Spindle Coolant", "Inspect coolant level", Cadence.DAILY, 9999999999999L, 15, "Elena", groupName = "", reminderEnabled = true, hasExplicitDeadline = false),
                // Changed description & PIC -> 1 updated
                ImportedTaskRow("MCH-100", "Filter Flush", "Updated ultrasonic flush", Cadence.WEEKLY, 1700000000000L, 30, "Marcus", groupName = "", reminderEnabled = true, hasExplicitDeadline = true),
                // Brand new task on existing machine -> 1 new
                ImportedTaskRow("MCH-100", "Axis Grease", "Lubricate ballscrews", Cadence.MONTHLY, 1700000000000L, 45, "Elena", groupName = "", reminderEnabled = true, hasExplicitDeadline = true),
                // Brand new task on newly imported machine -> 1 new
                ImportedTaskRow("MCH-200", "Ram Seal Check", "Verify zero drip", Cadence.DAILY, 1700000000000L, 20, "Marcus", groupName = "", reminderEnabled = true, hasExplicitDeadline = true)
            ),
            todos = emptyList(),
            warehouseParts = listOf(
                // Identical duplicate -> skipped
                ImportedWarehousePartRow("BRG-6205", "Bearing 6205", "Standard sealed bearing", "pcs"),
                // Changed description -> 1 updated
                ImportedWarehousePartRow("flt-10", "Return Filter", "10-micron upgraded filter", "pcs"),
                // Brand new part -> 1 new
                ImportedWarehousePartRow("BELT-A42", "Drive Belt A42", "Kevlar V-belt", "pcs")
            ),
            warnings = emptyList()
        )

        val diff = ExcelImportEngine.computeDiffSummary(
            preview = preview,
            existingGroups = emptyList(),
            existingMachines = existingMachines,
            existingTasks = existingTasks,
            existingTodos = emptyList(),
            existingWarehouseParts = existingParts
        )

        assertEquals(1, diff.machines.newCount)
        assertEquals(0, diff.machines.updatedCount)
        assertEquals(2, diff.machines.unchangedSkippedCount)

        assertEquals(2, diff.tasks.newCount)
        assertEquals(1, diff.tasks.updatedCount)
        assertEquals(1, diff.tasks.unchangedSkippedCount)

        assertEquals(1, diff.warehouseParts.newCount)
        assertEquals(1, diff.warehouseParts.updatedCount)
        assertEquals(1, diff.warehouseParts.unchangedSkippedCount)

        assertEquals(4, diff.totalNew)
        assertEquals(2, diff.totalUpdated)
        assertEquals(4, diff.totalSkippedDuplicates)
    }

    @Test
    fun `engineer list helpers and lead time formatter behave accurately`() {
        val parsed = parseEngineerList(" Marcus Chen , Elena Vance, marcus chen , , Priya Nair ")
        assertEquals(listOf("Marcus Chen", "Elena Vance", "marcus chen", "Priya Nair"), parsed)

        val formatted = formatEngineerList(
            names = listOf("Elena Vance", "Marcus Chen", "Priya Nair", "Marcus Chen"),
            excludePic = "elena vance"
        )
        assertEquals("Marcus Chen, Priya Nair", formatted)

        assertEquals("1 hour", Formatters.formatLeadTime(1))
        assertEquals("12 hours", Formatters.formatLeadTime(12))
        assertEquals("1 day", Formatters.formatLeadTime(24))
        assertEquals("3 days", Formatters.formatLeadTime(72))
        assertEquals("36 hours", Formatters.formatLeadTime(36))
    }

    @Test
    fun `report filter and xlsx export include outcome, rejection reason, and assistant engineers`() {
        val m1 = MachineEntity(id = 10L, assetCode = "MCH-10", name = "Lathe", locationZone = "Bay 1", modelInfo = "L-10")
        val doneLog = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 1L,
                machineId = 10L,
                entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                outcome = TaskOutcome.DONE,
                cadenceSnapshot = Cadence.ONCE,
                summaryTitle = "Spindle Alignment",
                malfunctionDetails = "Aligned within 0.01mm",
                personInCharge = "Elena Vance",
                assistantEngineers = "Marcus Chen, Priya Nair",
                serviceDurationMinutes = 50,
                completedAtMillis = 1700000000000L
            )
        )
        val rejectedLog = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 2L,
                machineId = 10L,
                entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                outcome = TaskOutcome.REJECTED,
                cadenceSnapshot = Cadence.WEEKLY,
                summaryTitle = "Hydraulic Flush",
                rejectionReason = "Machine running priority batch",
                personInCharge = "Marcus Chen",
                assistantEngineers = "Elena Vance",
                serviceDurationMinutes = 0,
                completedAtMillis = 1700005000000L
            )
        )

        val onlyRejected = ReportExportEngine.filterDataset(
            params = ExportFilterParams(outcome = TaskOutcome.REJECTED),
            machines = listOf(m1),
            groups = emptyList(),
            allTasks = emptyList(),
            allLogs = listOf(doneLog, rejectedLog)
        )
        assertEquals(1, onlyRejected.logs.size)
        assertEquals(TaskOutcome.REJECTED, onlyRejected.logs.first().log.outcome)

        val baos = ByteArrayOutputStream()
        ReportExportEngine.writeXlsx(baos, ExportFilterParams(outcome = TaskOutcome.REJECTED), onlyRejected)
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                entry = zis.nextEntry
            }
        }
        val sheet3 = entries["xl/worksheets/sheet3.xml"].orEmpty()
        assertTrue(sheet3.contains("Rejected"))
        assertTrue(sheet3.contains("Machine running priority batch"))
        assertTrue(sheet3.contains("Elena Vance"))
    }

    @Test
    fun `backup v2 json parser decodes engineers, outcomes, and task reminder lead hours`() {
        val sampleJson = """
            {
              "schemaVersion": 2,
              "exportedAtMillis": 1700000000000,
              "deviceLabel": "Pixel Tablet",
              "groups": [],
              "machines": [],
              "engineers": [
                {
                  "uuid": "eng-1",
                  "name": "Elena Vance",
                  "employeeCode": "ENG-01",
                  "role": "Lead Engineer",
                  "shift": "Day Shift",
                  "updatedAtMillis": 1700000000000
                }
              ],
              "tasks": [
                {
                  "uuid": "tsk-1",
                  "machineUuid": "m-1",
                  "title": "Check Valve",
                  "description": "",
                  "cadence": "ONCE",
                  "deadlineMillis": 1700010000000,
                  "estimatedMinutes": 20,
                  "personInCharge": "Elena Vance",
                  "assistantEngineers": "Marcus Chen",
                  "reminderEnabled": true,
                  "reminderLeadHours": 48,
                  "updatedAtMillis": 1700000000000
                }
              ],
              "todos": [],
              "serviceLogs": [
                {
                  "uuid": "log-1",
                  "machineUuid": "m-1",
                  "entryType": "PREVENTIVE_SERVICE",
                  "outcome": "REJECTED",
                  "rejectionReason": "Safety lockout active",
                  "summaryTitle": "Check Valve",
                  "malfunctionDetails": "",
                  "severity": "LOW",
                  "personInCharge": "Elena Vance",
                  "assistantEngineers": "Marcus Chen",
                  "serviceDurationMinutes": 0,
                  "completedAtMillis": 1700005000000,
                  "deadlineWasMet": false,
                  "updatedAtMillis": 1700005000000,
                  "spareParts": []
                }
              ],
              "warehouseParts": []
            }
        """.trimIndent()

        val parsed = BackupSyncManager.parseBackupJson(sampleJson)
        assertNotNull(parsed)
        assertEquals(2, parsed?.schemaVersion)
        assertEquals(1, parsed?.engineers?.size)
        assertEquals("Elena Vance", parsed?.engineers?.firstOrNull()?.name)
        assertEquals(48, parsed?.tasks?.firstOrNull()?.reminderLeadHours)
        assertEquals("ONCE", parsed?.tasks?.firstOrNull()?.cadence)
        assertEquals("REJECTED", parsed?.serviceLogs?.firstOrNull()?.outcome)
        assertEquals("Safety lockout active", parsed?.serviceLogs?.firstOrNull()?.rejectionReason)
        assertEquals("Marcus Chen", parsed?.serviceLogs?.firstOrNull()?.assistantEngineers)
    }

    @Test
    fun `app update version comparator detects newer tags accurately`() {
        assertTrue(AppUpdateChecker.isRemoteVersionNewer("v1.0.1", "1.0", 1))
        assertTrue(AppUpdateChecker.isRemoteVersionNewer("v1.2.0", "1.0", 1))
        assertTrue(AppUpdateChecker.isRemoteVersionNewer("2.0", "1.9.9", 10))
        assertFalse(AppUpdateChecker.isRemoteVersionNewer("v1.0", "1.0", 1))
        assertFalse(AppUpdateChecker.isRemoteVersionNewer("v1.0.0", "1.0", 1))
        assertFalse(AppUpdateChecker.isRemoteVersionNewer("v0.9.5", "1.0", 1))
    }

    @Test
    fun `warehouse search picker enforces 3 character minimum threshold`() {
        val parts = listOf(
            WarehousePartEntity(id = 1L, partCode = "BRG-6205-2RS", partName = "Deep Groove Bearing", partDescription = "SKF 25x52x15mm conveyor bearing"),
            WarehousePartEntity(id = 2L, partCode = "HF-40-10UM", partName = "Hydraulic Return Filter", partDescription = "10-micron return tank filter")
        )
        assertTrue(filterWarehouseParts(parts, "", minQueryLength = 3).isEmpty())
        assertTrue(filterWarehouseParts(parts, "b", minQueryLength = 3).isEmpty())
        assertTrue(filterWarehouseParts(parts, "br", minQueryLength = 3).isEmpty())

        val matched = filterWarehouseParts(parts, "brg", minQueryLength = 3)
        assertEquals(1, matched.size)
        assertEquals("BRG-6205-2RS", matched.first().partCode)
    }

    @Test
    fun `paginateItems supports 25, 50, and 100 per page with boundary clamping`() {
        val items = (1..120).toList()

        val page1Size25 = paginateItems(items, pageIndex = 0, pageSize = 25)
        assertEquals(5, page1Size25.totalPages)
        assertEquals(1, page1Size25.startNumber)
        assertEquals(25, page1Size25.endNumber)
        assertEquals(25, page1Size25.items.size)

        val lastPageSize25 = paginateItems(items, pageIndex = 99, pageSize = 25)
        assertEquals(4, lastPageSize25.safePageIndex)
        assertEquals(101, lastPageSize25.startNumber)
        assertEquals(120, lastPageSize25.endNumber)
        assertEquals(20, lastPageSize25.items.size)

        val pageSize50 = paginateItems(items, pageIndex = 1, pageSize = 50)
        assertEquals(3, pageSize50.totalPages)
        assertEquals(51, pageSize50.startNumber)
        assertEquals(100, pageSize50.endNumber)

        val pageSize100 = paginateItems(items, pageIndex = 1, pageSize = 100)
        assertEquals(2, pageSize100.totalPages)
        assertEquals(101, pageSize100.startNumber)
        assertEquals(120, pageSize100.endNumber)

        val emptyPaged = paginateItems(emptyList<Int>(), pageIndex = 0, pageSize = 25)
        assertEquals(0, emptyPaged.totalItems)
        assertEquals(1, emptyPaged.totalPages)
    }

    @Test
    fun `task priority is preserved in excel import template and backup json`() {
        val baos = ByteArrayOutputStream()
        ExcelImportEngine.writeImportTemplateXlsx(baos)
        val preview = ExcelImportEngine.parseXlsx(
            inputStream = ByteArrayInputStream(baos.toByteArray()),
            defaultEngineer = "Alex Rivera"
        )
        assertEquals(2, preview.tasks.size)
        assertEquals(ReminderPriority.HIGH, preview.tasks[0].priority)

        val jsonWithPrio = """
            {
              "schemaVersion": 2,
              "exportedAtMillis": 1700000000000,
              "deviceLabel": "Pixel Tablet",
              "groups": [],
              "machines": [],
              "engineers": [],
              "tasks": [
                {
                  "uuid": "tsk-prio",
                  "machineUuid": "m-1",
                  "title": "Emergency Motor Inspection",
                  "description": "",
                  "cadence": "DAILY",
                  "priority": "URGENT",
                  "deadlineMillis": 1700010000000,
                  "estimatedMinutes": 30,
                  "personInCharge": "Elena Vance",
                  "reminderEnabled": true,
                  "reminderLeadHours": 12,
                  "updatedAtMillis": 1700000000000
                }
              ],
              "todos": [],
              "serviceLogs": [],
              "warehouseParts": []
            }
        """.trimIndent()
        val decoded = BackupSyncManager.parseBackupJson(jsonWithPrio)
        assertEquals("URGENT", decoded?.tasks?.firstOrNull()?.priority)
    }

    @Test
    fun `buildTodoFeedItems merges reminder-enabled tasks and applies filters and date sorting`() {
        val m1 = MachineEntity(id = 1L, groupId = 10L, assetCode = "MCH-10", name = "Lathe", locationZone = "Bay 1", modelInfo = "L-10")
        val m2 = MachineEntity(id = 2L, groupId = 20L, assetCode = "MCH-20", name = "Press", locationZone = "Bay 2", modelInfo = "P-20")
        val machinesById = mapOf(1L to m1, 2L to m2)

        val baseDeadline = 1_800_000_000_000L
        val tasks = listOf(
            MaintenanceTaskEntity(
                id = 100L,
                machineId = 1L,
                title = "Spindle Bearing Grease",
                description = "Use lithium EP2",
                cadence = Cadence.WEEKLY,
                deadlineMillis = baseDeadline,
                personInCharge = "Elena Vance",
                assistantEngineers = "Marcus Chen",
                priority = ReminderPriority.HIGH,
                reminderEnabled = true,
                reminderLeadHours = 24,
                createdAtMillis = baseDeadline - 200_000_000L
            ),
            MaintenanceTaskEntity(
                id = 101L,
                machineId = 2L,
                title = "Silent Unreminded Check",
                cadence = Cadence.DAILY,
                deadlineMillis = baseDeadline,
                personInCharge = "Marcus Chen",
                priority = ReminderPriority.URGENT,
                reminderEnabled = false,
                reminderLeadHours = 12
            )
        )
        val todos = listOf(
            TodoReminderEntity(
                id = 200L,
                title = "Order Coolant Drums",
                notes = "Vendor B",
                machineId = 2L,
                personInCharge = "Priya Nair",
                repeatRule = RepeatRule.ONCE,
                dueAtMillis = baseDeadline - 10_000_000L,
                priority = ReminderPriority.NORMAL,
                isCompleted = false
            ),
            TodoReminderEntity(
                id = 201L,
                title = "Completed Audit Checklist",
                personInCharge = "Elena Vance",
                repeatRule = RepeatRule.MONTHLY,
                dueAtMillis = baseDeadline - 50_000_000L,
                priority = ReminderPriority.URGENT,
                isCompleted = true,
                completedAtMillis = baseDeadline - 40_000_000L
            )
        )

        // Default: active standalone + reminderEnabled tasks (unreminded task excluded, completed excluded)
        val defaultFeed = buildTodoFeedItems(todos, tasks, machinesById, TodoFilterState())
        assertEquals(2, defaultFeed.size)
        val linked = defaultFeed.filterIsInstance<TodoFeedItem.LinkedTaskReminder>().single()
        assertEquals("Spindle Bearing Grease", linked.title)
        assertEquals(baseDeadline - 24L * 3_600_000L, linked.triggerAtMillis)

        // Show completed includes the completed row at the end
        val withCompleted = buildTodoFeedItems(todos, tasks, machinesById, TodoFilterState(showCompleted = true))
        assertEquals(3, withCompleted.size)
        assertTrue(withCompleted.last().isCompleted)

        // Filter by priority + assistant engineer + group + repeatRule
        val byAssistantAndGroup = buildTodoFeedItems(
            todos = todos,
            tasks = tasks,
            machinesById = machinesById,
            filter = TodoFilterState(
                priority = ReminderPriority.HIGH,
                picFilter = "Marcus Chen",
                groupId = 10L,
                repeatRule = RepeatRule.WEEKLY,
                searchQuery = "spindle"
            )
        )
        assertEquals(1, byAssistantAndGroup.size)
        assertEquals("Spindle Bearing Grease", byAssistantAndGroup.first().title)

        // Descending sort places Order Coolant Drums (deadline - 10M) before Spindle trigger (deadline - 86.4M)
        val descFeed = buildTodoFeedItems(todos, tasks, machinesById, TodoFilterState(sortAscending = false))
        assertEquals("Order Coolant Drums", descFeed.first().title)
    }

    @Test
    fun `filterAndSortHistoryLogs filters by priority, outcome, cadence, group, engineer, query and sorts by date`() {
        val m1 = MachineEntity(id = 1L, groupId = 10L, assetCode = "MCH-10", name = "Lathe", locationZone = "Bay 1", modelInfo = "L-10")
        val m2 = MachineEntity(id = 2L, groupId = 20L, assetCode = "MCH-20", name = "Press", locationZone = "Bay 2", modelInfo = "P-20")
        val machinesById = mapOf(1L to m1, 2L to m2)

        val l1 = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 1L,
                machineId = 1L,
                entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                outcome = TaskOutcome.DONE,
                cadenceSnapshot = Cadence.WEEKLY,
                prioritySnapshot = ReminderPriority.HIGH,
                summaryTitle = "Replace Spindle Filter",
                personInCharge = "Elena Vance",
                assistantEngineers = "Priya Nair",
                serviceDurationMinutes = 35,
                completedAtMillis = 1_700_000_000_000L,
                createdAtMillis = 1_699_900_000_000L
            ),
            parts = listOf(
                SparePartUsedEntity(id = 10L, serviceLogId = 1L, partName = "Spindle Filter", partCode = "SF-100", quantity = 1, unit = "pcs")
            )
        )
        val l2 = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 2L,
                machineId = 2L,
                entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                outcome = TaskOutcome.REJECTED,
                cadenceSnapshot = Cadence.MONTHLY,
                prioritySnapshot = ReminderPriority.URGENT,
                summaryTitle = "Hydraulic Valve Rebuild",
                rejectionReason = "Production bottleneck",
                personInCharge = "Marcus Chen",
                serviceDurationMinutes = 0,
                completedAtMillis = 1_700_050_000_000L,
                createdAtMillis = 1_699_950_000_000L
            )
        )

        val sortedAsc = filterAndSortHistoryLogs(listOf(l1, l2), machinesById, HistoryFilterState(sortAscending = true))
        assertEquals(listOf(1L, 2L), sortedAsc.map { it.log.id })

        val sortedDesc = filterAndSortHistoryLogs(listOf(l1, l2), machinesById, HistoryFilterState(sortAscending = false))
        assertEquals(listOf(2L, 1L), sortedDesc.map { it.log.id })

        val filteredDone = filterAndSortHistoryLogs(
            serviceLogs = listOf(l1, l2),
            machinesById = machinesById,
            filter = HistoryFilterState(
                outcome = TaskOutcome.DONE,
                priority = ReminderPriority.HIGH,
                cadence = Cadence.WEEKLY,
                groupId = 10L,
                picFilter = "Priya Nair",
                searchQuery = "SF-100"
            )
        )
        assertEquals(1, filteredDone.size)
        assertEquals(1L, filteredDone.first().log.id)
    }

    @Test
    fun `findSparePartUsageHistory returns machines where part was used sorted newest first`() {
        val m1 = MachineEntity(id = 1L, assetCode = "MCH-10", name = "Lathe", locationZone = "Bay 1", modelInfo = "L-10")
        val m2 = MachineEntity(id = 2L, assetCode = "MCH-20", name = "Press", locationZone = "Bay 2", modelInfo = "P-20")
        val targetPart = WarehousePartEntity(id = 5L, partCode = "BRG-6205", partName = "Bearing 6205", defaultUnit = "pcs")

        val older = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 1L, machineId = 1L, entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                summaryTitle = "Lathe Bearing Swap", personInCharge = "Elena Vance",
                serviceDurationMinutes = 40, completedAtMillis = 1_700_000_000_000L
            ),
            parts = listOf(SparePartUsedEntity(id = 1L, serviceLogId = 1L, partName = "Bearing 6205", partCode = "brg-6205", quantity = 2, unit = "pcs"))
        )
        val newer = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 2L, machineId = 2L, entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                summaryTitle = "Press Roller Replacement", personInCharge = "Marcus Chen",
                serviceDurationMinutes = 55, completedAtMillis = 1_700_100_000_000L
            ),
            parts = listOf(SparePartUsedEntity(id = 2L, serviceLogId = 2L, partName = "Bearing 6205", partCode = "", quantity = 4, unit = "pcs"))
        )
        val unrelated = ServiceLogWithParts(
            log = ServiceLogEntity(
                id = 3L, machineId = 2L, entryType = ServiceEntryType.PREVENTIVE_SERVICE,
                summaryTitle = "Belt Swap", personInCharge = "Marcus Chen",
                serviceDurationMinutes = 20, completedAtMillis = 1_700_200_000_000L
            ),
            parts = listOf(SparePartUsedEntity(id = 3L, serviceLogId = 3L, partName = "Drive Belt", partCode = "BLT-1", quantity = 1, unit = "pcs"))
        )

        val history = findSparePartUsageHistory(targetPart, listOf(older, newer, unrelated), mapOf(1L to m1, 2L to m2))
        assertEquals(2, history.size)
        assertEquals("MCH-20", history[0].machine?.assetCode)
        assertEquals(4, history[0].usedPart.quantity)
        assertEquals("MCH-10", history[1].machine?.assetCode)
        assertEquals(2, history[1].usedPart.quantity)
    }

    @Test
    fun `countApproachingOrOverdueTasks counts overdue, 24h approaching, and reminder lead tasks`() {
        val now = 1_700_000_000_000L
        val hour = 3_600_000L

        val overdue = MaintenanceTaskEntity(
            id = 1L,
            machineId = 1L,
            title = "Overdue Valve Check",
            cadence = Cadence.DAILY,
            deadlineMillis = now - 2 * hour,
            personInCharge = "Elena Vance"
        )
        val within24h = MaintenanceTaskEntity(
            id = 2L,
            machineId = 1L,
            title = "Approaching within 24h",
            cadence = Cadence.WEEKLY,
            deadlineMillis = now + 6 * hour,
            personInCharge = "Elena Vance"
        )
        val withinReminderLead = MaintenanceTaskEntity(
            id = 3L,
            machineId = 1L,
            title = "Approaching via 48h reminder lead",
            cadence = Cadence.MONTHLY,
            deadlineMillis = now + 36 * hour,
            personInCharge = "Marcus Chen",
            reminderEnabled = true,
            reminderLeadHours = 48
        )
        val distantWithoutTrigger = MaintenanceTaskEntity(
            id = 4L,
            machineId = 1L,
            title = "Distant Task",
            cadence = Cadence.MONTHLY,
            deadlineMillis = now + 72 * hour,
            personInCharge = "Marcus Chen",
            reminderEnabled = true,
            reminderLeadHours = 24
        )

        val count = countApproachingOrOverdueTasks(
            tasks = listOf(overdue, within24h, withinReminderLead, distantWithoutTrigger),
            nowMillis = now
        )
        assertEquals(3, count)
    }

    @Test
    fun `readHttpRequest handles empty and truncated streams gracefully without throwing`() {
        val emptyInput = BufferedInputStream(ByteArrayInputStream(ByteArray(0)))
        assertNull(LocalWebServerManager.readHttpRequest(emptyInput))

        val truncatedPayload = "POST /api/tasks HTTP/1.1\r\nHost: localhost\r\nContent-Length: 100\r\n\r\n{\"partial\":true"
        val truncatedInput = BufferedInputStream(ByteArrayInputStream(truncatedPayload.toByteArray(Charsets.UTF_8)))
        assertNull(LocalWebServerManager.readHttpRequest(truncatedInput))
    }

    @Test
    fun `groupTodoFeedItems isolates completed entries under Completed Tasks and To-Do Reminder`() {
        val openLinked = MaintenanceTaskEntity(
            id = 1L,
            machineId = 1L,
            title = "Open Linked Check",
            cadence = Cadence.WEEKLY,
            deadlineMillis = 1_700_050_000_000L,
            personInCharge = "Elena Vance",
            reminderEnabled = true,
            reminderLeadHours = 12
        )
        val openTodo = TodoReminderEntity(
            id = 10L,
            title = "Open Plain Reminder",
            dueAtMillis = 1_700_040_000_000L,
            isCompleted = false
        )
        val completedTodo = TodoReminderEntity(
            id = 11L,
            title = "Completed Plain Reminder",
            dueAtMillis = 1_700_030_000_000L,
            isCompleted = true,
            completedAtMillis = 1_700_035_000_000L
        )
        val items = buildTodoFeedItems(
            tasks = listOf(openLinked),
            todos = listOf(openTodo, completedTodo),
            machinesById = emptyMap(),
            filter = TodoFilterState(showCompleted = true)
        )

        val sourceGrouped = groupTodoFeedItems(items, TodoGroupBy.SOURCE)
        assertEquals(listOf("From Maintenance Tasks", "Plain To-Do Reminders", COMPLETED_TODO_GROUP_TITLE), sourceGrouped.map { it.first })
        assertEquals(1, sourceGrouped.last().second.size)
        assertTrue(sourceGrouped.last().second.first().isCompleted)

        val flatGrouped = groupTodoFeedItems(items, TodoGroupBy.NONE)
        assertEquals(listOf("All Reminders", COMPLETED_TODO_GROUP_TITLE), flatGrouped.map { it.first })
        assertEquals(2, flatGrouped.first().second.size)
        assertEquals(1, flatGrouped.last().second.size)
    }

    @Test
    fun `filterMachinesByQuery matches machine id, description, zone, and multi-token queries`() {
        val cnc = MachineEntity(
            id = 1L,
            assetCode = "CNC-01",
            name = "5-Axis Milling Center",
            locationZone = "Bay A",
            modelInfo = "Haas UMC-750 Spindle"
        )
        val press = MachineEntity(
            id = 2L,
            assetCode = "PRS-04",
            name = "Hydraulic Stamping Press",
            locationZone = "Bay C",
            modelInfo = "Schuler 250T"
        )
        val machines = listOf(cnc, press)

        assertEquals(listOf(cnc), filterMachinesByQuery(machines, "CNC-01"))
        assertEquals(listOf(cnc), filterMachinesByQuery(machines, "spindle bay a"))
        assertEquals(listOf(press), filterMachinesByQuery(machines, "hydraulic"))
        assertEquals(machines, filterMachinesByQuery(machines, "   "))
    }

    @Test
    fun `normalizeRepoSlug cleans github URLs and falls back cleanly`() {
        assertEquals("Lock001111/MachLog", AppUpdateChecker.normalizeRepoSlug("Lock001111/MachLog"))
        assertEquals("Lock001111/MachLog", AppUpdateChecker.normalizeRepoSlug("https://github.com/Lock001111/MachLog/"))
        assertEquals("Lock001111/MachLog", AppUpdateChecker.normalizeRepoSlug("https://github.com/Lock001111/MachLog.git"))
        assertEquals("Lock001111/MachLog", AppUpdateChecker.normalizeRepoSlug("invalid"))
    }

    @Test
    fun `buildCalendarDayEntries groups tasks and todos by local day and respects filters`() {
        val day1Morning = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 15, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day1Evening = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 15, 18, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day2Noon = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 16, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val task1 = MaintenanceTaskEntity(
            id = 1L,
            machineId = 10L,
            title = "Hydraulic Seal Inspection",
            cadence = Cadence.WEEKLY,
            deadlineMillis = day1Evening,
            personInCharge = "Elena Vance"
        )
        val openTodo = TodoReminderEntity(
            id = 2L,
            title = "Order O-Ring Kit",
            dueAtMillis = day1Morning,
            isCompleted = false
        )
        val doneTodo = TodoReminderEntity(
            id = 3L,
            title = "Archive Inspection Sheet",
            dueAtMillis = day2Noon,
            isCompleted = true
        )

        val keyDay1 = localDayKey(day1Morning)
        val keyDay2 = localDayKey(day2Noon)
        assertEquals(20260415L, keyDay1)
        assertEquals(20260416L, keyDay2)
        assertEquals(keyDay1, localDayKey(day1Evening))

        val allOpen = buildCalendarDayEntries(
            tasks = listOf(task1),
            todos = listOf(openTodo, doneTodo),
            filter = CalendarItemFilter.ALL,
            includeCompletedTodos = false
        )
        assertEquals(1, allOpen.size)
        assertEquals(1, allOpen[keyDay1]?.tasks?.size)
        assertEquals(1, allOpen[keyDay1]?.todos?.size)
        assertEquals(2, allOpen[keyDay1]?.totalCount)
        assertNull(allOpen[keyDay2])

        val withDone = buildCalendarDayEntries(
            tasks = listOf(task1),
            todos = listOf(openTodo, doneTodo),
            filter = CalendarItemFilter.ALL,
            includeCompletedTodos = true
        )
        assertEquals(2, withDone.size)
        assertEquals(1, withDone[keyDay2]?.todos?.size)

        val tasksOnly = buildCalendarDayEntries(
            tasks = listOf(task1),
            todos = listOf(openTodo, doneTodo),
            filter = CalendarItemFilter.TASKS,
            includeCompletedTodos = true
        )
        assertEquals(1, tasksOnly.size)
        assertEquals(1, tasksOnly[keyDay1]?.tasks?.size)
        assertTrue(tasksOnly[keyDay1]?.todos.orEmpty().isEmpty())

        val todosOnly = buildCalendarDayEntries(
            tasks = listOf(task1),
            todos = listOf(openTodo, doneTodo),
            filter = CalendarItemFilter.TODOS,
            includeCompletedTodos = false
        )
        assertEquals(1, todosOnly.size)
        assertTrue(todosOnly[keyDay1]?.tasks.orEmpty().isEmpty())
        assertEquals(1, todosOnly[keyDay1]?.todos?.size)
    }

    @Test
    fun `formatCurrencyPrice formats supported currencies and invalid amounts safely`() {
        assertEquals("-", Formatters.formatCurrencyPrice(null, "USD"))
        assertEquals("-", Formatters.formatCurrencyPrice(Double.NaN, "USD"))
        assertEquals("$42.50", Formatters.formatCurrencyPrice(42.5, "USD"))
        assertEquals("€19.95", Formatters.formatCurrencyPrice(19.95, "eur"))
        assertEquals("£100.00", Formatters.formatCurrencyPrice(100.0, "GBP"))
        assertEquals("¥3500", Formatters.formatCurrencyPrice(3500.0, "JPY"))
        assertEquals("Rp 250000", Formatters.formatCurrencyPrice(250000.0, "IDR"))
        assertEquals("AUD 75.25", Formatters.formatCurrencyPrice(75.25, "AUD"))
    }

    @Test
    fun `backup v3 serialization roundtrips suppliers and warehouse part supplier pricing`() {
        val supplier = SupplierBackupDto(
            uuid = "sup-uuid-1",
            companyName = "Apex Bearings Ltd.",
            supplierCode = "SUP-APX",
            contactPerson = "Daniel Kim",
            phone = "+1-555-0192",
            email = "orders@apexbearings.example",
            address = "410 Industrial Pkwy",
            notes = "Next-day courier",
            updatedAtMillis = 1_700_000_000_000L
        )
        val part = WarehousePartBackupDto(
            uuid = "wp-uuid-1",
            partCode = "BRG-6205-2RS",
            partName = "Deep Groove Bearing",
            partDescription = "Sealed 25x52x15mm bearing",
            defaultUnit = "pcs",
            supplierUuid = "sup-uuid-1",
            supplierPartSku = "APX-6205-2RS",
            unitPrice = 24.75,
            currency = "USD",
            leadTimeDays = 2,
            updatedAtMillis = 1_700_000_000_000L
        )
        val pkg = PortableBackupPackage(
            schemaVersion = 3,
            exportedAtMillis = 1_700_000_000_000L,
            deviceLabel = "MachinaLog Test",
            groups = emptyList(),
            machines = emptyList(),
            tasks = emptyList(),
            todos = emptyList(),
            serviceLogs = emptyList(),
            warehouseParts = listOf(part),
            engineers = emptyList(),
            suppliers = listOf(supplier)
        )

        val json = BackupSyncManager.encodeBackupJson(pkg)
        val decoded = BackupSyncManager.parseBackupJson(json)
        assertNotNull(decoded)
        assertEquals(3, decoded?.schemaVersion)
        assertEquals(1, decoded?.suppliers?.size)
        assertEquals("Apex Bearings Ltd.", decoded?.suppliers?.firstOrNull()?.companyName)
        assertEquals("SUP-APX", decoded?.suppliers?.firstOrNull()?.supplierCode)
        assertEquals(1, decoded?.warehouseParts?.size)
        val decodedPart = decoded?.warehouseParts?.firstOrNull()
        assertEquals("sup-uuid-1", decodedPart?.supplierUuid)
        assertEquals("APX-6205-2RS", decodedPart?.supplierPartSku)
        assertEquals(24.75, decodedPart?.unitPrice ?: 0.0, 0.001)
        assertEquals("USD", decodedPart?.currency)
        assertEquals(2, decodedPart?.leadTimeDays)
    }

    @Test
    fun `generateExportFileName builds clean descriptive filenames across scopes and filters`() {
        val machine = MachineEntity(id = 5L, assetCode = "MCH-101/A", name = "Lathe", locationZone = "Bay A", modelInfo = "CNC-1")
        val group = CustomGroupEntity(id = 3L, name = "Assembly Line 1")
        val ds = ReportExportEngine.filterDataset(
            params = ExportFilterParams.forAllMasterAndReports(),
            machines = listOf(machine),
            groups = listOf(group),
            allTasks = emptyList(),
            allLogs = emptyList()
        )
        val ts = 1_700_000_000_000L

        val allName = ReportExportEngine.generateExportFileName(ExportFilterParams.forAllMasterAndReports(), ds, isPdf = true, timestampMillis = ts)
        assertTrue(allName.startsWith("MachinaLog_Full_Directory_Report_"))
        assertTrue(allName.endsWith(".pdf"))

        val mName = ReportExportEngine.generateExportFileName(
            ExportFilterParams.forMachines().copy(machineId = 5L, customGroupId = 3L),
            ds,
            isPdf = false,
            timestampMillis = ts
        )
        assertTrue(mName.startsWith("MachinaLog_Machines_MCH-101_A_Assembly_Line_1_"))
        assertTrue(mName.endsWith(".xlsx"))
        assertFalse(mName.contains("/"))

        val engName = ReportExportEngine.generateExportFileName(ExportFilterParams.forEngineers(), ds, isPdf = true, timestampMillis = ts)
        assertTrue(engName.startsWith("MachinaLog_Engineers_"))
    }

    @Test
    fun `styled multi-category Excel export generates formatted sheets that roundtrip through smart parser`() {
        val group = CustomGroupEntity(id = 1L, name = "Packaging Line")
        val supplier = SupplierEntity(id = 2L, companyName = "Apex Bearings", supplierCode = "SUP-APX")
        val machine = MachineEntity(id = 10L, groupId = 1L, assetCode = "PKG-01", name = "Case Sealer", locationZone = "Bay B", modelInfo = "Soco T-10", status = MachineStatus.OPERATIONAL)
        val part = WarehousePartEntity(id = 20L, partCode = "BRG-6205", partName = "Deep Groove Bearing", partDescription = "25x52x15mm sealed", defaultUnit = "pcs", supplierId = 2L, supplierPartSku = "APX-6205", unitPrice = 24.5, currency = "USD", leadTimeDays = 3)
        val task = MaintenanceTaskEntity(id = 30L, machineId = 10L, groupId = 1L, title = "Belt Tension Check", description = "Verify belt deflection", cadence = Cadence.WEEKLY, deadlineMillis = 1_780_000_000_000L, estimatedMinutes = 30, personInCharge = "Elena Vance", priority = ReminderPriority.HIGH)
        val todo = TodoReminderEntity(id = 40L, title = "Order Backup Belt", notes = "Check spare stock", machineId = 10L, personInCharge = "Elena Vance", repeatRule = RepeatRule.MONTHLY, dueAtMillis = 1_780_100_000_000L, priority = ReminderPriority.NORMAL)
        val eng = EngineerEntity(id = 50L, name = "Elena Vance", employeeCode = "ENG-01", role = "Lead Technician", shift = "Day Shift")

        val params = ExportFilterParams.forAllMasterAndReports()
        val dataset = ReportExportEngine.filterDataset(
            params = params,
            machines = listOf(machine),
            groups = listOf(group),
            allTasks = listOf(task),
            allLogs = emptyList(),
            allWarehouseParts = listOf(part),
            suppliers = listOf(supplier),
            allTodos = listOf(todo),
            allEngineers = listOf(eng)
        )

        val baos = ByteArrayOutputStream()
        ReportExportEngine.writeXlsx(baos, params, dataset)
        val bytes = baos.toByteArray()

        val zipEntries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    zipEntries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                }
                entry = zis.nextEntry
            }
        }
        val stylesXml = zipEntries["xl/styles.xml"].orEmpty()
        assertTrue(stylesXml.contains("<borders count="))
        assertTrue(stylesXml.contains("1B4965"))
        val workbookXml = zipEntries["xl/workbook.xml"].orEmpty()
        assertTrue(workbookXml.contains("Machines"))
        assertTrue(workbookXml.contains("Warehouse Parts"))
        assertTrue(workbookXml.contains("Maintenance Tasks"))
        assertTrue(workbookXml.contains("To-Do Reminders"))
        assertTrue(workbookXml.contains("Engineers"))
        val sheet2Xml = zipEntries["xl/worksheets/sheet2.xml"].orEmpty()
        assertTrue(sheet2Xml.contains("<mergeCells"))
        assertTrue(sheet2Xml.contains("<cols>"))
        assertTrue(sheet2Xml.contains("<autoFilter"))

        // Round-trip re-import styled export workbook (scans past title/explanation rows!)
        val reimported = ExcelImportEngine.parseXlsx(ByteArrayInputStream(bytes), "Default Eng")
        assertEquals(1, reimported.machines.size)
        assertEquals("PKG-01", reimported.machines.first().assetCode)
        assertEquals(1, reimported.warehouseParts.size)
        assertEquals("BRG-6205", reimported.warehouseParts.first().partCode)
        assertEquals(1, reimported.tasks.size)
        assertEquals("Belt Tension Check", reimported.tasks.first().title)
        assertEquals(1, reimported.todos.size)
        assertEquals("Order Backup Belt", reimported.todos.first().title)
        assertEquals(1, reimported.engineers.size)
        assertEquals("Elena Vance", reimported.engineers.first().name)
        assertTrue(reimported.sheetDetections.any { it.headerRowNumber > 1 && it.columnMappings.any { m -> m.matched } })
    }

    @Test
    fun `import template parses all 6 sheets and detects column mappings`() {
        val baos = ByteArrayOutputStream()
        ExcelImportEngine.writeImportTemplateXlsx(baos)

        val preview = ExcelImportEngine.parseXlsx(ByteArrayInputStream(baos.toByteArray()), "Fallback Eng")
        assertTrue(preview.groups.isNotEmpty())
        assertTrue(preview.machines.isNotEmpty())
        assertTrue(preview.warehouseParts.isNotEmpty())
        assertTrue(preview.tasks.isNotEmpty())
        assertTrue(preview.todos.isNotEmpty())
        assertEquals(2, preview.engineers.size)
        assertTrue(preview.sheetDetections.size >= 6)
        assertTrue(preview.sheetDetections.all { det -> det.rawHeaders.isNotEmpty() && det.sampleRows.isNotEmpty() })
    }

    @Test
    fun `computeDiffSummary skips exact duplicates and flags 1 to 2 field differences for confirmation`() {
        val existingMachine = MachineEntity(
            id = 1L,
            assetCode = "CNC-01",
            name = "Vertical Mill",
            locationZone = "Bay A",
            modelInfo = "Haas VF-2",
            status = MachineStatus.OPERATIONAL,
            notes = ""
        )
        val existingTask = MaintenanceTaskEntity(
            id = 2L,
            machineId = 1L,
            title = "Spindle Oil Check",
            description = "Inspect sight glass",
            cadence = Cadence.WEEKLY,
            deadlineMillis = 1_780_000_000_000L,
            estimatedMinutes = 30,
            personInCharge = "Elena Vance",
            priority = ReminderPriority.NORMAL,
            reminderEnabled = true,
            reminderLeadHours = 24
        )
        val existingEng = EngineerEntity(
            id = 3L,
            name = "Elena Vance",
            employeeCode = "ENG-01",
            role = "Lead Technician",
            shift = "Day Shift"
        )

        val preview = ExcelImportPreview(
            groups = emptyList(),
            machines = listOf(
                // Identical duplicate -> skipped automatically
                ImportedMachineRow("CNC-01", "Vertical Mill", "Bay A", "Haas VF-2", MachineStatus.OPERATIONAL, "", ""),
                // Brand new machine -> imported
                ImportedMachineRow("CNC-02", "Lathe Center", "Bay B", "Mazak QT", MachineStatus.OPERATIONAL, "", "")
            ),
            tasks = listOf(
                // Same machine + title, but Priority + Deadline differ (2 differences -> minor conflict!)
                ImportedTaskRow(
                    assetCode = "CNC-01",
                    title = "Spindle Oil Check",
                    description = "Inspect sight glass",
                    cadence = Cadence.WEEKLY,
                    deadlineMillis = 1_780_000_000_000L,
                    estimatedMinutes = 30,
                    personInCharge = "Elena Vance",
                    priority = ReminderPriority.URGENT,
                    groupName = "",
                    reminderEnabled = true,
                    reminderLeadHours = 24,
                    hasExplicitDeadline = false
                )
            ),
            todos = listOf(
                ImportedTodoRow("Check Filter Stock", "", RepeatRule.ONCE, 1_780_500_000_000L, ReminderPriority.NORMAL, "Elena Vance", "CNC-01")
            ),
            warehouseParts = listOf(
                ImportedWarehousePartRow("FLT-01", "Oil Filter", "Spin-on cartridge", "pcs", "Apex", "APX-10", 12.5, "USD", 2)
            ),
            warnings = emptyList(),
            engineers = listOf(
                // 1 small difference: Shift changed Day Shift -> Night Shift
                ImportedEngineerRow("Elena Vance", "ENG-01", "Lead Technician", "Night Shift")
            )
        )

        val diff = ExcelImportEngine.computeDiffSummary(
            preview = preview,
            existingGroups = emptyList(),
            existingMachines = listOf(existingMachine),
            existingTasks = listOf(existingTask),
            existingTodos = emptyList(),
            existingWarehouseParts = emptyList(),
            existingEngineers = listOf(existingEng),
            existingSuppliers = emptyList()
        )

        assertEquals(1, diff.machines.newCount)
        assertEquals(1, diff.machines.unchangedSkippedCount)
        assertEquals(0, diff.machines.updatedCount)

        assertEquals(1, diff.tasks.updatedCount)
        assertEquals(1, diff.engineers.updatedCount)
        assertEquals(1, diff.todos.newCount)
        assertEquals(1, diff.warehouseParts.newCount)

        assertEquals(2, diff.conflicts.size)
        assertEquals(2, diff.minorConflictsCount)
        assertTrue(diff.conflicts.all { it.isMinorDiff })
        assertEquals("Priority", diff.conflicts.first { it.category == "Maintenance Task" }.differences.single().fieldLabel)
        assertEquals("Shift", diff.conflicts.first { it.category == "Engineer" }.differences.single().fieldLabel)
    }
}


