package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject

enum class ApiProtocol(val displayName: String, val shortTag: String) {
    OPENAI_COMPATIBLE("OpenAI 兼容协议", "OpenAI"),
    GEMINI_NATIVE("Google Gemini 原生", "Gemini"),
    ANTHROPIC_NATIVE("Anthropic Claude 原生", "Claude")
}

enum class VideoProtocol(val displayName: String) {
    NONE("未启用"),
    GEMINI_VEO("Google Veo (predictLongRunning)"),
    OPENAI_VIDEO("OpenAI 兼容 (/videos/generations)"),
    CUSTOM_ASYNC("自定义异步视频接口")
}

enum class AttachmentType(val label: String) {
    IMAGE("图片"),
    CODE("代码"),
    DOCUMENT("文档"),
    ARCHIVE("压缩包")
}

enum class VideoTaskStatus(val label: String) {
    PENDING("提交中"),
    POLLING("生成中"),
    COMPLETED("已完成"),
    FAILED("失败")
}

data class ProviderPreset(
    val id: String,
    val name: String,
    val protocol: ApiProtocol,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val videoProtocol: VideoProtocol = VideoProtocol.NONE,
    val videoModel: String = "",
    val videoEndpoint: String = "",
    val keyPlaceholder: String = "sk-...",
    val hint: String = ""
)

object ProviderPresets {
    val ALL: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = "openai",
            name = "OpenAI",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini",
            suggestedModels = listOf("gpt-4o", "gpt-4o-mini", "gpt-4.1", "o3-mini", "o4-mini"),
            videoProtocol = VideoProtocol.OPENAI_VIDEO,
            videoModel = "sora",
            videoEndpoint = "/videos/generations",
            keyPlaceholder = "sk-proj-...",
            hint = "支持 GPT-4o / o3 及兼容 /videos 视频接口"
        ),
        ProviderPreset(
            id = "gemini",
            name = "Google Gemini",
            protocol = ApiProtocol.GEMINI_NATIVE,
            baseUrl = "https://generativelanguage.googleapis.com",
            defaultModel = "gemini-2.5-flash",
            suggestedModels = listOf(
                "gemini-2.5-flash",
                "gemini-2.5-pro",
                "gemini-2.0-flash",
                "gemini-1.5-pro"
            ),
            videoProtocol = VideoProtocol.GEMINI_VEO,
            videoModel = "veo-2.0-generate-001",
            videoEndpoint = "",
            keyPlaceholder = "AIzaSy...",
            hint = "原生支持图片、PDF 文档上传及 Veo 视频生成"
        ),
        ProviderPreset(
            id = "anthropic",
            name = "Anthropic Claude",
            protocol = ApiProtocol.ANTHROPIC_NATIVE,
            baseUrl = "https://api.anthropic.com",
            defaultModel = "claude-3-7-sonnet-20250219",
            suggestedModels = listOf(
                "claude-3-7-sonnet-20250219",
                "claude-3-5-sonnet-20241022",
                "claude-3-5-haiku-20241022"
            ),
            keyPlaceholder = "sk-ant-...",
            hint = "擅长代码理解、长文本分析与复杂推理"
        ),
        ProviderPreset(
            id = "deepseek",
            name = "DeepSeek",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.deepseek.com",
            defaultModel = "deepseek-chat",
            suggestedModels = listOf("deepseek-chat", "deepseek-reasoner"),
            keyPlaceholder = "sk-...",
            hint = "deepseek-reasoner 支持思考过程折叠显示"
        ),
        ProviderPreset(
            id = "siliconflow",
            name = "硅基流动",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Qwen/Qwen2.5-72B-Instruct",
            suggestedModels = listOf(
                "Qwen/Qwen2.5-72B-Instruct",
                "deepseek-ai/DeepSeek-R1",
                "deepseek-ai/DeepSeek-V3"
            ),
            videoProtocol = VideoProtocol.OPENAI_VIDEO,
            videoModel = "Wan-AI/Wan2.1-T2V-14B",
            videoEndpoint = "/video/submit",
            keyPlaceholder = "sk-...",
            hint = "聚合国内主流开源大模型与视频模型"
        ),
        ProviderPreset(
            id = "qwen",
            name = "通义千问 Qwen",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-plus",
            suggestedModels = listOf("qwen-max", "qwen-plus", "qwen-turbo", "qwen-vl-max"),
            keyPlaceholder = "sk-...",
            hint = "阿里云百炼 OpenAI 兼容端点"
        ),
        ProviderPreset(
            id = "zhipu",
            name = "智谱 GLM",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-plus",
            suggestedModels = listOf("glm-4-plus", "glm-4-flash", "glm-4v-plus"),
            keyPlaceholder = "输入智谱 API Key",
            hint = "智谱清言开放平台接口"
        ),
        ProviderPreset(
            id = "openrouter",
            name = "OpenRouter",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "openai/gpt-4o-mini",
            suggestedModels = listOf(
                "openai/gpt-4o-mini",
                "anthropic/claude-3.5-sonnet",
                "google/gemini-2.5-flash"
            ),
            keyPlaceholder = "sk-or-...",
            hint = "一个 Key 聚合调用全球主流 AI 模型"
        ),
        ProviderPreset(
            id = "groq",
            name = "Groq",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "llama-3.3-70b-versatile",
            suggestedModels = listOf("llama-3.3-70b-versatile", "deepseek-r1-distill-llama-70b"),
            keyPlaceholder = "gsk_...",
            hint = "超低延迟推理引擎"
        ),
        ProviderPreset(
            id = "huggingface",
            name = "Hugging Face",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://router.huggingface.co/v1",
            defaultModel = "deepseek-ai/DeepSeek-V3",
            suggestedModels = listOf(
                "deepseek-ai/DeepSeek-V3",
                "deepseek-ai/DeepSeek-R1",
                "Qwen/Qwen2.5-72B-Instruct",
                "meta-llama/Llama-3.3-70B-Instruct"
            ),
            keyPlaceholder = "hf_...",
            hint = "需使用 hf_ 开头令牌，并勾选 Inference Providers 权限"
        ),
        ProviderPreset(
            id = "ollama",
            name = "Ollama 本地服务",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "http://192.168.1.100:11434/v1",
            defaultModel = "qwen2.5:7b",
            suggestedModels = listOf("qwen2.5:7b", "llama3.2", "deepseek-r1:7b"),
            keyPlaceholder = "ollama (本地可留空或随意填写)",
            hint = "连接局域网内 Ollama / LM Studio"
        ),
        ProviderPreset(
            id = "custom",
            name = "自定义兼容接口",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://",
            defaultModel = "",
            suggestedModels = emptyList(),
            keyPlaceholder = "输入 API Key",
            hint = "适配 OneAPI、NewAPI、vLLM 或任何中转地址"
        )
    )
}

