package com.example.data.remote

import android.content.Context
import com.example.data.model.ProviderConfig
import com.example.data.model.VideoProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class VideoSubmission(
    val remoteOperationId: String = "",
    val immediateVideoUrl: String = "",
    val isComplete: Boolean = false
)

data class VideoPollResult(
    val isDone: Boolean,
    val videoUrl: String = "",
    val errorMessage: String = ""
)

object VideoApiClient {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    suspend fun submitVideo(
        provider: ProviderConfig,
        prompt: String,
        aspectRatio: String,
        durationSec: Int,
        referenceImageBase64: String? = null,
        referenceImageMime: String = "image/jpeg"
    ): Result<VideoSubmission> = withContext(Dispatchers.IO) {
        runCatching {
            if (!UrlResolver.isValidHttpUrl(provider.baseUrl)) {
                error("API 地址格式无效")
            }
            if (!provider.supportsVideo) {
                error("当前接口尚未启用视频生成，请在「API 接口配置」中开启并填写视频模型 ID（如 Google Veo 或 Sora 兼容模型）")
            }
            val url = UrlResolver.videoSubmitUrl(provider)
            when (provider.videoProtocol) {
                VideoProtocol.GEMINI_VEO -> {
                    val instance = JSONObject().apply {
                        put("prompt", prompt)
                        if (!referenceImageBase64.isNullOrBlank()) {
                            put("image", JSONObject().apply {
                                put("bytesBase64Encoded", referenceImageBase64)
                                put("mimeType", referenceImageMime)
                            })
                        }
                    }
                    val body = JSONObject().apply {
                        put("instances", JSONArray().put(instance))
                        put("parameters", JSONObject().apply {
                            put("aspectRatio", aspectRatio)
                            put("durationSeconds", durationSec.coerceIn(5, 8))
                        })
                    }
                    val req = Request.Builder()
                        .url(url)
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", provider.apiKey.trim())
                        .post(body.toString().toRequestBody(JSON_MEDIA))
                        .build()

                    AiApiClient.httpClient.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error(AiApiClient.formatHttpError(resp.code, raw))
                        val json = JSONObject(raw)
                        val opName = json.optString("name")
                        if (opName.isBlank()) error("接口未返回任务 ID：$raw".take(200))
                        VideoSubmission(remoteOperationId = opName)
                    }
                }

                VideoProtocol.OPENAI_VIDEO, VideoProtocol.CUSTOM_ASYNC -> {
                    val body = JSONObject().apply {
                        put("model", provider.videoModel)
                        put("prompt", prompt)
                        put("aspect_ratio", aspectRatio)
                        put("size", when (aspectRatio) {
                            "9:16" -> "720x1280"
                            "1:1" -> "1024x1024"
                            else -> "1280x720"
                        })
                        put("duration", durationSec)
                        if (!referenceImageBase64.isNullOrBlank()) {
                            put("image", "data:$referenceImageMime;base64,$referenceImageBase64")
                        }
                    }
                    val reqBuilder = Request.Builder()
                        .url(url)
                        .header("Content-Type", "application/json")
                        .post(body.toString().toRequestBody(JSON_MEDIA))
                    if (provider.apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
                    }

                    AiApiClient.httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error(AiApiClient.formatHttpError(resp.code, raw))
                        val json = JSONObject(raw)
                        val immediateUrl = extractVideoUrl(json)
                        if (immediateUrl.isNotBlank()) {
                            return@use VideoSubmission(immediateVideoUrl = immediateUrl, isComplete = true)
                        }
                        val opId = json.optString("id")
                            .ifBlank { json.optString("task_id") }
                            .ifBlank { json.optString("requestId") }
                            .ifBlank { json.optString("request_id") }
                            .ifBlank { json.optJSONObject("data")?.optString("id").orEmpty() }
                            .ifBlank { json.optJSONObject("data")?.optString("task_id").orEmpty() }
                        if (opId.isBlank()) error("视频接口未返回任务 ID 或视频链接")
                        VideoSubmission(remoteOperationId = opId)
                    }
                }

                VideoProtocol.NONE -> error("未启用视频生成")
            }
        }
    }

    suspend fun pollVideo(
        provider: ProviderConfig,
        remoteOperationId: String
    ): Result<VideoPollResult> = withContext(Dispatchers.IO) {
        runCatching {
            val reqBuilder = Request.Builder().get()
            when (provider.videoProtocol) {
                VideoProtocol.GEMINI_VEO -> {
                    val base = UrlResolver.geminiBase(provider.baseUrl)
                    val opPath = remoteOperationId.trimStart('/')
                    val url = if (opPath.startsWith("http")) opPath else "$base/v1beta/$opPath"
                    reqBuilder.url(url)
                    reqBuilder.header("x-goog-api-key", provider.apiKey.trim())
                }
                VideoProtocol.OPENAI_VIDEO, VideoProtocol.CUSTOM_ASYNC -> {
                    val clean = provider.baseUrl.trim().trimEnd('/')
                    val base = if (clean.endsWith("/v1", true)) clean else "$clean/v1"
                    val pollUrl = if (remoteOperationId.startsWith("http")) {
                        remoteOperationId
                    } else {
                        "$base/videos/$remoteOperationId"
                    }
                    reqBuilder.url(pollUrl)
                    if (provider.apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
                    }
                }
                VideoProtocol.NONE -> error("未启用视频生成")
            }

            AiApiClient.httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(AiApiClient.formatHttpError(resp.code, raw))
                val json = JSONObject(raw)

                if (provider.videoProtocol == VideoProtocol.GEMINI_VEO) {
                    val err = json.optJSONObject("error")
                    if (err != null) {
                        return@use VideoPollResult(isDone = true, errorMessage = err.optString("message", "视频生成失败"))
                    }
                    val done = json.optBoolean("done", false)
                    if (!done) return@use VideoPollResult(isDone = false)
                    val uri = json.optJSONObject("response")
                        ?.optJSONObject("generateVideoResponse")
                        ?.optJSONArray("generatedSamples")
                        ?.optJSONObject(0)
                        ?.optJSONObject("video")
                        ?.optString("uri").orEmpty()
                    if (uri.isNotBlank()) {
                        VideoPollResult(isDone = true, videoUrl = uri)
                    } else {
                        VideoPollResult(isDone = true, errorMessage = "任务已完成，但未返回视频地址")
                    }
                } else {
                    val status = json.optString("status")
                        .ifBlank { json.optJSONObject("data")?.optString("status").orEmpty() }
                        .lowercase()
                    val url = extractVideoUrl(json)
                    when {
                        url.isNotBlank() && status in setOf("", "succeeded", "completed", "done", "success") ->
                            VideoPollResult(isDone = true, videoUrl = url)
                        status in setOf("failed", "error", "cancelled", "canceled") ->
                            VideoPollResult(
                                isDone = true,
                                errorMessage = json.optJSONObject("error")?.optString("message")
                                    ?: json.optString("message").ifBlank { "视频生成失败" }
                            )
                        else -> VideoPollResult(isDone = false)
                    }
                }
            }
        }
    }

    suspend fun downloadVideo(
        context: Context,
        provider: ProviderConfig,
        videoUrl: String,
        taskId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val reqBuilder = Request.Builder().url(videoUrl).get()
            if (provider.videoProtocol == VideoProtocol.GEMINI_VEO) {
                reqBuilder.header("x-goog-api-key", provider.apiKey.trim())
            } else if (provider.apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
            }
            val dir = File(context.filesDir, "videos").apply { if (!exists()) mkdirs() }
            val outFile = File(dir, "omnichat_${taskId.take(8)}.mp4")
            AiApiClient.httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) error("下载视频失败 (${resp.code})")
                val body = resp.body ?: error("视频流为空")
                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            outFile.absolutePath
        }
    }

    private fun extractVideoUrl(json: JSONObject): String {
        val direct = json.optString("video_url").ifBlank { json.optString("url") }
        if (direct.startsWith("http")) return direct
        val dataObj = json.optJSONObject("data")
        if (dataObj != null) {
            val u = dataObj.optString("video_url").ifBlank { dataObj.optString("url") }
            if (u.startsWith("http")) return u
        }
        val dataArr = json.optJSONArray("data")
        if (dataArr != null && dataArr.length() > 0) {
            val first = dataArr.optJSONObject(0)
            val u = first?.optString("url").orEmpty().ifBlank { first?.optString("video_url").orEmpty() }
            if (u.startsWith("http")) return u
        }
        val videosArr = json.optJSONArray("videos")
        if (videosArr != null && videosArr.length() > 0) {
            val first = videosArr.optJSONObject(0)
            val u = first?.optString("url").orEmpty()
            if (u.startsWith("http")) return u
        }
        return ""
    }
}
