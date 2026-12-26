package com.example.data.remote

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig

object UrlResolver {
    fun isValidHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }

    fun openAiChatUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/chat/completions", ignoreCase = true) -> clean
            clean.endsWith("/v1", ignoreCase = true) ||
                clean.endsWith("/v4", ignoreCase = true) ||
                clean.endsWith("/v2", ignoreCase = true) ||
                clean.contains("/compatible-mode/v1", ignoreCase = true) -> "$clean/chat/completions"
            else -> "$clean/v1/chat/completions"
        }
    }

    fun openAiModelsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/chat/completions", ignoreCase = true) ->
                clean.removeSuffix("/chat/completions").trimEnd('/') + "/models"
            clean.endsWith("/models", ignoreCase = true) -> clean
            clean.endsWith("/v1", ignoreCase = true) ||
                clean.endsWith("/v4", ignoreCase = true) ||
                clean.endsWith("/v2", ignoreCase = true) ||
                clean.contains("/compatible-mode/v1", ignoreCase = true) -> "$clean/models"
            else -> "$clean/v1/models"
        }
    }

    fun geminiBase(baseUrl: String): String {
        var clean = baseUrl.trim().trimEnd('/')
        clean = clean.removeSuffix("/v1beta").removeSuffix("/v1").trimEnd('/')
        return clean.ifEmpty { "https://generativelanguage.googleapis.com" }
    }

    fun geminiChatUrl(baseUrl: String, model: String, stream: Boolean): String {
        val cleanModel = model.trim().removePrefix("models/")
        val action = if (stream) "streamGenerateContent?alt=sse" else "generateContent"
        return "${geminiBase(baseUrl)}/v1beta/models/$cleanModel:$action"
    }

    fun geminiModelsUrl(baseUrl: String, pageToken: String = ""): String {
        val base = "${geminiBase(baseUrl)}/v1beta/models?pageSize=1000"
        return if (pageToken.isNotBlank()) {
            "$base&pageToken=${java.net.URLEncoder.encode(pageToken, "UTF-8")}"
        } else base
    }

    fun anthropicMessagesUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/v1/messages", ignoreCase = true) -> clean
            clean.endsWith("/v1", ignoreCase = true) -> "$clean/messages"
            else -> "$clean/v1/messages"
        }
    }

    fun anthropicModelsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/v1/messages", ignoreCase = true) ->
                clean.removeSuffix("/messages").trimEnd('/') + "/models"
            clean.endsWith("/v1", ignoreCase = true) -> "$clean/models"
            else -> "$clean/v1/models"
        }
    }

    fun videoSubmitUrl(provider: ProviderConfig): String {
        val clean = provider.baseUrl.trim().trimEnd('/')
        val customEndpoint = provider.videoEndpoint.trim()
        return if (customEndpoint.startsWith("http://", true) || customEndpoint.startsWith("https://", true)) {
            customEndpoint
        } else if (customEndpoint.isNotBlank()) {
            val ep = if (customEndpoint.startsWith("/")) customEndpoint else "/$customEndpoint"
            if (clean.endsWith("/v1", true) && ep.startsWith("/v1/", true)) {
                clean.removeSuffix("/v1") + ep
            } else {
                "$clean$ep"
            }
        } else if (provider.protocol == ApiProtocol.GEMINI_NATIVE) {
            val m = provider.videoModel.trim().removePrefix("models/")
            "${geminiBase(clean)}/v1beta/models/$m:predictLongRunning"
        } else {
            val base = if (clean.endsWith("/v1", true)) clean else "$clean/v1"
            "$base/videos/generations"
        }
    }
}