data class ProviderConfig(
    val id: String,
    val name: String,
    val protocol: ApiProtocol,
    val baseUrl: String,
    val apiKey: String = "",
    val keyHint: String = "",
    val defaultModel: String,
    val availableModels: List<String> = emptyList(),
    val videoProtocol: VideoProtocol = VideoProtocol.NONE,
    val videoModel: String = "",
    val videoEndpoint: String = "",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 4096,
    val systemPrompt: String = "",
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    val hasKeyOrLocal: Boolean
        get() = apiKey.isNotBlank() ||
            baseUrl.contains("127.0.0.1") ||
            baseUrl.contains("localhost") ||
            baseUrl.contains("192.168.") ||
            baseUrl.contains("10.0.2.2")

    val supportsVideo: Boolean
        get() = videoProtocol != VideoProtocol.NONE && videoModel.isNotBlank()
}

data class ChatAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val type: AttachmentType,
    val sizeBytes: Long,
    val localPath: String,
    val language: String = "",
    val lineCount: Int = 0,
    val textContent: String = "",
    val workspaceDirPath: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("mimeType", mimeType)
        put("type", type.name)
        put("sizeBytes", sizeBytes)
        put("localPath", localPath)
        put("language", language)
        put("lineCount", lineCount)
        put("textContent", textContent)
        put("workspaceDirPath", workspaceDirPath)
    }

    companion object {
        fun fromJson(obj: JSONObject): ChatAttachment = ChatAttachment(
            id = obj.optString("id"),
            name = obj.optString("name"),
            mimeType = obj.optString("mimeType", "application/octet-stream"),
            type = runCatching { AttachmentType.valueOf(obj.optString("type")) }
                .getOrDefault(AttachmentType.DOCUMENT),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            localPath = obj.optString("localPath"),
            language = obj.optString("language"),
            lineCount = obj.optInt("lineCount", 0),
            textContent = obj.optString("textContent"),
            workspaceDirPath = obj.optString("workspaceDirPath")
        )

        fun listToJson(list: List<ChatAttachment>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(json: String?): List<ChatAttachment> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { fromJson(it) }
                }
            }.getOrDefault(emptyList())
        }
    }
}

fun maskApiKey(key: String): String {
    val trimmed = key.trim()
    if (trimmed.isEmpty()) return "未填写"
    if (trimmed.length <= 8) return "••••" + trimmed.takeLast(2)
    return trimmed.take(4) + "••••" + trimmed.takeLast(4)
}

fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
