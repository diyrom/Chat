package com.example.data.remote

import com.example.data.local.AttachmentHelper
import com.example.data.local.MessageEntity
import com.example.data.model.ApiProtocol
import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import com.example.data.model.ProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

sealed class StreamEvent {
    data class Delta(val text: String) : StreamEvent()
    data class Reasoning(val text: String) : StreamEvent()
    data class Done(val tokenHint: String = "") : StreamEvent()
    data class Error(val message: String) : StreamEvent()
}

data class ConnectionTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val discoveredModels: List<String> = emptyList()
)

object AiApiClient {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    fun streamChat(
        provider: ProviderConfig,
        model: String,
        history: List<MessageEntity>,
        systemPrompt: String,
        streamEnabled: Boolean
    ): Flow<StreamEvent> = flow {
        if (!UrlResolver.isValidHttpUrl(provider.baseUrl)) {
            emit(StreamEvent.Error("API 地址格式无效，请以 https:// 或 http:// 开头"))
            return@flow
        }
        val activeModel = model.trim().ifEmpty { provider.defaultModel.trim() }
        if (activeModel.isEmpty()) {
            emit(StreamEvent.Error("请先设置或选择一个模型 ID"))
            return@flow
        }
        try {
            when (provider.protocol) {
                ApiProtocol.OPENAI_COMPATIBLE ->
                    streamOpenAi(provider, activeModel, history, systemPrompt, streamEnabled) { emit(it) }
                ApiProtocol.GEMINI_NATIVE ->
                    streamGemini(provider, activeModel, history, systemPrompt, streamEnabled) { emit(it) }
                ApiProtocol.ANTHROPIC_NATIVE ->
                    streamAnthropic(provider, activeModel, history, systemPrompt, streamEnabled) { emit(it) }
            }
        } catch (e: UnknownHostException) {
            emit(StreamEvent.Error("无法解析域名，请检查 API 地址与网络连接"))
        } catch (e: SocketTimeoutException) {
            emit(StreamEvent.Error("请求超时，请检查网络或切换更快的模型"))
        } catch (e: SSLException) {
            emit(StreamEvent.Error("SSL 证书校验失败，请检查接口地址"))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emit(StreamEvent.Error(e.message ?: "请求异常，请稍后重试"))
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun streamOpenAi(
        provider: ProviderConfig,
        model: String,
        history: List<MessageEntity>,
        systemPrompt: String,
        streamEnabled: Boolean,
        emit: suspend (StreamEvent) -> Unit
    ) {
        val url = UrlResolver.openAiChatUrl(provider.baseUrl)
        val messagesArr = JSONArray()
        val effectiveSystem = provider.systemPrompt.ifBlank { systemPrompt }.trim()
        if (effectiveSystem.isNotEmpty()) {
            messagesArr.put(JSONObject().apply {
                put("role", "system")
                put("content", effectiveSystem)
            })
        }

        history.filter { !it.isError && it.role in setOf("user", "assistant") }.forEach { msg ->
            val attachments = ChatAttachment.listFromJson(msg.attachmentsJson)
            val hasImages = attachments.any { it.type == AttachmentType.IMAGE }
            if (msg.role == "user" && attachments.isNotEmpty()) {
                val textWithFiles = buildTextWithFileContents(msg.content, attachments)
                if (hasImages) {
                    val contentArr = JSONArray()
                    if (textWithFiles.isNotBlank()) {
                        contentArr.put(JSONObject().apply {
                            put("type", "text")
                            put("text", textWithFiles)
                        })
                    }
                    attachments.filter { it.type == AttachmentType.IMAGE }.forEach { att ->
                        val b64 = AttachmentHelper.readFileAsBase64(att.localPath)
                        if (b64 != null) {
                            contentArr.put(JSONObject().apply {
                                put("type", "image_url")
                                put("image_url", JSONObject().apply {
                                    put("url", "data:${att.mimeType};base64,$b64")
                                })
                            })
                        }
                    }
                    messagesArr.put(JSONObject().apply {
                        put("role", "user")
                        put("content", contentArr)
                    })
                } else {
                    messagesArr.put(JSONObject().apply {
                        put("role", "user")
                        put("content", textWithFiles)
                    })
                }
            } else {
                messagesArr.put(JSONObject().apply {
                    put("role", msg.role)
                    put("content", msg.content)
                })
            }
        }

        val bodyJson = JSONObject().apply {
            put("model", model)
            put("messages", messagesArr)
            put("stream", streamEnabled)
            if (!model.startsWith("o1") && !model.startsWith("o3") && !model.startsWith("o4")) {
                put("temperature", provider.temperature.toDouble())
            }
            if (provider.maxTokens > 0) {
                put("max_tokens", provider.maxTokens)
            }
            if (streamEnabled) {
                put("stream_options", JSONObject().put("include_usage", true))
            }
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", if (streamEnabled) "text/event-stream" else "application/json")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA))

        if (provider.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                emit(StreamEvent.Error(formatHttpError(resp.code, errBody)))
                return
            }
            val body = resp.body ?: run {
                emit(StreamEvent.Error("服务端返回空响应"))
                return
            }
            val contentType = resp.header("Content-Type").orEmpty()
            if (!streamEnabled || contentType.contains("application/json", ignoreCase = true)) {
                val json = JSONObject(body.string())
                val choice = json.optJSONArray("choices")?.optJSONObject(0)
                val msgObj = choice?.optJSONObject("message")
                val reasoning = msgObj?.optString("reasoning_content").orEmpty()
                val text = msgObj?.optString("content").orEmpty()
                if (reasoning.isNotEmpty()) emit(StreamEvent.Reasoning(reasoning))
                if (text.isNotEmpty()) emit(StreamEvent.Delta(text))
                val usage = json.optJSONObject("usage")
                val tokenHint = usage?.let {
                    val total = it.optInt("total_tokens", 0)
                    if (total > 0) "$total tok" else ""
                }.orEmpty()
                emit(StreamEvent.Done(tokenHint))
                return
            }

            var tokenHint = ""
            val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
            reader.useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val err = chunk.optJSONObject("error")
                    if (err != null) {
                        emit(StreamEvent.Error(err.optString("message", data)))
                        return
                    }
                    val usage = chunk.optJSONObject("usage")
                    if (usage != null) {
                        val total = usage.optInt("total_tokens", 0)
                        if (total > 0) tokenHint = "$total tok"
                    }
                    val delta = chunk.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                        ?: continue
                    val reasoning = delta.optString("reasoning_content")
                    if (reasoning.isNotEmpty() && reasoning != "null") {
                        emit(StreamEvent.Reasoning(reasoning))
                    }
                    val content = delta.optString("content")
                    if (content.isNotEmpty() && content != "null") {
                        emit(StreamEvent.Delta(content))
                    }
                }
            }
            emit(StreamEvent.Done(tokenHint))
        }
    }

