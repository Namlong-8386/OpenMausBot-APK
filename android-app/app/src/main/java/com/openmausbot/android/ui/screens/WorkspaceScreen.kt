package com.openmausbot.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openmausbot.android.data.AgentProfile
import com.openmausbot.android.data.ChatThread
import com.openmausbot.android.data.MemoryFact
import com.openmausbot.android.data.OpenMausFeaturesStore
import com.openmausbot.android.data.RoutineItem
import com.openmausbot.android.data.SkillItem
import com.openmausbot.android.data.TaskItem
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    features: OpenMausFeaturesStore,
    agents: List<AgentProfile>,
    threads: List<ChatThread>,
    onRunRoutineNow: (RoutineItem) -> Unit
) {
    val version by features.version.collectAsState()
    var subTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }

    val tasks = remember(version) { features.getTasks() }
    val memories = remember(version) { features.getMemories() }
    val skills = remember(version) { features.getSkills() }
    val routines = remember(version) { features.getRoutines() }

    val tabTitles = listOf("Tasks", "Memory", "Skills", "Routines")

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("OpenMausBot Workspace", fontWeight = FontWeight.Bold) }
                )
                TabRow(selectedTabIndex = subTab) {
                    tabTitles.forEachIndexed { idx, title ->
                        Tab(
                            selected = subTab == idx,
                            onClick = { subTab = idx },
                            text = { Text(title, maxLines = 1) }
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Thêm mới")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (subTab) {
                0 -> {
                    if (tasks.isEmpty()) {
                        item {
                            Text(
                                "Chưa có task nào. Bấm + để tạo hoặc bảo AI gọi tool task_upsert.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(tasks, key = { it.id }) { task ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.title, fontWeight = FontWeight.SemiBold)
                                    if (task.notes.isNotBlank()) {
                                        Text(
                                            task.notes,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    AssistChip(
                                        onClick = {
                                            val next = when (task.status) {
                                                "todo" -> "in_progress"
                                                "in_progress" -> "done"
                                                else -> "todo"
                                            }
                                            features.upsertTask(
                                                task.copy(status = next, updatedAt = System.currentTimeMillis())
                                            )
                                        },
                                        label = { Text("Trạng thái: ${task.status}") }
                                    )
                                }
                                IconButton(onClick = { features.deleteTask(task.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Xóa")
                                }
                            }
                        }
                    }
                }

                1 -> {
                    if (memories.isEmpty()) {
                        item {
                            Text(
                                "Chưa có ghi nhớ dài hạn nào. Bấm + để thêm hoặc AI sẽ tự lưu qua tool memory_save.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(memories, key = { it.id }) { fact ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        if (fact.scope == "shared") "Bộ nhớ chung" else "Agent: ${fact.scope}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(fact.content, style = MaterialTheme.typography.bodyMedium)
                                }
                                IconButton(onClick = { features.deleteMemory(fact.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Xóa")
                                }
                            }
                        }
                    }
                }

                2 -> {
                    items(skills, key = { it.id }) { skill ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(skill.name, fontWeight = FontWeight.SemiBold)
                                    if (skill.description.isNotBlank()) {
                                        Text(
                                            skill.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = skill.enabled,
                                    onCheckedChange = { enabled ->
                                        features.upsertSkill(skill.copy(enabled = enabled))
                                    }
                                )
                                IconButton(onClick = { features.deleteSkill(skill.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Xóa")
                                }
                            }
                        }
                    }
                }

                3 -> {
                    if (routines.isEmpty()) {
                        item {
                            Text(
                                "Chưa có routine định kỳ nào. Bấm + để tạo prompt chạy tự động hoặc chạy ngay 1 chạm.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(routines, key = { it.id }) { routine ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(routine.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Chu kỳ: ${routine.intervalMinutes} phút • ${routine.prompt.take(60)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onRunRoutineNow(routine) }) {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = "Chạy ngay",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Switch(
                                    checked = routine.enabled,
                                    onCheckedChange = { enabled ->
                                        features.upsertRoutine(routine.copy(enabled = enabled))
                                    }
                                )
                                IconButton(onClick = { features.deleteRoutine(routine.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Xóa")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        when (subTab) {
            0 -> AddTaskDialog(
                onDismiss = { showAddDialog = false },
                onSave = { title, notes ->
                    features.upsertTask(
                        TaskItem(
                            id = "task_${UUID.randomUUID().toString().take(8)}",
                            title = title,
                            status = "todo",
                            agentId = agents.firstOrNull()?.id,
                            notes = notes,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    showAddDialog = false
                }
            )
            1 -> AddMemoryDialog(
                onDismiss = { showAddDialog = false },
                onSave = { content ->
                    features.upsertMemory(
                        MemoryFact(
                            id = "mem_${UUID.randomUUID().toString().take(8)}",
                            scope = "shared",
                            content = content,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    showAddDialog = false
                }
            )
            2 -> AddSkillDialog(
                onDismiss = { showAddDialog = false },
                onSave = { name, desc, prompt ->
                    features.upsertSkill(
                        SkillItem(
                            id = "skill_${UUID.randomUUID().toString().take(8)}",
                            name = name,
                            description = desc,
                            promptTemplate = prompt,
                            enabled = true
                        )
                    )
                    showAddDialog = false
                }
            )
            3 -> AddRoutineDialog(
                onDismiss = { showAddDialog = false },
                onSave = { name, prompt, mins ->
                    val agentId = agents.firstOrNull()?.id ?: "agent-grok"
                    val threadId = threads.firstOrNull()?.id ?: "thread-grok"
                    features.upsertRoutine(
                        RoutineItem(
                            id = "routine_${UUID.randomUUID().toString().take(8)}",
                            name = name,
                            agentId = agentId,
                            threadId = threadId,
                            prompt = prompt,
                            intervalMinutes = mins,
                            enabled = true,
                            lastRunAt = 0L
                        )
                    )
                    showAddDialog = false
                }
            )
        }
    }
}

@Composable
private fun AddTaskDialog(onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo Task mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Tiêu đề") }, singleLine = true)
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Ghi chú") }, maxLines = 3)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (title.isNotBlank()) onSave(title.trim(), notes.trim()) }) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

@Composable
private fun AddMemoryDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var content by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thêm Memory dài hạn") },
        text = {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("Nội dung cần AI ghi nhớ") },
                minLines = 3,
                maxLines = 5
            )
        },
        confirmButton = {
            TextButton(onClick = { if (content.isNotBlank()) onSave(content.trim()) }) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

@Composable
private fun AddSkillDialog(onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo Skill mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên Skill") }, singleLine = true)
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Mô tả ngắn") }, singleLine = true)
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Hướng dẫn nạp cho AI") }, minLines = 3)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank() && prompt.isNotBlank()) onSave(name.trim(), desc.trim(), prompt.trim()) }) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

@Composable
private fun AddRoutineDialog(onDismiss: () -> Unit, onSave: (String, String, Int) -> Unit) {
    var name by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var mins by remember { mutableStateOf("60") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo Routine mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên Routine") }, singleLine = true)
                OutlinedTextField(value = mins, onValueChange = { mins = it }, label = { Text("Chu kỳ (phút)") }, singleLine = true)
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Prompt chạy định kỳ") }, minLines = 3)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank() && prompt.isNotBlank()) {
                    onSave(name.trim(), prompt.trim(), mins.toIntOrNull()?.coerceAtLeast(5) ?: 60)
                }
            }) { Text("Lưu") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}
