package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.EngineerEntity
import com.example.data.MachineEntity
import com.example.data.MaintenanceTaskEntity
import com.example.data.ServiceLogWithParts
import com.example.data.TaskOutcome
import com.example.data.parseEngineerList
import com.example.engine.Formatters
import com.example.ui.MachinaUiState
import com.example.ui.components.CadencePill
import com.example.ui.components.CompactSearchField
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.ListPaginationFooter
import com.example.ui.components.PriorityPill
import com.example.ui.components.StatusPill
import com.example.ui.components.TaskOutcomePill
import com.example.ui.theme.LocalMachinaColors

@Composable
fun EngineersScreen(
    state: MachinaUiState,
    onSetListPageSize: (Int) -> Unit,
    onAddEngineer: () -> Unit,
    onEditEngineer: (EngineerEntity) -> Unit,
    onDeleteEngineer: (EngineerEntity) -> Unit,
    onCompleteTask: (MaintenanceTaskEntity) -> Unit,
    onRejectTask: (MaintenanceTaskEntity) -> Unit,
    onEditTask: (MaintenanceTaskEntity) -> Unit,
    onViewEngineerTasksInTab: (String) -> Unit,
    onViewEngineerHistoryInTab: (String) -> Unit,
    onImportExcel: () -> Unit = {},
    onExportEngineers: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var currentPage by rememberSaveable { mutableIntStateOf(0) }
    var inspectingEngineerId by remember { mutableStateOf<Long?>(null) }
    var inspectingHistoryEngineerId by remember { mutableStateOf<Long?>(null) }
    val sem = LocalMachinaColors.current
    val machinesById = remember(state.machines) { state.machines.associateBy { it.id } }
    val pageSize = state.preferences.todoPageSize.let { if (it in listOf(25, 50, 100)) it else 25 }

    val filtered = remember(state.engineers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) state.engineers
        else state.engineers.filter { eng ->
            eng.name.lowercase().contains(q) ||
                eng.employeeCode.lowercase().contains(q) ||
                eng.role.lowercase().contains(q) ||
                eng.shift.lowercase().contains(q)
        }
    }
    val paged = remember(filtered, currentPage, pageSize) {
        paginateItems(filtered, currentPage, pageSize)
    }

    val totalAssignedTasks = remember(state.tasks) { state.tasks.size }
    val totalReportsDone = remember(state.serviceLogs) {
        state.serviceLogs.count { it.log.outcome == TaskOutcome.DONE }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize()
    ) {
        item(key = "engineers_kpis") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                KpiMetricCard(
                    label = "Engineers",
                    value = "${state.engineers.size}",
                    icon = Icons.Filled.Groups,
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                KpiMetricCard(
                    label = "Open Tasks",
                    value = "$totalAssignedTasks",
                    icon = Icons.Filled.TaskAlt,
                    accentColor = sem.warning,
                    modifier = Modifier.weight(1f)
                )
                KpiMetricCard(
                    label = "Jobs Done",
                    value = "$totalReportsDone",
                    icon = Icons.Filled.Engineering,
                    accentColor = sem.operational,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item(key = "engineers_search") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactSearchField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        currentPage = 0
                    },
                    placeholder = "Search engineer name, badge ID, role, shift...",
                    searchTag = "engineers_search_input",
                    contentDescription = "Search engineers",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onImportExcel,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("engineers_import_excel_button")
                    ) {
                        Icon(Icons.Filled.TableView, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Excel", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onExportEngineers,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("engineers_export_button")
                    ) {
                        Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export Engineers", maxLines = 1)
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty_engineers") {
                EmptyStateCard(
                    icon = Icons.Filled.Engineering,
                    title = if (state.engineers.isEmpty()) "No engineers registered" else "No matching engineers",
                    subtitle = "Add maintenance engineers to populate the selectable Person In Charge (PIC) and Assistant Engineers roster.",
                    actionLabel = "Add Engineer",
                    onAction = onAddEngineer
                )
            }
        } else {
            items(paged.items, key = { "eng_${it.id}" }) { engineer ->
                val activePicCount = state.tasks.count {
                    it.personInCharge.equals(engineer.name, ignoreCase = true) ||
                        parseEngineerList(it.assistantEngineers).any { a -> a.equals(engineer.name, ignoreCase = true) }
                }
                val historyCount = state.serviceLogs.count {
                    it.log.personInCharge.equals(engineer.name, ignoreCase = true) ||
                        parseEngineerList(it.log.assistantEngineers).any { a -> a.equals(engineer.name, ignoreCase = true) }
                }

                EngineerCard(
                    engineer = engineer,
                    activeCount = activePicCount,
                    historyCount = historyCount,
                    onInspectActiveTasks = { inspectingEngineerId = engineer.id },
                    onInspectHistoryTasks = { inspectingHistoryEngineerId = engineer.id },
                    onEdit = { onEditEngineer(engineer) },
                    onDelete = { onDeleteEngineer(engineer) }
                )
            }

            item(key = "engineers_pagination_footer") {
                ListPaginationFooter(
                    startNumber = paged.startNumber,
                    endNumber = paged.endNumber,
                    totalItems = paged.totalItems,
                    safePageIndex = paged.safePageIndex,
                    totalPages = paged.totalPages,
                    pageSize = pageSize,
                    onPageSizeChange = { newSize ->
                        currentPage = 0
                        onSetListPageSize(newSize)
                    },
                    onPrevPage = { currentPage = (paged.safePageIndex - 1).coerceAtLeast(0) },
                    onNextPage = { currentPage = (paged.safePageIndex + 1).coerceAtMost(paged.totalPages - 1) },
                    testTagPrefix = "engineers"
                )
            }
        }

        item(key = "engineers_bottom_spacer") {
            Spacer(Modifier.height(72.dp))
        }
    }

    val inspectingEngineer = inspectingEngineerId?.let { id -> state.engineers.find { it.id == id } }
    if (inspectingEngineer != null) {
        val assignedTasks = remember(state.tasks, inspectingEngineer.name) {
            state.tasks.filter { t ->
                t.personInCharge.equals(inspectingEngineer.name, ignoreCase = true) ||
                    parseEngineerList(t.assistantEngineers).any { it.equals(inspectingEngineer.name, ignoreCase = true) }
            }.sortedBy { it.deadlineMillis }
        }
        EngineerActiveTasksDialog(
            engineer = inspectingEngineer,
            tasks = assignedTasks,
            machinesById = machinesById,
            pageSize = pageSize,
            onPageSizeChange = onSetListPageSize,
            onDismiss = { inspectingEngineerId = null },
            onCompleteTask = onCompleteTask,
            onRejectTask = onRejectTask,
            onEditTask = onEditTask,
            onViewInTasksTab = {
                inspectingEngineerId = null
                onViewEngineerTasksInTab(inspectingEngineer.name)
            }
        )
    }

    val inspectingHistoryEngineer = inspectingHistoryEngineerId?.let { id -> state.engineers.find { it.id == id } }
    if (inspectingHistoryEngineer != null) {
        val historicalLogs = remember(state.serviceLogs, inspectingHistoryEngineer.name) {
            state.serviceLogs.filter { entry ->
                entry.log.personInCharge.equals(inspectingHistoryEngineer.name, ignoreCase = true) ||
                    parseEngineerList(entry.log.assistantEngineers).any {
                        it.equals(inspectingHistoryEngineer.name, ignoreCase = true)
                    }
            }.sortedByDescending { it.log.completedAtMillis }
        }
        EngineerHistoryTasksDialog(
            engineer = inspectingHistoryEngineer,
            logs = historicalLogs,
            machinesById = machinesById,
            pageSize = pageSize,
            onPageSizeChange = onSetListPageSize,
            onDismiss = { inspectingHistoryEngineerId = null },
            onViewInHistoryTab = {
                inspectingHistoryEngineerId = null
                onViewEngineerHistoryInTab(inspectingHistoryEngineer.name)
            }
        )
    }
}