    private suspend fun streamGemini(
        provider: ProviderConfig,
        model: String,
        history: List<MessageEntity>,
        systemPrompt: String,
        streamEnabled: Boolean,
        emit: suspend (StreamEvent) -> Unit
    ) {
        val url = UrlResolver.geminiChatUrl(provider.baseUrl, model, streamEnabled)
        val contentsArr = JSONArray()
        history.filter { !it.isError && it.role in setOf("user", "assistant") }.forEach { msg ->
            val partsArr = JSONArray()
            val attachments = ChatAttachment.listFromJson(msg.attachmentsJson)
            val textContent = if (msg.role == "user") {
                buildTextWithFileContents(msg.content, attachments.filter { it.mimeType != "application/pdf" })
            } else msg.content

            if (textContent.isNotBlank()) {
                partsArr.put(JSONObject().put("text", textContent))
            }
            if (msg.role == "user") {
                attachments.forEach { att ->
                    if (att.type == AttachmentType.IMAGE || att.mimeType == "application/pdf") {
                        val b64 = AttachmentHelper.readFileAsBase64(att.localPath)
                        if (b64 != null) {
                            partsArr.put(JSONObject().put("inlineData", JSONObject().apply {
                                put("mimeType", att.mimeType)
                                put("data", b64)
                            }))
                        }
                    }
                }
            }
            if (partsArr.length() > 0) {
                contentsArr.put(JSONObject().apply {
                    put("role", if (msg.role == "assistant") "model" else "user")
                    put("parts", partsArr)
                })
            }
        }

        val bodyJson = JSONObject().apply {
            put("contents", contentsArr)
            val effectiveSystem = provider.systemPrompt.ifBlank { systemPrompt }.trim()
            if (effectiveSystem.isNotEmpty()) {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", effectiveSystem))))
            }
            put("generationConfig", JSONObject().apply {
                put("temperature", provider.temperature.toDouble())
                if (provider.maxTokens > 0) put("maxOutputTokens", provider.maxTokens)
            })
        }

        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", provider.apiKey.trim())
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                emit(StreamEvent.Error(formatHttpError(resp.code, resp.body?.string().orEmpty())))
                return
            }
            val body = resp.body ?: run {
                emit(StreamEvent.Error("服务端返回空响应"))
                return
            }
            var tokenHint = ""
            if (!streamEnabled) {
                val json = JSONObject(body.string())
                tokenHint = parseGeminiPayload(json, emit)
                emit(StreamEvent.Done(tokenHint))
                return
            }
            val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
            reader.useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val hint = parseGeminiPayload(json, emit)
                    if (hint.isNotEmpty()) tokenHint = hint
                }
            }
            emit(StreamEvent.Done(tokenHint))
        }
    }

    private suspend fun parseGeminiPayload(
        json: JSONObject,
        emit: suspend (StreamEvent) -> Unit
    ): String {
        val parts = json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                val text = p.optString("text")
                if (text.isNotEmpty()) {
                    if (p.optBoolean("thought", false)) {
                        emit(StreamEvent.Reasoning(text))
                    } else {
                        emit(StreamEvent.Delta(text))
                    }
                }
            }
        }
        val usage = json.optJSONObject("usageMetadata")
        val total = usage?.optInt("totalTokenCount", 0) ?: 0
        return if (total > 0) "$total tok" else ""
    }

    private suspend fun streamAnthropic(
        provider: ProviderConfig,
        model: String,
        history: List<MessageEntity>,
        systemPrompt: String,
        streamEnabled: Boolean,
        emit: suspend (StreamEvent) -> Unit
    ) {
        val url = UrlResolver.anthropicMessagesUrl(provider.baseUrl)
        val messagesArr = JSONArray()
        history.filter { !it.isError && it.role in setOf("user", "assistant") }.forEach { msg ->
            val attachments = ChatAttachment.listFromJson(msg.attachmentsJson)
            if (msg.role == "user" && attachments.isNotEmpty()) {
                val blocks = JSONArray()
                attachments.forEach { att ->
                    if (att.type == AttachmentType.IMAGE) {
                        val b64 = AttachmentHelper.readFileAsBase64(att.localPath)
                        if (b64 != null) {
                            blocks.put(JSONObject().apply {
                                put("type", "image")
                                put("source", JSONObject().apply {
                                    put("type", "base64")
                                    put("media_type", att.mimeType)
                                    put("data", b64)
                                })
                            })
                        }
                    } else if (att.mimeType == "application/pdf") {
                        val b64 = AttachmentHelper.readFileAsBase64(att.localPath)
                        if (b64 != null) {
                            blocks.put(JSONObject().apply {
                                put("type", "document")
                                put("source", JSONObject().apply {
                                    put("type", "base64")
                                    put("media_type", "application/pdf")
                                    put("data", b64)
                                })
                            })
                        }
                    }
                }
                val textWithFiles = buildTextWithFileContents(
                    msg.content,
                    attachments.filter { it.mimeType != "application/pdf" && it.type != AttachmentType.IMAGE }
                )
                if (textWithFiles.isNotBlank()) {
                    blocks.put(JSONObject().apply {
                        put("type", "text")
                        put("text", textWithFiles)
                    })
                }
                messagesArr.put(JSONObject().apply {
                    put("role", "user")
                    put("content", blocks)
                })
            } else {
                messagesArr.put(JSONObject().apply {
                    put("role", msg.role)
                    put("content", msg.content)
                })
            }
        }

        val bodyJson = JSONObject().apply {
            put("model", model)
            put("messages", messagesArr)
            put("max_tokens", if (provider.maxTokens > 0) provider.maxTokens else 4096)
            put("stream", streamEnabled)
            put("temperature", provider.temperature.toDouble())
            val effectiveSystem = provider.systemPrompt.ifBlank { systemPrompt }.trim()
            if (effectiveSystem.isNotEmpty()) put("system", effectiveSystem)
        }

        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("x-api-key", provider.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                emit(StreamEvent.Error(formatHttpError(resp.code, resp.body?.string().orEmpty())))
                return
            }
            val body = resp.body ?: run {
                emit(StreamEvent.Error("服务端返回空响应"))
                return
            }
            if (!streamEnabled) {
                val json = JSONObject(body.string())
                val arr = json.optJSONArray("content")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        when (b.optString("type")) {
                            "thinking" -> emit(StreamEvent.Reasoning(b.optString("thinking")))
                            "text" -> emit(StreamEvent.Delta(b.optString("text")))
                        }
                    }
                }
                emit(StreamEvent.Done())
                return
            }
            val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
            reader.useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    when (obj.optString("type")) {
                        "content_block_delta" -> {
                            val delta = obj.optJSONObject("delta") ?: continue
                            when (delta.optString("type")) {
                                "text_delta" -> {
                                    val t = delta.optString("text")
                                    if (t.isNotEmpty()) emit(StreamEvent.Delta(t))
                                }
                                "thinking_delta" -> {
                                    val t = delta.optString("thinking")
                                    if (t.isNotEmpty()) emit(StreamEvent.Reasoning(t))
                                }
                            }
                        }
                        "error" -> {
                            val err = obj.optJSONObject("error")
                            emit(StreamEvent.Error(err?.optString("message") ?: "Claude 流式响应错误"))
                            return
                        }
                    }
                }
            }
            emit(StreamEvent.Done())
        }
    }

    private val probeClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * Lightweight 1-token check to verify whether a quarantined/cooled-down model is usable again.
     */
    suspend fun probeModel(provider: ProviderConfig, model: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!UrlResolver.isValidHttpUrl(provider.baseUrl)) {
                error("API 地址格式无效")
            }
            val cleanModel = model.trim()
            if (cleanModel.isEmpty()) error("模型 ID 为空")

            val req = when (provider.protocol) {
                ApiProtocol.OPENAI_COMPATIBLE -> {
                    val body = JSONObject().apply {
                        put("model", cleanModel)
                        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
                        put("max_tokens", 1)
                        put("stream", false)
                    }
                    Request.Builder()
                        .url(UrlResolver.openAiChatUrl(provider.baseUrl))
                        .header("Content-Type", "application/json")
                        .apply {
                            if (provider.apiKey.isNotBlank()) {
                                header("Authorization", "Bearer ${provider.apiKey.trim()}")
                            }
                        }
                        .post(body.toString().toRequestBody(JSON_MEDIA))
                        .build()
                }
                ApiProtocol.GEMINI_NATIVE -> {
                    val body = JSONObject().apply {
                        put(
                            "contents",
                            JSONArray().put(
                                JSONObject().put("role", "user").put(
                                    "parts",
                                    JSONArray().put(JSONObject().put("text", "hi"))
                                )
                            )
                        )
                        put("generationConfig", JSONObject().put("maxOutputTokens", 1))
                    }
                    Request.Builder()
                        .url(UrlResolver.geminiChatUrl(provider.baseUrl, cleanModel, stream = false))
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", provider.apiKey.trim())
                        .post(body.toString().toRequestBody(JSON_MEDIA))
                        .build()
                }
                ApiProtocol.ANTHROPIC_NATIVE -> {
                    val body = JSONObject().apply {
                        put("model", cleanModel)
                        put("max_tokens", 1)
                        put("stream", false)
                        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
                    }
                    Request.Builder()
                        .url(UrlResolver.anthropicMessagesUrl(provider.baseUrl))
                        .header("Content-Type", "application/json")
                        .header("x-api-key", provider.apiKey.trim())
                        .header("anthropic-version", "2023-06-01")
                        .post(body.toString().toRequestBody(JSON_MEDIA))
                        .build()
                }
            }

            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    error(formatHttpError(resp.code, raw))
                }
            }
        }
    }

    suspend fun fetchModels(provider: ProviderConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!UrlResolver.isValidHttpUrl(provider.baseUrl)) {
                error("API 地址格式无效，请以 https:// 或 http:// 开头")
            }
            val models = mutableListOf<String>()
            when (provider.protocol) {
                ApiProtocol.GEMINI_NATIVE -> {
                    var pageToken = ""
                    var page = 0
                    while (page < 10) {
                        val req = Request.Builder()
                            .get()
                            .url(UrlResolver.geminiModelsUrl(provider.baseUrl, pageToken))
                            .header("x-goog-api-key", provider.apiKey.trim())
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            val raw = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) error(formatHttpError(resp.code, raw))
                            val json = JSONObject(raw)
                            val arr = json.optJSONArray("models")
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                                    val clean = name.removePrefix("models/")
                                    if (clean.isNotBlank()) models.add(clean)
                                }
                            }
                            pageToken = json.optString("nextPageToken").orEmpty()
                        }
                        if (pageToken.isBlank()) break
                        page++
                    }
                }
                ApiProtocol.OPENAI_COMPATIBLE -> {
                    val reqBuilder = Request.Builder()
                        .get()
                        .url(UrlResolver.openAiModelsUrl(provider.baseUrl))
                    if (provider.apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
                    }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error(formatHttpError(resp.code, raw))
                        val json = JSONObject(raw)
                        val arr = json.optJSONArray("data")
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                                if (id.isNotBlank()) models.add(id)
                            }
                        }
                    }
                }
                ApiProtocol.ANTHROPIC_NATIVE -> {
                    val req = Request.Builder()
                        .get()
                        .url(UrlResolver.anthropicModelsUrl(provider.baseUrl))
                        .header("x-api-key", provider.apiKey.trim())
                        .header("anthropic-version", "2023-06-01")
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error(formatHttpError(resp.code, raw))
                        val json = JSONObject(raw)
                        val arr = json.optJSONArray("data")
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                                if (id.isNotBlank()) models.add(id)
                            }
                        }
                    }
                }
            }
            models.distinct().sorted()
        }
    }

    suspend fun testConnection(provider: ProviderConfig): ConnectionTestResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val modelsResult = fetchModels(provider)
        val latency = System.currentTimeMillis() - start
        modelsResult.fold(
            onSuccess = { models ->
                val msg = if (models.isNotEmpty()) {
                    "连接成功！共发现 ${models.size} 个可用模型"
                } else {
                    "连接成功，接口响应正常"
                }
                ConnectionTestResult(ok = true, latencyMs = latency, message = msg, discoveredModels = models)
            },
            onFailure = { err ->
                ConnectionTestResult(
                    ok = false,
                    latencyMs = latency,
                    message = err.message ?: "连接失败，请核对地址与 Key"
                )
            }
        )
    }

    private fun buildTextWithFileContents(prompt: String, attachments: List<ChatAttachment>): String {
        val sb = StringBuilder()
        attachments.forEach { att ->
            when (att.type) {
                AttachmentType.CODE -> {
                    if (att.textContent.isNotEmpty()) {
                        sb.append("【代码文件: ").append(att.name)
                        if (att.lineCount > 0) sb.append(" · ").append(att.lineCount).append(" 行")
                        sb.append("】\n```").append(att.language).append("\n")
                        sb.append(att.textContent)
                        if (!att.textContent.endsWith("\n")) sb.append("\n")
                        sb.append("```\n\n")
                    }
                }
                AttachmentType.DOCUMENT -> {
                    if (att.textContent.isNotEmpty()) {
                        sb.append("【附加文档: ").append(att.name).append("】\n")
                        sb.append(att.textContent)
                        sb.append("\n\n")
                    } else if (att.mimeType != "application/pdf") {
                        sb.append("【附加文件: ").append(att.name).append(" (").append(att.mimeType).append(")】\n\n")
                    }
                }
                AttachmentType.ARCHIVE -> {
                    if (att.textContent.isNotEmpty()) {
                        sb.append(att.textContent).append("\n\n")
                    }
                }
                AttachmentType.IMAGE -> Unit
            }
        }
        sb.append(prompt)
        return sb.toString().trim()
    }

    fun formatHttpError(code: Int, rawBody: String): String {
        val detail = runCatching {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message")
                ?: obj.optString("message").takeIf(String::isNotBlank)
                ?: obj.optString("detail").takeIf(String::isNotBlank)
        }.getOrNull().orEmpty().take(180)

        val prefix = when (code) {
            400 -> "请求参数错误 (400)"
            401 -> "API Key 无效或未授权 (401)"
            403 -> "没有访问权限或区域受限 (403)"
            404 -> "接口地址或模型不存在 (404)"
            429 -> "请求过于频繁或余额不足 (429)"
            in 500..599 -> "服务商服务器异常 ($code)"
            else -> "请求失败 ($code)"
        }
        return if (detail.isNotBlank()) "$prefix：$detail" else prefix
    }
}
