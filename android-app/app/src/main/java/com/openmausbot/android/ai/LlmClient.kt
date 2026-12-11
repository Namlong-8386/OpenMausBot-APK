package com.openmausbot.android.ai

import com.openmausbot.android.data.AttachmentItem
import com.openmausbot.android.data.ProviderConfig
import com.openmausbot.android.data.ProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit

data class LlmToolDef(
    val name: String,
    val description: String,
    val parametersSchema: JSONObject
)

data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class LlmMessage(
    val role: String, // "system" | "user" | "assistant" | "tool"
    val content: String = "",
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<LlmToolCall> = emptyList(),
    val attachments: List<AttachmentItem> = emptyList()
)

data class LlmResponse(
    val content: String,
    val toolCalls: List<LlmToolCall>,
    val finishReason: String? = null
)

class LlmException(message: String, val statusCode: Int? = null) : Exception(message)

class LlmClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun streamChat(
        provider: ProviderConfig,
        model: String,
        messages: List<LlmMessage>,
        tools: List<LlmToolDef> = emptyList(),
        onDelta: (String) -> Unit = {}
    ): LlmResponse = withContext(Dispatchers.IO) {
        val resolvedModel = model.ifBlank { provider.defaultModel }
        if (provider.type != ProviderType.OLLAMA && provider.type != ProviderType.CUSTOM && provider.apiKey.isBlank()) {
            throw LlmException("Chưa nhập API Key cho ${provider.name}. Hãy vào tab Cài đặt để thêm API Key.")
        }

        when (provider.type) {
            ProviderType.ANTHROPIC -> streamAnthropic(provider, resolvedModel, messages, tools, onDelta)
            else -> streamOpenAiCompatible(provider, resolvedModel, messages, tools, onDelta)
        }
    }

    private suspend fun streamOpenAiCompatible(
        provider: ProviderConfig,
        model: String,
        messages: List<LlmMessage>,
        tools: List<LlmToolDef>,
        onDelta: (String) -> Unit
    ): LlmResponse {
        val url = provider.baseUrl.trimEnd('/') + "/chat/completions"

        val msgArray = JSONArray()
        for (m in messages) {
            val obj = JSONObject().apply {
                put("role", m.role)
                if (m.role == "tool") {
                    put("tool_call_id", m.toolCallId ?: "")
                    put("content", m.content)
                } else {
                    if (m.role == "user" && m.attachments.isNotEmpty()) {
                        val parts = JSONArray()
                        val fullText = buildString {
                            append(m.content)
                            m.attachments.filter { !it.isImage && !it.textPreview.isNullOrBlank() }.forEach { att ->
                                append("\n\n--- File đính kèm: ${att.name} ---\n")
                                append(att.textPreview!!.take(12_000))
                            }
                        }
                        if (fullText.isNotEmpty()) {
                            parts.put(JSONObject().put("type", "text").put("text", fullText))
                        }
                        m.attachments.filter { it.isImage && !it.base64Data.isNullOrBlank() }.forEach { img ->
                            parts.put(
                                JSONObject().put("type", "image_url").put(
                                    "image_url",
                                    JSONObject().put("url", "data:${img.mimeType};base64,${img.base64Data}")
                                )
                            )
                        }
                        put("content", parts)
                    } else if (m.content.isNotEmpty() || m.toolCalls.isEmpty()) {
                        put("content", m.content)
                    } else {
                        put("content", JSONObject.NULL)
                    }
                    if (!m.name.isNullOrBlank() && m.role == "user") {
                        // Keep message cleanly formatted without non-standard characters in name
                        val safeName = m.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(48)
                        if (safeName.isNotEmpty()) put("name", safeName)
                    }
                    if (m.role == "assistant" && m.toolCalls.isNotEmpty()) {
                        val tcArr = JSONArray()
                        for (tc in m.toolCalls) {
                            tcArr.put(
                                JSONObject().apply {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put(
                                        "function",
                                        JSONObject().apply {
                                            put("name", tc.name)
                                            put("arguments", tc.argumentsJson.ifBlank { "{}" })
                                        }
                                    )
                                }
                            )
                        }
                        put("tool_calls", tcArr)
                    }
                }
            }
            msgArray.put(obj)
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", msgArray)
            put("stream", true)
            if (tools.isNotEmpty()) {
                val toolsArr = JSONArray()
                for (t in tools) {
                    toolsArr.put(
                        JSONObject().apply {
                            put("type", "function")
                            put(
                                "function",
                                JSONObject().apply {
                                    put("name", t.name)
                                    put("description", t.description)
                                    put("parameters", t.parametersSchema)
                                }
                            )
                        }
                    )
                }
                put("tools", toolsArr)
                put("tool_choice", "auto")
            }
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")

        if (provider.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }
        if (provider.type == ProviderType.OPENROUTER) {
            reqBuilder.header("HTTP-Referer", "https://github.com/Namlong-8386/OpenMausBot-APK")
            reqBuilder.header("X-Title", "OpenMausBot Android")
        }

        val call = httpClient.newCall(reqBuilder.build())
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errText = resp.body?.string()?.take(600).orEmpty()
                    throw LlmException(
                        "Lỗi API ${provider.name} (HTTP ${resp.code}): ${extractErrorMessage(errText)}",
                        resp.code
                    )
                }

                val contentType = resp.header("Content-Type").orEmpty()
                val body = resp.body ?: throw LlmException("Phản hồi rỗng từ ${provider.name}")

                // Non-streaming JSON fallback if server ignored stream=true
                if (contentType.contains("application/json", ignoreCase = true)) {
                    return parseOpenAiNonStream(body.string(), onDelta)
                }

                val textBuilder = StringBuilder()
                val toolAccum = linkedMapOf<Int, MutableToolCall>()
                var finishReason: String? = null

                BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") break

                        val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        val choices = chunk.optJSONArray("choices") ?: continue
                        if (choices.length() == 0) continue
                        val choice = choices.optJSONObject(0) ?: continue

                        if (!choice.isNull("finish_reason")) {
                            finishReason = choice.optString("finish_reason", finishReason)
                        }

                        val delta = choice.optJSONObject("delta") ?: continue
                        if (delta.has("content") && !delta.isNull("content")) {
                            val token = delta.optString("content", "")
                            if (token.isNotEmpty()) {
                                textBuilder.append(token)
                                onDelta(token)
                            }
                        }

                        val tcArr = delta.optJSONArray("tool_calls")
                        if (tcArr != null) {
                            for (i in 0 until tcArr.length()) {
                                val tcObj = tcArr.optJSONObject(i) ?: continue
                                val idx = tcObj.optInt("index", i)
                                val entry = toolAccum.getOrPut(idx) { MutableToolCall() }
                                val id = tcObj.optString("id", "")
                                if (id.isNotEmpty()) entry.id = id
                                val fn = tcObj.optJSONObject("function")
                                if (fn != null) {
                                    val name = fn.optString("name", "")
                                    if (name.isNotEmpty()) entry.name.append(name)
                                    val args = fn.optString("arguments", "")
                                    if (args.isNotEmpty()) entry.args.append(args)
                                }
                            }
                        }
                    }
                }

                val finalTools = toolAccum.entries
                    .sortedBy { it.key }
                    .mapNotNull { (_, tc) ->
                        val fnName = tc.name.toString().trim()
                        if (fnName.isEmpty()) null
                        else LlmToolCall(
                            id = tc.id.ifBlank { "call_${UUID.randomUUID().toString().take(8)}" },
                            name = fnName,
                            argumentsJson = tc.args.toString().ifBlank { "{}" }
                        )
                    }

                return LlmResponse(
                    content = textBuilder.toString(),
                    toolCalls = finalTools,
                    finishReason = finishReason
                )
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        }
    }

    private fun parseOpenAiNonStream(raw: String, onDelta: (String) -> Unit): LlmResponse {
        val json = JSONObject(raw)
        val choice = json.optJSONArray("choices")?.optJSONObject(0)
            ?: return LlmResponse("", emptyList())
        val msg = choice.optJSONObject("message") ?: return LlmResponse("", emptyList())
        val text = if (!msg.isNull("content")) msg.optString("content", "") else ""
        if (text.isNotEmpty()) onDelta(text)

        val tools = mutableListOf<LlmToolCall>()
        val tcArr = msg.optJSONArray("tool_calls")
        if (tcArr != null) {
            for (i in 0 until tcArr.length()) {
                val tc = tcArr.optJSONObject(i) ?: continue
                val fn = tc.optJSONObject("function") ?: continue
                tools += LlmToolCall(
                    id = tc.optString("id", "call_${UUID.randomUUID().toString().take(8)}"),
                    name = fn.optString("name", ""),
                    argumentsJson = fn.optString("arguments", "{}")
                )
            }
        }
        return LlmResponse(
            content = text,
            toolCalls = tools,
            finishReason = choice.optString("finish_reason", "")
        )
    }

    private suspend fun streamAnthropic(
        provider: ProviderConfig,
        model: String,
        messages: List<LlmMessage>,
        tools: List<LlmToolDef>,
        onDelta: (String) -> Unit
    ): LlmResponse {
        val url = provider.baseUrl.trimEnd('/') + "/messages"

        val systemParts = mutableListOf<String>()
        val anthropicMessages = JSONArray()

        for (m in messages) {
            when (m.role) {
                "system" -> if (m.content.isNotBlank()) systemParts += m.content
                "user" -> {
                    if (m.attachments.isNotEmpty()) {
                        val blocks = JSONArray()
                        m.attachments.filter { it.isImage && !it.base64Data.isNullOrBlank() }.forEach { img ->
                            blocks.put(JSONObject().apply {
                                put("type", "image")
                                put("source", JSONObject().apply {
                                    put("type", "base64")
                                    put("media_type", img.mimeType)
                                    put("data", img.base64Data)
                                })
                            })
                        }
                        val fullText = buildString {
                            append(m.content)
                            m.attachments.filter { !it.isImage && !it.textPreview.isNullOrBlank() }.forEach { att ->
                                append("\n\n--- File đính kèm: ${att.name} ---\n")
                                append(att.textPreview!!.take(12_000))
                            }
                        }
                        if (fullText.isNotEmpty()) {
                            blocks.put(JSONObject().put("type", "text").put("text", fullText))
                        }
                        anthropicMessages.put(JSONObject().put("role", "user").put("content", blocks))
                    } else {
                        anthropicMessages.put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", m.content)
                            }
                        )
                    }
                }
                "assistant" -> {
                    val blocks = JSONArray()
                    if (m.content.isNotEmpty()) {
                        blocks.put(JSONObject().apply {
                            put("type", "text")
                            put("text", m.content)
                        })
                    }
                    for (tc in m.toolCalls) {
                        val inputObj = runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject())
                        blocks.put(JSONObject().apply {
                            put("type", "tool_use")
                            put("id", tc.id)
                            put("name", tc.name)
                            put("input", inputObj)
                        })
                    }
                    if (blocks.length() > 0) {
                        anthropicMessages.put(JSONObject().apply {
                            put("role", "assistant")
                            put("content", blocks)
                        })
                    }
                }
                "tool" -> {
                    val toolBlock = JSONObject().apply {
                        put("type", "tool_result")
                        put("tool_use_id", m.toolCallId ?: "")
                        put("content", m.content)
                    }
                    // Merge consecutive tool_result blocks into a single user message per Anthropic spec
                    val lastIdx = anthropicMessages.length() - 1
                    val lastMsg = if (lastIdx >= 0) anthropicMessages.optJSONObject(lastIdx) else null
                    val lastContent = lastMsg?.optJSONArray("content")
                    if (lastMsg != null && lastMsg.optString("role") == "user" && lastContent != null) {
                        lastContent.put(toolBlock)
                    } else {
                        anthropicMessages.put(JSONObject().apply {
                            put("role", "user")
                            put("content", JSONArray().apply { put(toolBlock) })
                        })
                    }
                }
            }
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 4096)
            put("stream", true)
            if (systemParts.isNotEmpty()) {
                put("system", systemParts.joinToString("\n\n"))
            }
            put("messages", anthropicMessages)
            if (tools.isNotEmpty()) {
                val toolsArr = JSONArray()
                for (t in tools) {
                    toolsArr.put(JSONObject().apply {
                        put("name", t.name)
                        put("description", t.description)
                        put("input_schema", t.parametersSchema)
                    })
                }
                put("tools", toolsArr)
            }
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("x-api-key", provider.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .build()

        val call = httpClient.newCall(req)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errText = resp.body?.string()?.take(600).orEmpty()
                    throw LlmException(
                        "Lỗi Anthropic API (HTTP ${resp.code}): ${extractErrorMessage(errText)}",
                        resp.code
                    )
                }

                val body = resp.body ?: throw LlmException("Phản hồi rỗng từ Anthropic")
                val textBuilder = StringBuilder()
                val toolAccum = linkedMapOf<Int, MutableToolCall>()
                var finishReason: String? = null

                BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty()) continue

                        val evt = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        when (evt.optString("type")) {
                            "content_block_start" -> {
                                val idx = evt.optInt("index", 0)
                                val block = evt.optJSONObject("content_block") ?: continue
                                if (block.optString("type") == "tool_use") {
                                    val tc = MutableToolCall(id = block.optString("id", ""))
                                    tc.name.append(block.optString("name", ""))
                                    toolAccum[idx] = tc
                                }
                            }
                            "content_block_delta" -> {
                                val idx = evt.optInt("index", 0)
                                val delta = evt.optJSONObject("delta") ?: continue
                                when (delta.optString("type")) {
                                    "text_delta" -> {
                                        val token = delta.optString("text", "")
                                        if (token.isNotEmpty()) {
                                            textBuilder.append(token)
                                            onDelta(token)
                                        }
                                    }
                                    "input_json_delta" -> {
                                        val partial = delta.optString("partial_json", "")
                                        if (partial.isNotEmpty()) {
                                            toolAccum[idx]?.args?.append(partial)
                                        }
                                    }
                                }
                            }
                            "message_delta" -> {
                                val delta = evt.optJSONObject("delta")
                                if (delta != null && !delta.isNull("stop_reason")) {
                                    finishReason = delta.optString("stop_reason", finishReason)
                                }
                            }
                            "error" -> {
                                val errObj = evt.optJSONObject("error")
                                throw LlmException(errObj?.optString("message") ?: "Lỗi stream từ Anthropic")
                            }
                        }
                    }
                }

                val finalTools = toolAccum.entries
                    .sortedBy { it.key }
                    .mapNotNull { (_, tc) ->
                        val fnName = tc.name.toString().trim()
                        if (fnName.isEmpty()) null
                        else LlmToolCall(
                            id = tc.id.ifBlank { "toolu_${UUID.randomUUID().toString().take(8)}" },
                            name = fnName,
                            argumentsJson = tc.args.toString().ifBlank { "{}" }
                        )
                    }

                return LlmResponse(
                    content = textBuilder.toString(),
                    toolCalls = finalTools,
                    finishReason = finishReason
                )
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        }
    }


    suspend fun fetchUrl(url: String, maxChars: Int = 10_000): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url.trim())
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) OpenMausBot/2.1")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw LlmException("HTTP ${resp.code} khi tải $url", resp.code)
            }
            val raw = resp.body?.string().orEmpty()
            val cleaned = raw
                .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
                .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
                .replace(Regex("(?is)<[^>]+>"), " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace(Regex("[ \\t\\r]+"), " ")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
            cleaned.take(maxChars)
        }
    }

    suspend fun searchWeb(query: String, maxResults: Int = 5): String = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val url = "https://html.duckduckgo.com/html/?q=$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) OpenMausBot/2.1")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw LlmException("HTTP ${resp.code} khi tìm kiếm web", resp.code)
            }
            val html = resp.body?.string().orEmpty()
            val linkRegex = Regex("(?is)<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>")
            val snippetRegex = Regex("(?is)<a[^>]*class=\"result__snippet\"[^>]*>(.*?)</a>")
            val links = linkRegex.findAll(html).toList()
            val snippets = snippetRegex.findAll(html).toList()
            if (links.isEmpty()) return@withContext "Không tìm thấy kết quả cho: $query"
            buildString {
                val count = minOf(maxResults, links.size)
                for (i in 0 until count) {
                    val href = links[i].groupValues[1]
                    val title = links[i].groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                    val snippet = snippets.getOrNull(i)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
                    append("${i + 1}. $title\n   URL: $href\n")
                    if (snippet.isNotEmpty()) append("   $snippet\n")
                }
            }.trim()
        }
    }

    private fun extractErrorMessage(raw: String): String {
        if (raw.isBlank()) return "Không có chi tiết lỗi."
        return runCatching {
            val obj = JSONObject(raw)
            val err = obj.opt("error")
            when (err) {
                is JSONObject -> err.optString("message", raw.take(240))
                is String -> err
                else -> obj.optString("message", raw.take(240))
            }
        }.getOrDefault(raw.take(240))
    }

    private class MutableToolCall(
        var id: String = "",
        val name: StringBuilder = StringBuilder(),
        val args: StringBuilder = StringBuilder()
    )
}
