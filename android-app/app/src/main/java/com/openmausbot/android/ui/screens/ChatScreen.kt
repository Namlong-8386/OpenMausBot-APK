package com.openmausbot.android.ui.screens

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openmausbot.android.data.ChatMessage
import com.openmausbot.android.data.ChatThread
import com.openmausbot.android.data.PendingShellApproval
import com.openmausbot.android.data.SkillItem
import com.openmausbot.android.data.StreamingMessageState
import com.openmausbot.android.ui.components.MessageMarkdown
import com.openmausbot.android.ui.components.ShellApprovalBanner
import com.openmausbot.android.ui.components.ToolCallCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    thread: ChatThread?,
    messages: List<ChatMessage>,
    streaming: StreamingMessageState?,
    pendingApproval: PendingShellApproval?,
    skills: List<SkillItem> = emptyList(),
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onApproveShell: () -> Unit,
    onDenyShell: () -> Unit,
    onAlwaysAllowShell: ((PendingShellApproval) -> Unit)? = null,
    onCreateNewThread: (() -> Unit)? = null,
    onClearMessages: () -> Unit,
    onOpenTerminal: () -> Unit,
    onBackToAgents: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val isStreamingHere = streaming != null && thread != null && streaming.threadId == thread.id && streaming.isRunning

    LaunchedEffect(messages.size, streaming?.partialContent?.length) {
        val total = messages.size + if (isStreamingHere) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    val slashQuery = if (inputText.startsWith("/") && !inputText.contains(" ")) {
        inputText.removePrefix("/").lowercase()
    } else null

    val matchingSkills = remember(skills, slashQuery) {
        if (slashQuery == null) emptyList()
        else skills.filter {
            it.enabled && (it.id.lowercase().contains(slashQuery) || it.name.lowercase().contains(slashQuery))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(modifier = Modifier.clickable { onBackToAgents() }) {
                        Text(
                            text = thread?.title ?: "Chọn Agent để bắt đầu",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        if (thread != null) {
                            Text(
                                text = if (thread.isGroup) "Phòng nhóm (${thread.agentIds.size} AI)" else "Chat 1:1 Native",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (onCreateNewThread != null && thread != null) {
                        IconButton(onClick = onCreateNewThread) {
                            Icon(Icons.Default.AddComment, contentDescription = "Tạo luồng chat mới")
                        }
                    }
                    IconButton(onClick = onOpenTerminal) {
                        Icon(Icons.Default.Terminal, contentDescription = "Mở Terminal")
                    }
                    if (thread != null && messages.isNotEmpty()) {
                        IconButton(onClick = onClearMessages) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Xóa lịch sử")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (isStreamingHere) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (thread == null) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Vào tab Agents để chọn AI hoặc tạo Phòng nhóm mới.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (messages.isEmpty() && !isStreamingHere) {
                        item {
                            Text(
                                "Bắt đầu trò chuyện với ${thread.title}. Gõ / để gọi nhanh Skill hoặc @TênAgent trong phòng nhóm.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }

                    items(messages, key = { it.id }) { msg ->
                        ChatBubble(message = msg)
                    }

                    if (isStreamingHere && streaming != null) {
                        item(key = "streaming_bubble") {
                            StreamingBubble(state = streaming)
                        }
                    }
                }
            }

            if (pendingApproval != null) {
                ShellApprovalBanner(
                    approval = pendingApproval,
                    onApprove = onApproveShell,
                    onDeny = onDenyShell,
                    onAlwaysAllow = onAlwaysAllowShell?.let { cb -> { cb(pendingApproval) } },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            if (matchingSkills.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matchingSkills.forEach { sk ->
                        AssistChip(
                            onClick = { inputText = "/${sk.id} " },
                            label = { Text("/${sk.id}") }
                        )
                    }
                }
            }

            Surface(tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text("Nhắn tin hoặc gõ /skill...") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(22.dp),
                        maxLines = 5
                    )
                    Spacer(Modifier.width(8.dp))
                    if (isStreamingHere) {
                        FilledIconButton(
                            onClick = onStopGeneration,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Dừng")
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                val text = inputText.trim()
                                if (text.isNotEmpty() && thread != null) {
                                    inputText = ""
                                    onSendMessage(text)
                                }
                            },
                            enabled = thread != null && inputText.isNotBlank()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gửi")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val isUser = message.isUser
    val textColor = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Text(
            text = message.senderName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (isUser) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
                .padding(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (message.content.isNotBlank()) {
                    MessageMarkdown(content = message.content, textColor = textColor)
                }
                message.toolCalls.forEach { tc ->
                    ToolCallCard(record = tc)
                }
            }
        }
    }
}

@Composable
private fun StreamingBubble(state: StreamingMessageState) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = "${state.agentName} • đang trả lời...",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.partialContent.isNotBlank()) {
                    MessageMarkdown(
                        content = state.partialContent,
                        textColor = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Text(
                        "Đang suy nghĩ...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                state.activeToolCalls.forEach { tc ->
                    ToolCallCard(record = tc)
                }
            }
        }
    }
}
