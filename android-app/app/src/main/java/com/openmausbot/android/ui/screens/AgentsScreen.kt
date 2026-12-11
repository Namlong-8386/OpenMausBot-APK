package com.openmausbot.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openmausbot.android.data.AgentProfile
import com.openmausbot.android.data.ChatThread
import com.openmausbot.android.data.ProviderConfig
import com.openmausbot.android.data.ShellMode
import com.openmausbot.android.ui.theme.MausAmber
import com.openmausbot.android.ui.theme.MausEmerald
import com.openmausbot.android.ui.theme.MausMutedDark
import java.util.UUID

private val AvatarPalette = listOf(
    0xFF4F46E5L, 0xFF0EA5E9L, 0xFF10B981L, 0xFFF59E0BL, 0xFFEF4444L, 0xFF8B5CF6L
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentsScreen(
    agents: List<AgentProfile>,
    threads: List<ChatThread>,
    providers: List<ProviderConfig>,
    onOpenThread: (ChatThread) -> Unit,
    onStartDirectChat: (AgentProfile) -> Unit,
    onSaveAgent: (AgentProfile) -> Unit,
    onDeleteAgent: (String) -> Unit,
    onCreateGroupRoom: (title: String, agentIds: List<String>) -> Unit,
    onDeleteThread: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingAgent by remember { mutableStateOf<AgentProfile?>(null) }
    var showCreateAgent by remember { mutableStateOf(false) }
    var showCreateGroup by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("OpenMausBot", fontWeight = FontWeight.Bold) },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            actions = {
                IconButton(onClick = { showCreateGroup = true }) {
                    Icon(Icons.Default.GroupAdd, contentDescription = "Tạo phòng nhóm")
                }
                IconButton(onClick = {
                    editingAgent = null
                    showCreateAgent = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Tạo Agent mới")
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (threads.isNotEmpty()) {
                item {
                    Text(
                        text = "Phòng chat & Hội thoại gần đây",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(threads, key = { it.id }) { thread ->
                    ThreadRowCard(
                        thread = thread,
                        agents = agents,
                        onClick = { onOpenThread(thread) },
                        onDelete = { onDeleteThread(thread.id) }
                    )
                }
                item { Spacer(Modifier.height(6.dp)) }
            }

            item {
                Text(
                    text = "Đội ngũ AI Agents (${agents.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            items(agents, key = { it.id }) { agent ->
                AgentRowCard(
                    agent = agent,
                    providerName = providers.firstOrNull { it.id == agent.providerId }?.name ?: agent.providerId,
                    onChat = { onStartDirectChat(agent) },
                    onEdit = {
                        editingAgent = agent
                        showCreateAgent = true
                    },
                    onDelete = { onDeleteAgent(agent.id) }
                )
            }
        }
    }

    if (showCreateAgent) {
        AgentEditorDialog(
            initial = editingAgent,
            providers = providers,
            onDismiss = { showCreateAgent = false },
            onSave = { saved ->
                onSaveAgent(saved)
                showCreateAgent = false
            }
        )
    }

    if (showCreateGroup) {
        CreateGroupRoomDialog(
            agents = agents,
            onDismiss = { showCreateGroup = false },
            onCreate = { title, ids ->
                onCreateGroupRoom(title, ids)
                showCreateGroup = false
            }
        )
    }
}

@Composable
private fun ThreadRowCard(
    thread: ChatThread,
    agents: List<AgentProfile>,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val memberNames = thread.agentIds.mapNotNull { id -> agents.firstOrNull { it.id == id }?.name }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (thread.isGroup) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.secondaryContainer
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (thread.isGroup) Icons.Default.Groups else Icons.Default.ChatBubbleOutline,
                    contentDescription = null,
                    tint = if (thread.isGroup) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = thread.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (memberNames.isEmpty()) "Không có thành viên" else memberNames.joinToString(", "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = "Xóa hội thoại",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AgentRowCard(
    agent: AgentProfile,
    providerName: String,
    onChat: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val shellColor = when (agent.shellMode) {
        ShellMode.AUTO -> MausEmerald
        ShellMode.ASK -> MausAmber
        ShellMode.OFF -> MausMutedDark
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onChat),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color(agent.avatarColor)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = agent.name.take(2).uppercase(),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = agent.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${agent.role} • $providerName (${agent.model})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = shellColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Shell: ${agent.shellMode.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = shellColor
                    )
                }
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = "Sửa Agent")
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.DeleteOutline,
                    contentDescription = "Xóa Agent",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AgentEditorDialog(
    initial: AgentProfile?,
    providers: List<ProviderConfig>,
    onDismiss: () -> Unit,
    onSave: (AgentProfile) -> Unit
) {
    val defaultProvider = providers.firstOrNull()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var role by remember { mutableStateOf(initial?.role ?: "Trợ lý AI & Shell") }
    var systemPrompt by remember {
        mutableStateOf(
            initial?.systemPrompt
                ?: "Bạn là AI Agent chạy trực tiếp trên Android. Bạn có thể dùng công cụ shell_exec để chạy lệnh Linux/Termux khi cần."
        )
    }
    var providerId by remember { mutableStateOf(initial?.providerId ?: defaultProvider?.id ?: "grok") }
    var model by remember { mutableStateOf(initial?.model ?: defaultProvider?.defaultModel ?: "grok-3-mini") }
    var shellMode by remember { mutableStateOf(initial?.shellMode ?: ShellMode.ASK) }
    var avatarColor by remember { mutableLongStateOf(initial?.avatarColor ?: AvatarPalette.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Tạo AI Agent mới" else "Chỉnh sửa Agent") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tên Agent") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    label = { Text("Vai trò") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Nhà cung cấp LLM", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    providers.take(4).forEach { p ->
                        FilterChip(
                            selected = providerId == p.id,
                            onClick = {
                                providerId = p.id
                                if (initial == null) model = p.defaultModel
                            },
                            label = { Text(p.name.take(10), maxLines = 1) }
                        )
                    }
                }
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Quyền chạy lệnh Shell", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShellMode.entries.forEach { mode ->
                        FilterChip(
                            selected = shellMode == mode,
                            onClick = { shellMode = mode },
                            label = { Text(mode.name) }
                        )
                    }
                }
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("System Prompt") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AvatarPalette.forEach { c ->
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .clickable { avatarColor = c }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isNotEmpty()) {
                        onSave(
                            AgentProfile(
                                id = initial?.id ?: "agent_${UUID.randomUUID().toString().take(8)}",
                                name = trimmed,
                                role = role.trim().ifEmpty { "AI Agent" },
                                systemPrompt = systemPrompt.trim(),
                                providerId = providerId,
                                model = model.trim().ifEmpty { "grok-3-mini" },
                                shellMode = shellMode,
                                avatarColor = avatarColor
                            )
                        )
                    }
                }
            ) { Text("Lưu") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}

@Composable
private fun CreateGroupRoomDialog(
    agents: List<AgentProfile>,
    onDismiss: () -> Unit,
    onCreate: (title: String, agentIds: List<String>) -> Unit
) {
    var title by remember { mutableStateOf("Phòng nhóm AI") }
    val selected = remember { mutableStateListOf<String>().apply { addAll(agents.map { it.id }) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tạo Phòng Chat Nhóm") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Tên phòng") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Chọn các AI tham gia:", style = MaterialTheme.typography.labelMedium)
                agents.forEach { agent ->
                    val checked = selected.contains(agent.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (checked) selected.remove(agent.id) else selected.add(agent.id)
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                if (it) {
                                    if (!selected.contains(agent.id)) selected.add(agent.id)
                                } else {
                                    selected.remove(agent.id)
                                }
                            }
                        )
                        Text("${agent.name} (${agent.role})")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (title.isNotBlank() && selected.isNotEmpty()) {
                        onCreate(title.trim(), selected.toList())
                    }
                }
            ) { Text("Tạo phòng") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
