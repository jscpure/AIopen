package com.pureai.assistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.TreeMap
import java.util.concurrent.TimeUnit

class AppAiException(message: String) : Exception(message)

internal sealed interface AiStreamEvent {

    data class TextDelta(val text: String) : AiStreamEvent

    data class ReasoningDelta(val text: String) : AiStreamEvent
    data class Completed(val result: AiTurnResult) : AiStreamEvent
}

internal object AppAiClient {
    private val mediaJson = "application/json; charset=utf-8".toMediaType()

    private const val READ_TIMEOUT_SEC = 60L
    private const val MAX_ATTEMPTS = 3
    private const val RETRY_BASE_MS = 500L

    private const val TOTAL_TIMEOUT_MS = 300_000L

    private fun isRetryableStatus(code: Int): Boolean =
        code == 408 || code == 429 || code in 500..599

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    fun streamChat(
        config: AppAiConfig,
        messages: List<AiEngineMessage>,
        tools: List<AiTool>,
    ): Flow<AiStreamEvent> = flow {
        val payload = JSONObject()
            .put("model", config.model.trim())
            .put("messages", buildMessages(messages))
            .put("stream", true)
        val maxTokens = config.maxTokens.takeIf { it > 0 } ?: config.preset.maxTokens
        if (maxTokens > 0) {
            payload.put("max_tokens", maxTokens)
        }
        if (tools.isNotEmpty()) {
            payload.put("tools", buildTools(tools))
            payload.put("tool_choice", "auto")
        }
        val request = Request.Builder()
            .url(config.baseUrl.trim())
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Accept", "text/event-stream, application/json")
            .post(payload.toString().toRequestBody(mediaJson))
            .build()

        val job = currentCoroutineContext()[Job]
        var activeCall: Call? = null
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) activeCall?.cancel()
        }
        val deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS
        var attempt = 0
        try {
            while (true) {
                var emittedAny = false
                var retryableError: AppAiException? = null
                val call = http.newCall(request)
                activeCall = call
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            val raw = runCatching { response.body?.string() }.getOrNull().orEmpty()
                            val detail = parseErrorDetail(raw)
                            val message = httpErrorMessage(response.code, detail)
                            if (isRetryableStatus(response.code) && attempt + 1 < MAX_ATTEMPTS &&
                                System.currentTimeMillis() < deadline
                            ) {
                                retryableError = AppAiException(message)
                            } else {
                                throw AppAiException(message)
                            }
                        } else {
                            val body = response.body ?: throw AppAiException("AI 服务返回了空响应")
                            val source = body.source()
                            val contentType = response.header("Content-Type").orEmpty()
                            val firstLine = source.readUtf8Line()
                                ?: throw AppAiException("AI 服务返回了空响应")
                            val trimmedFirst = firstLine.trim()
                            if (trimmedFirst.startsWith("data:") || contentType.contains("text/event-stream", true)) {
                                var sawDone = false
                                var sawAnyEvent = false
                                val content = StringBuilder()
                                val reasoning = StringBuilder()
                                var usage = AiUsage()
                                val toolAcc = TreeMap<Int, ToolAccumulator>()
                                suspend fun handleSseLine(rawLine: String) {
                                    val line = rawLine.trim()
                                    if (line.isEmpty() || line.startsWith(":")) return
                                    if (!line.startsWith("data:")) return
                                    val data = line.removePrefix("data:").trim()
                                    if (data == "[DONE]") {
                                        sawDone = true
                                        return
                                    }
                                    val obj = runCatching { JSONObject(data) }.getOrNull() ?: return
                                    if (obj.has("error")) {
                                        throw AppAiException(parseErrorDetail(obj.opt("error").toString()))
                                    }
                                    sawAnyEvent = true
                                    obj.optJSONObject("usage")?.let { usage = parseUsage(it) }
                                    val choices = obj.optJSONArray("choices") ?: return
                                    val c0 = choices.optJSONObject(0) ?: return
                                    val delta = c0.optJSONObject("delta") ?: c0.optJSONObject("message")
                                    if (delta != null) {
                                        val part = extractContent(delta.opt("content"))
                                        if (part.isNotEmpty()) {
                                            content.append(part)
                                            emittedAny = true
                                            emit(AiStreamEvent.TextDelta(part))
                                        }
                                        val reasoningPart = extractReasoning(delta)
                                        if (reasoningPart.isNotEmpty()) {
                                            reasoning.append(reasoningPart)
                                            emittedAny = true
                                            emit(AiStreamEvent.ReasoningDelta(reasoningPart))
                                        }
                                        val calls = delta.optJSONArray("tool_calls")
                                        if (calls != null) {
                                            for (i in 0 until calls.length()) {
                                                val item = calls.optJSONObject(i) ?: continue
                                                val idx = item.optInt("index", i)
                                                val acc = toolAcc.getOrPut(idx) { ToolAccumulator() }
                                                item.optString("id").takeIf { it.isNotBlank() }?.let { acc.id = it }
                                                val fn = item.optJSONObject("function")
                                                if (fn != null) {
                                                    fn.optString("name").takeIf { it.isNotBlank() }?.let { name ->
                                                        if (acc.name.isBlank()) acc.name = name
                                                    }
                                                    val arg = fn.opt("arguments")
                                                    if (arg is String) acc.arguments.append(arg)
                                                    else if (arg is JSONObject) acc.arguments.append(arg.toString())
                                                }
                                            }
                                        }
                                    }
                                }
                                handleSseLine(firstLine)
                                if (!sawDone) {
                                    while (true) {
                                        if (System.currentTimeMillis() > deadline) {
                                            throw AppAiException("AI 响应超时，请稍后重试")
                                        }
                                        val line = source.readUtf8Line() ?: break
                                        handleSseLine(line)
                                        if (sawDone) break
                                    }
                                }
                                if (!sawAnyEvent && content.isEmpty() && toolAcc.isEmpty() && reasoning.isEmpty()) {
                                    throw AppAiException("AI 服务没有返回有效数据，请检查接口地址与模型名")
                                }
                                val calls = toolAcc.entries.mapNotNull { (idx, acc) ->
                                    val name = acc.name.trim()
                                    if (name.isEmpty()) return@mapNotNull null
                                    AiToolCall(
                                        id = acc.id.ifBlank { "call_${System.currentTimeMillis().toString(36)}_$idx" },
                                        name = name,
                                        arguments = acc.arguments.toString().ifBlank { "{}" },
                                    )
                                }
                                emittedAny = true
                                emit(AiStreamEvent.Completed(AiTurnResult(content.toString(), calls, reasoning.toString(), usage)))
                            } else {
                                val rest = source.readUtf8()
                                val full = if (rest.isEmpty()) firstLine else firstLine + "\n" + rest
                                val obj = runCatching { JSONObject(full) }.getOrNull()
                                    ?: throw AppAiException("AI 服务返回了无法解析的响应")
                                if (obj.has("error")) {
                                    throw AppAiException(parseErrorDetail(obj.opt("error").toString()))
                                }
                                val usage = obj.optJSONObject("usage")?.let { parseUsage(it) } ?: AiUsage()
                                val choices = obj.optJSONArray("choices")
                                val msg = choices?.optJSONObject(0)?.optJSONObject("message")
                                    ?: throw AppAiException("AI 服务返回了空响应")
                                val text = extractContent(msg.opt("content"))
                                if (text.isNotEmpty()) {
                                    emittedAny = true
                                    emit(AiStreamEvent.TextDelta(text))
                                }
                                val reasoning = extractReasoning(msg)
                                if (reasoning.isNotEmpty()) {
                                    emittedAny = true
                                    emit(AiStreamEvent.ReasoningDelta(reasoning))
                                }
                                val calls = parseToolCalls(msg.optJSONArray("tool_calls"))
                                emittedAny = true
                                emit(AiStreamEvent.Completed(AiTurnResult(text, calls, reasoning, usage)))
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    call.cancel()
                    throw e
                } catch (e: AppAiException) {
                    throw e
                } catch (e: IOException) {
                    if (!currentCoroutineContext().isActive) {
                        call.cancel()
                        throw CancellationException("cancelled")
                    }
                    val message = "网络请求失败：${e.message ?: "请检查网络或接口地址"}"

                    if (!emittedAny && attempt + 1 < MAX_ATTEMPTS && System.currentTimeMillis() < deadline) {
                        retryableError = AppAiException(message)
                    } else {
                        throw AppAiException(message)
                    }
                }
                val pending = retryableError
                if (pending != null) {
                    attempt++
                    delay(RETRY_BASE_MS * (1L shl (attempt - 1)))
                    continue
                }
                break
            }
        } finally {
            cancelHandle?.dispose()
        }
    }.flowOn(Dispatchers.IO)

    private class ToolAccumulator {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()
    }

    private fun parseToolCalls(arr: JSONArray?): List<AiToolCall> {
        if (arr == null) return emptyList()
        val out = ArrayList<AiToolCall>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val fn = item.optJSONObject("function") ?: continue
            val name = fn.optString("name").trim()
            if (name.isEmpty()) continue
            val rawArgs = fn.opt("arguments")
            val args = when (rawArgs) {
                is String -> rawArgs
                is JSONObject -> rawArgs.toString()
                else -> "{}"
            }
            out.add(
                AiToolCall(
                    id = item.optString("id").ifBlank { "call_${System.currentTimeMillis().toString(36)}_$i" },
                    name = name,
                    arguments = args.ifBlank { "{}" },
                ),
            )
        }
        return out
    }

    private fun extractContent(value: Any?): String = when (value) {
        null, JSONObject.NULL -> ""
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                val part = value.optJSONObject(i)
                if (part != null) append(part.optString("text"))
                else append(value.optString(i))
            }
        }
        else -> value.toString()
    }

    private fun extractReasoning(delta: JSONObject): String {
        val raw = when {
            delta.has("reasoning_content") -> delta.opt("reasoning_content")
            delta.has("reasoning") -> delta.opt("reasoning")
            else -> null
        } ?: return ""
        return extractContent(raw)
    }

    private fun parseUsage(o: JSONObject): AiUsage = AiUsage(
        promptTokens = o.optInt("prompt_tokens", o.optInt("input_tokens", 0)),
        completionTokens = o.optInt("completion_tokens", o.optInt("output_tokens", 0)),
    )

    private fun buildMessages(messages: List<AiEngineMessage>): JSONArray {
        val arr = JSONArray()
        messages.forEach { m ->
            val obj = JSONObject().put("role", m.role)
            when (m.role) {
                "tool" -> {
                    obj.put("tool_call_id", m.toolCallId.orEmpty())
                    obj.put("content", m.content)
                }
                "assistant" -> {
                    if (m.content.isNotEmpty()) obj.put("content", m.content)
                    else obj.put("content", JSONObject.NULL)
                    if (m.toolCalls.isNotEmpty()) {
                        val calls = JSONArray()
                        m.toolCalls.forEach { tc ->
                            calls.put(
                                JSONObject()
                                    .put("id", tc.id)
                                    .put("type", "function")
                                    .put(
                                        "function",
                                        JSONObject()
                                            .put("name", tc.name)
                                            .put("arguments", tc.arguments),
                                    ),
                            )
                        }
                        obj.put("tool_calls", calls)
                    }
                }
                "user" -> {
                    if (m.imageDataUrls.isNotEmpty()) {
                        val parts = JSONArray()
                        if (m.content.isNotBlank()) {
                            parts.put(JSONObject().put("type", "text").put("text", m.content))
                        }
                        m.imageDataUrls.forEach { url ->
                            parts.put(
                                JSONObject()
                                    .put("type", "image_url")
                                    .put("image_url", JSONObject().put("url", url)),
                            )
                        }
                        obj.put("content", parts)
                    } else {
                        obj.put("content", m.content)
                    }
                }
                else -> obj.put("content", m.content)
            }
            arr.put(obj)
        }
        return arr
    }

    private fun buildTools(tools: List<AiTool>): JSONArray {
        val arr = JSONArray()
        tools.forEach { t ->
            arr.put(
                JSONObject()
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", t.name)
                            .put("description", t.description)
                            .put("parameters", t.parameters),
                    ),
            )
        }
        return arr
    }

    private fun parseErrorDetail(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val obj = JSONObject(raw)
            val err = obj.opt("error")
            when (err) {
                is JSONObject -> err.optString("message").ifBlank { raw }
                is String -> err
                else -> obj.optString("message").ifBlank { raw }
            }
        }.getOrElse { raw }.trim().take(400)
    }

    private fun httpErrorMessage(code: Int, detail: String): String {
        val base = when (code) {
            400 -> "请求参数有误，请检查模型名或平台配置"
            401 -> "Token 无效或已过期，请重新配置"
            402 -> "账户余额不足，请检查对应平台额度"
            403 -> "没有访问权限或当前网络/地区受限"
            404 -> "接口地址或模型不存在，请检查配置"
            408 -> "请求超时，请稍后重试"
            429 -> "请求过于频繁或额度已用尽，请稍后重试"
            in 500..599 -> "AI 平台服务暂时不可用（$code）"
            else -> "请求失败（HTTP $code）"
        }
        return if (detail.isBlank()) base else "$base：$detail"
    }
}