@Composable
private fun EngineerCard(
    engineer: EngineerEntity,
    activeCount: Int,
    historyCount: Int,
    onInspectActiveTasks: () -> Unit,
    onInspectHistoryTasks: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val sem = LocalMachinaColors.current
    val initials = remember(engineer.name) {
        engineer.name.trim().split(Regex("\\s+")).take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .joinToString("")
            .ifEmpty { "EN" }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("engineer_card_${engineer.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Text(
                        text = initials,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = engineer.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (engineer.employeeCode.isNotBlank()) {
                            StatusPill(
                                text = engineer.employeeCode,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "${engineer.role} · ${engineer.shift}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("edit_engineer_button_${engineer.id}")
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = "Edit engineer")
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("delete_engineer_button_${engineer.id}")
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Remove engineer",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    onClick = onInspectActiveTasks,
                    shape = RoundedCornerShape(10.dp),
                    color = if (activeCount > 0) sem.infoContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (activeCount > 0) sem.info.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("engineer_active_tasks_button_${engineer.id}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.TaskAlt,
                                contentDescription = null,
                                tint = if (activeCount > 0) sem.info else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "$activeCount Active",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (activeCount > 0) sem.info else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "View active tasks",
                            tint = if (activeCount > 0) sem.info else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Surface(
                    onClick = onInspectHistoryTasks,
                    shape = RoundedCornerShape(10.dp),
                    color = if (historyCount > 0) sem.operationalContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (historyCount > 0) sem.operational.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("engineer_history_tasks_button_${engineer.id}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.History,
                                contentDescription = null,
                                tint = if (historyCount > 0) sem.operational else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "$historyCount History",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (historyCount > 0) sem.operational else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "View historical tasks",
                            tint = if (historyCount > 0) sem.operational else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineerActiveTasksDialog(
    engineer: EngineerEntity,
    tasks: List<MaintenanceTaskEntity>,
    machinesById: Map<Long, MachineEntity>,
    pageSize: Int,
    onPageSizeChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onCompleteTask: (MaintenanceTaskEntity) -> Unit,
    onRejectTask: (MaintenanceTaskEntity) -> Unit,
    onEditTask: (MaintenanceTaskEntity) -> Unit,
    onViewInTasksTab: () -> Unit
) {
    val now = System.currentTimeMillis()
    val sem = LocalMachinaColors.current
    var modalPage by remember(engineer.id) { mutableIntStateOf(0) }
    val paged = remember(tasks, modalPage, pageSize) {
        paginateItems(tasks, modalPage, pageSize)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Surface(
                color = sem.infoContainer,
                border = BorderStroke(1.5.dp, sem.info.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(Icons.Filled.TaskAlt, contentDescription = null, tint = sem.info)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${engineer.name} · Active Tasks (${tasks.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "OPEN ASSIGNMENTS · ${engineer.role} · ${engineer.shift}",
                            style = MaterialTheme.typography.labelSmall,
                            color = sem.info
                        )
                    }
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (tasks.isEmpty()) {
                    Text(
                        text = "No active tasks currently assigned to ${engineer.name} as PIC or assistant.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    paged.items.forEach { task ->
                        val machine = machinesById[task.machineId]
                        val isPic = task.personInCharge.equals(engineer.name, ignoreCase = true)
                        val isOverdue = task.deadlineMillis < now
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(
                                width = 1.5.dp,
                                color = if (isOverdue) sem.critical else sem.info.copy(alpha = 0.65f)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("engineer_modal_task_${task.id}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                ) {
                                    PriorityPill(task.priority)
                                    CadencePill(task.cadence)
                                    StatusPill(
                                        text = if (isPic) "PIC" else "Assistant",
                                        containerColor = sem.infoContainer,
                                        contentColor = sem.info
                                    )
                                }
                                Text(task.title, style = MaterialTheme.typography.titleSmall)
                                if (machine != null) {
                                    Text(
                                        text = "${machine.assetCode} · ${machine.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "${Formatters.formatRelativeDeadline(task.deadlineMillis, now)} · ${Formatters.formatDateTime(task.deadlineMillis)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isOverdue) sem.critical else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TextButton(onClick = { onEditTask(task) }) {
                                        Text("Edit")
                                    }
                                    OutlinedButton(
                                        onClick = { onRejectTask(task) },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = sem.critical),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Reject")
                                    }
                                    Button(
                                        onClick = { onCompleteTask(task) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Complete")
                                    }
                                }
                            }
                        }
                    }

                    ListPaginationFooter(
                        startNumber = paged.startNumber,
                        endNumber = paged.endNumber,
                        totalItems = paged.totalItems,
                        safePageIndex = paged.safePageIndex,
                        totalPages = paged.totalPages,
                        pageSize = pageSize,
                        onPageSizeChange = { newSize ->
                            modalPage = 0
                            onPageSizeChange(newSize)
                        },
                        onPrevPage = { modalPage = (paged.safePageIndex - 1).coerceAtLeast(0) },
                        onNextPage = { modalPage = (paged.safePageIndex + 1).coerceAtMost(paged.totalPages - 1) },
                        testTagPrefix = "engineer_active_modal"
                    )
                }
            }
        },
        confirmButton = {
            if (tasks.isNotEmpty()) {
                Button(
                    onClick = onViewInTasksTab,
                    modifier = Modifier.testTag("engineer_filter_in_tasks_button")
                ) {
                    Text("Filter in Tasks Tab")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (tasks.isNotEmpty()) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
private fun EngineerHistoryTasksDialog(
    engineer: EngineerEntity,
    logs: List<ServiceLogWithParts>,
    machinesById: Map<Long, MachineEntity>,
    pageSize: Int,
    onPageSizeChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onViewInHistoryTab: () -> Unit
) {
    val sem = LocalMachinaColors.current
    var modalPage by remember(engineer.id) { mutableIntStateOf(0) }
    val paged = remember(logs, modalPage, pageSize) {
        paginateItems(logs, modalPage, pageSize)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Surface(
                color = sem.operationalContainer,
                border = BorderStroke(1.5.dp, sem.operational.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(Icons.Filled.History, contentDescription = null, tint = sem.operational)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${engineer.name} · History (${logs.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "COMPLETED & REJECTED LOGS · ${engineer.role} · ${engineer.shift}",
                            style = MaterialTheme.typography.labelSmall,
                            color = sem.operational
                        )
                    }
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = "No completed or rejected tasks recorded yet for ${engineer.name}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    paged.items.forEach { entry ->
                        val log = entry.log
                        val machine = machinesById[log.machineId]
                        val isPic = log.personInCharge.equals(engineer.name, ignoreCase = true)
                        val isRejected = log.outcome == TaskOutcome.REJECTED
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(
                                width = 1.5.dp,
                                color = if (isRejected) sem.critical else sem.operational.copy(alpha = 0.65f)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("engineer_modal_history_${log.id}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                ) {
                                    TaskOutcomePill(log.outcome)
                                    log.prioritySnapshot?.let { PriorityPill(it) }
                                    log.cadenceSnapshot?.let { CadencePill(it) }
                                    StatusPill(
                                        text = if (isPic) "PIC" else "Assistant",
                                        containerColor = sem.operationalContainer,
                                        contentColor = sem.operational
                                    )
                                }
                                Text(log.summaryTitle, style = MaterialTheme.typography.titleSmall)
                                if (machine != null) {
                                    Text(
                                        text = "${machine.assetCode} · ${machine.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "Created: ${Formatters.formatDateTime(log.createdAtMillis)} · Recorded: ${Formatters.formatDateTime(log.completedAtMillis)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isRejected && log.rejectionReason.isNotBlank()) {
                                    Text(
                                        text = "Rejection reason: ${log.rejectionReason}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = sem.critical
                                    )
                                } else if (log.malfunctionDetails.isNotBlank()) {
                                    Text(
                                        text = log.malfunctionDetails,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (entry.parts.isNotEmpty()) {
                                    Text(
                                        text = "Parts: " + entry.parts.joinToString(", ") {
                                            "${if (it.partCode.isNotBlank()) "[${it.partCode}] " else ""}${it.partName} ×${it.quantity} ${it.unit}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    ListPaginationFooter(
                        startNumber = paged.startNumber,
                        endNumber = paged.endNumber,
                        totalItems = paged.totalItems,
                        safePageIndex = paged.safePageIndex,
                        totalPages = paged.totalPages,
                        pageSize = pageSize,
                        onPageSizeChange = { newSize ->
                            modalPage = 0
                            onPageSizeChange(newSize)
                        },
                        onPrevPage = { modalPage = (paged.safePageIndex - 1).coerceAtLeast(0) },
                        onNextPage = { modalPage = (paged.safePageIndex + 1).coerceAtMost(paged.totalPages - 1) },
                        testTagPrefix = "engineer_history_modal"
                    )
                }
            }
        },
        confirmButton = {
            if (logs.isNotEmpty()) {
                Button(
                    onClick = onViewInHistoryTab,
                    modifier = Modifier.testTag("engineer_filter_in_history_button")
                ) {
                    Text("Filter in History Tab")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (logs.isNotEmpty()) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
fun EngineerEditorDialog(
    initialEngineer: EngineerEntity?,
    onDismiss: () -> Unit,
    onSave: (
        id: Long,
        uuid: String?,
        name: String,
        employeeCode: String,
        role: String,
        shift: String
    ) -> Unit
) {
    var name by remember { mutableStateOf(initialEngineer?.name ?: "") }
    var employeeCode by remember { mutableStateOf(initialEngineer?.employeeCode ?: "") }
    var role by remember { mutableStateOf(initialEngineer?.role ?: "Maintenance Engineer") }
    var shift by remember { mutableStateOf(initialEngineer?.shift ?: "Day Shift") }
    var nameError by remember { mutableStateOf(false) }

    val shiftPresets = listOf("Day Shift", "Night Shift", "Swing Shift", "On-Call")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialEngineer == null) "Add Engineer" else "Edit Engineer") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = false
                    },
                    label = { Text("Full Name *") },
                    isError = nameError,
                    supportingText = if (nameError) { { Text("Engineer name is required") } } else null,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("engineer_name_input")
                )

                OutlinedTextField(
                    value = employeeCode,
                    onValueChange = { employeeCode = it },
                    label = { Text("Badge / ID Code (e.g. ENG-06)") },
                    leadingIcon = { Icon(Icons.Filled.Badge, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("engineer_code_input")
                )

                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    label = { Text("Specialty / Role") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("engineer_role_input")
                )

                Text("Assigned Shift", style = MaterialTheme.typography.labelLarge)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    shiftPresets.forEach { preset ->
                        FilterChip(
                            selected = shift.equals(preset, ignoreCase = true),
                            onClick = { shift = preset },
                            leadingIcon = { Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            label = { Text(preset) }
                        )
                    }
                }

                OutlinedTextField(
                    value = shift,
                    onValueChange = { shift = it },
                    label = { Text("Shift Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank()) {
                        nameError = true
                        return@Button
                    }
                    onSave(
                        initialEngineer?.id ?: 0L,
                        initialEngineer?.uuid,
                        name,
                        employeeCode,
                        role,
                        shift
                    )
                },
                modifier = Modifier.testTag("save_engineer_button")
            ) {
                Text("Save Engineer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
