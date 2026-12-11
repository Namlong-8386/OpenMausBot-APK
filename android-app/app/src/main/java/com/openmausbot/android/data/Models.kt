package com.openmausbot.android.data

enum class ProviderType {
    GROK,
    OPENAI,
    ANTHROPIC,
    GEMINI,
    DEEPSEEK,
    OPENROUTER,
    OLLAMA,
    CUSTOM
}

enum class ShellMode {
    AUTO,
    ASK,
    OFF
}

data class ProviderConfig(
    val id: String,
    val type: ProviderType,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val defaultModel: String
)

data class AgentProfile(
    val id: String,
    val name: String,
    val role: String,
    val systemPrompt: String,
    val providerId: String,
    val model: String,
    val shellMode: ShellMode = ShellMode.ASK,
    val avatarColor: Long = 0xFF4F46E5
)

data class ChatThread(
    val id: String,
    val title: String,
    val isGroup: Boolean,
    val agentIds: List<String>,
    val updatedAt: Long
)

data class ToolCallRecord(
    val id: String,
    val name: String,
    val argsJson: String,
    val output: String? = null,
    val exitCode: Int? = null,
    val status: String = "pending"
)

data class AttachmentItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val localPath: String = "",
    val base64Data: String? = null,
    val textPreview: String? = null
) {
    val isImage: Boolean get() = mimeType.startsWith("image/", ignoreCase = true)
}

data class ChatMessage(
    val id: String,
    val threadId: String,
    val senderId: String,
    val senderName: String,
    val isUser: Boolean,
    val content: String,
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val timestamp: Long,
    val attachments: List<AttachmentItem> = emptyList()
)

data class PendingShellApproval(
    val id: String,
    val threadId: String,
    val agentName: String,
    val toolName: String,
    val command: String,
    val summary: String
)

data class StreamingMessageState(
    val threadId: String,
    val agentId: String,
    val agentName: String,
    val partialContent: String,
    val activeToolCalls: List<ToolCallRecord> = emptyList(),
    val isRunning: Boolean = false
)

data class MemoryFact(
    val id: String,
    val scope: String = "shared", // "shared" or agentId
    val content: String,
    val updatedAt: Long
)

data class TaskItem(
    val id: String,
    val title: String,
    val status: String = "queued", // "queued" | "in_progress" | "done"
    val agentId: String? = null,
    val notes: String = "",
    val updatedAt: Long
)

data class SkillItem(
    val id: String,
    val name: String,
    val description: String,
    val promptTemplate: String,
    val enabled: Boolean = true
)

data class RoutineItem(
    val id: String,
    val name: String,
    val agentId: String,
    val threadId: String,
    val prompt: String,
    val intervalMinutes: Int = 60,
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L
)

data class AlwaysAllowRule(
    val id: String,
    val commandPrefix: String,
    val createdAt: Long
)

data class UsageRecord(
    val id: String,
    val providerId: String,
    val model: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val timestamp: Long
)

data class UsageSummary(
    val totalRequests: Int,
    val totalPromptTokens: Int,
    val totalCompletionTokens: Int
)
