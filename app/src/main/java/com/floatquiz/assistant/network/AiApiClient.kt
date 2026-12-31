package com.floatquiz.assistant.network

import com.floatquiz.assistant.data.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class StreamChunk {
    data class Reasoning(val delta: String) : StreamChunk()
    data class Content(val delta: String) : StreamChunk()
}

class AiApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun solveFromText(
        config: AppConfig,
        screenText: String
    ): Flow<StreamChunk> {
        val messages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", config.systemPrompt)
                }
            )
            put(
                JSONObject().apply {
                    put("role", "user")
                    put(
                        "content",
                        "以下是通过无障碍服务从当前手机屏幕提取到的内容，请识别其中的题目并解答：\n\n$screenText"
                    )
                }
            )
        }
        return streamChatCompletion(
            config = config,
            model = config.textModel.trim(),
            messages = messages
        )
    }

    fun solveFromImage(
        config: AppConfig,
        jpegBase64: String,
        extractedTextHint: String = ""
    ): Flow<StreamChunk> {
        val promptText = buildString {
            append("请仔细观察这张手机屏幕画面中的题目、选项、公式或配图，直接识别题目并给出答案和解析。")
            if (extractedTextHint.isNotBlank()) {
                append("\n\n辅助参考文字（可能不完整，请以画面为准）：\n")
                append(extractedTextHint.take(1200))
            }
        }

        val userContent = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("type", "text")
                    put("text", promptText)
                }
            )
            put(
                JSONObject().apply {
                    put("type", "image_url")
                    put(
                        "image_url",
                        JSONObject().apply {
                            put("url", "data:image/jpeg;base64,$jpegBase64")
                        }
                    )
                }
            )
        }

        val messages = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", config.systemPrompt)
                }
            )
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", userContent)
                }
            )
        }

        return streamChatCompletion(
            config = config,
            model = config.effectiveVisionModel(),
            messages = messages
        )
    }

    suspend fun testConnection(config: AppConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            validateConfig(config, config.textModel)
            val endpoint = buildEndpoint(config.baseUrl)
            val bodyJson = JSONObject().apply {
                put("model", config.textModel.trim())
                put("stream", false)
                put("max_tokens", 24)
                put(
                    "messages",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", "请只回复：连接成功")
                            }
                        )
                    }
                )
            }

            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer ${config.apiKey.trim()}")
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException(formatHttpError(response.code, raw))
                }
                val json = JSONObject(raw)
                val reply = json.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.trim()
                    .orEmpty()
                reply.ifEmpty { "连接成功（模型已响应）" }
            }
        }
    }

    private fun streamChatCompletion(
        config: AppConfig,
        model: String,
        messages: JSONArray
    ): Flow<StreamChunk> = flow {
        validateConfig(config, model)
        val endpoint = buildEndpoint(config.baseUrl)

        val payload = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("temperature", 0.2)
            put("messages", messages)
        }

        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string().orEmpty()
                    throw IOException(formatHttpError(response.code, errorBody))
                }

                val body = response.body ?: throw IOException("服务端返回空响应")
                val contentType = response.header("Content-Type").orEmpty().lowercase()

                // Fallback for gateways that return plain JSON even when stream=true
                if (contentType.contains("application/json")) {
                    val raw = body.string()
                    val json = JSONObject(raw)
                    val msg = json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                    val reasoning = msg?.optString("reasoning_content").orEmpty()
                    val content = msg?.optString("content").orEmpty()
                    if (reasoning.isNotEmpty()) emit(StreamChunk.Reasoning(reasoning))
                    if (content.isNotEmpty()) emit(StreamChunk.Content(content))
                    return@use
                }

                body.charStream().buffered().use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                        if (!trimmed.startsWith("data:")) continue

                        val data = trimmed.removePrefix("data:").trim()
                        if (data == "[DONE]") break

                        val chunkJson = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        val delta = chunkJson.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta") ?: continue

                        val reasoningDelta = extractOptionalString(delta, "reasoning_content")
                        if (reasoningDelta.isNotEmpty()) {
                            emit(StreamChunk.Reasoning(reasoningDelta))
                        }

                        val contentDelta = extractOptionalString(delta, "content")
                        if (contentDelta.isNotEmpty()) {
                            emit(StreamChunk.Content(contentDelta))
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (!call.isCanceled()) {
                call.cancel()
            }
            throw t
        }
    }.flowOn(Dispatchers.IO)

    private fun extractOptionalString(obj: JSONObject, key: String): String {
        if (!obj.has(key) || obj.isNull(key)) return ""
        return obj.optString(key, "")
    }

    private fun validateConfig(config: AppConfig, model: String) {
        if (config.baseUrl.isBlank()) {
            throw IllegalArgumentException("请先在主界面配置 API Base URL")
        }
        if (config.apiKey.isBlank()) {
            throw IllegalArgumentException("请先在主界面填写 API Key")
        }
        if (model.isBlank()) {
            throw IllegalArgumentException("请先配置模型名称")
        }
    }

    private fun buildEndpoint(baseUrl: String): String {
        val cleaned = baseUrl.trim().trimEnd('/')
        return if (cleaned.endsWith("/chat/completions")) {
            cleaned
        } else {
            "$cleaned/chat/completions"
        }
    }

    private fun formatHttpError(code: Int, rawBody: String): String {
        val apiMessage = runCatching {
            JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")

        val hint = when (code) {
            401 -> "API Key 无效或已过期"
            403 -> "无权访问该模型或账号受限"
            404 -> "接口地址或模型名称不存在"
            429 -> "请求过于频繁或账户余额不足"
            in 500..599 -> "模型服务端暂时异常，请稍后重试"
            else -> "请求失败（HTTP $code）"
        }

        return if (apiMessage.isNotBlank()) {
            "$hint：$apiMessage"
        } else {
            hint
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
