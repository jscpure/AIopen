package com.pureai.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal class AppAiSessionStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("app_ai_sessions", Context.MODE_PRIVATE)

    fun activeSessionId(featureKey: String): String =
        prefs.getString(activeKey(featureKey), null).orEmpty()

    fun setActiveSessionId(featureKey: String, sessionId: String) {
        prefs.edit().putString(activeKey(featureKey), sessionId).apply()
    }

    fun loadSnapshot(featureKey: String, sessionId: String): AiConversationSnapshot? {
        val raw = prefs.getString(sessionKey(featureKey, sessionId), null).orEmpty()
        if (raw.isBlank()) return null
        return runCatching { decodeSnapshot(featureKey, JSONObject(raw)) }.getOrNull()
    }

    fun saveSnapshot(snapshot: AiConversationSnapshot) {
        if (snapshot.featureKey.isBlank() || snapshot.sessionId.isBlank()) return
        prefs.edit()
            .putString(sessionKey(snapshot.featureKey, snapshot.sessionId), encodeSnapshot(snapshot).toString())
            .apply()
        val meta = sessionMetas(snapshot.featureKey).toMutableList()
        val index = meta.indexOfFirst { it.sessionId == snapshot.sessionId }
        val preview = snapshot.messages.lastOrNull { it.role == AiChatRole.User }?.text.orEmpty()
        val updated = AiSessionMeta(
            sessionId = snapshot.sessionId,
            title = if (index >= 0 && meta[index].title.isNotBlank()) meta[index].title else {
                preview.take(18).ifBlank { "新对话" }
            },
            preview = preview.take(40),
            updatedAt = snapshot.updatedAt,
            pinned = index >= 0 && meta[index].pinned,
        )
        if (index >= 0) meta[index] = updated else meta.add(updated)
        saveMetas(snapshot.featureKey, meta)
    }

    fun sessionMetas(featureKey: String): List<AiSessionMeta> {
        val raw = prefs.getString(metaKey(featureKey), null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                AiSessionMeta(
                    sessionId = o.optString("id"),
                    title = o.optString("title"),
                    preview = o.optString("preview"),
                    updatedAt = o.optLong("updatedAt"),
                    pinned = o.optBoolean("pinned"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun deleteSession(featureKey: String, sessionId: String) {
        val metas = sessionMetas(featureKey).filterNot { it.sessionId == sessionId }
        prefs.edit()
            .remove(sessionKey(featureKey, sessionId))
            .putString(metaKey(featureKey), JSONArray().let { arr ->
                metas.forEach { m ->
                    arr.put(JSONObject()
                        .put("id", m.sessionId)
                        .put("title", m.title)
                        .put("preview", m.preview)
                        .put("updatedAt", m.updatedAt)
                        .put("pinned", m.pinned))
                }
                arr.toString()
            })
            .apply()
        if (activeSessionId(featureKey) == sessionId) {
            setActiveSessionId(featureKey, metas.firstOrNull()?.sessionId.orEmpty())
        }
    }

    fun setPinned(featureKey: String, sessionId: String, pinned: Boolean) {
        val metas = sessionMetas(featureKey).toMutableList()
        val index = metas.indexOfFirst { it.sessionId == sessionId }
        if (index < 0) return
        metas[index] = metas[index].copy(pinned = pinned)
        saveMetas(featureKey, metas)
    }

    fun renameSession(featureKey: String, sessionId: String, title: String) {
        val metas = sessionMetas(featureKey).toMutableList()
        val index = metas.indexOfFirst { it.sessionId == sessionId }
        if (index < 0) return
        metas[index] = metas[index].copy(title = title)
        saveMetas(featureKey, metas)
    }

    private fun saveMetas(featureKey: String, metas: List<AiSessionMeta>) {
        val arr = JSONArray()
        metas.sortedWith(compareByDescending<AiSessionMeta> { it.pinned }.thenByDescending { it.updatedAt })
            .forEach { m ->
                arr.put(JSONObject()
                    .put("id", m.sessionId)
                    .put("title", m.title)
                    .put("preview", m.preview)
                    .put("updatedAt", m.updatedAt)
                    .put("pinned", m.pinned))
            }
        prefs.edit().putString(metaKey(featureKey), arr.toString()).apply()
    }

    private fun encodeSnapshot(s: AiConversationSnapshot): JSONObject {
        val messages = JSONArray()
        s.messages.forEach { m ->
            val o = JSONObject()
                .put("id", m.id)
                .put("role", if (m.role == AiChatRole.User) "user" else "assistant")
                .put("text", m.text)
                .put("streaming", false)
                .put("error", m.error)
                .put("compacted", m.compacted)
            m.thinking?.let {
                o.put("thinking", JSONObject().put("text", it.text).put("complete", true))
            }
            if (m.latencyMs > 0L) o.put("latencyMs", m.latencyMs)
            if (m.interrupted) o.put("interrupted", true)
            m.usage?.let { u ->
                o.put(
                    "usage",
                    JSONObject()
                        .put("promptTokens", u.promptTokens)
                        .put("completionTokens", u.completionTokens),
                )
            }
            val toolCalls = JSONArray()
            m.toolCalls.forEach { c ->
                toolCalls.put(JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("label", c.label)
                    .put("status", c.status.name)
                    .put("arguments", c.arguments)
                    .put("subtitle", c.subtitle)
                    .put("result", c.result))
            }
            o.put("toolCalls", toolCalls)
            val atts = JSONArray()
            m.attachments.forEach { a ->
                atts.put(JSONObject()
                    .put("name", a.name)
                    .put("mime", a.mime)
                    .put("size", a.size)
                    .put("kind", a.kind.name))
            }
            o.put("attachments", atts)
            messages.put(o)
        }
        val history = JSONArray()
        s.engineHistory.forEach { h ->
            val o = JSONObject()
                .put("role", h.role)
                .put("content", h.content)
                .put("toolCallId", h.toolCallId.orEmpty())
                .put("reasoning", h.reasoning)
            val calls = JSONArray()
            h.toolCalls.forEach { c ->
                calls.put(JSONObject().put("id", c.id).put("name", c.name).put("arguments", c.arguments))
            }
            o.put("toolCalls", calls)
            history.put(o)
        }
        return JSONObject()
            .put("version", s.version)
            .put("featureKey", s.featureKey)
            .put("sessionId", s.sessionId)
            .put("idSeq", s.idSeq)
            .put("updatedAt", s.updatedAt)
            .put("summary", s.summary)
            .put("messages", messages)
            .put("history", history)
    }

    private fun decodeSnapshot(featureKey: String, o: JSONObject): AiConversationSnapshot {
        val messages = mutableListOf<AiChatMessage>()
        val ma = o.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until ma.length()) {
            val m = ma.optJSONObject(i) ?: continue
            val toolCalls = mutableListOf<AiToolCallUi>()
            val ca = m.optJSONArray("toolCalls") ?: JSONArray()
            for (j in 0 until ca.length()) {
                val c = ca.optJSONObject(j) ?: continue
                toolCalls.add(
                    AiToolCallUi(
                        id = c.optString("id"),
                        name = c.optString("name"),
                        label = c.optString("label"),
                        status = runCatching { AiToolCallStatus.valueOf(c.optString("status")) }
                            .getOrDefault(AiToolCallStatus.Done),
                        arguments = c.optString("arguments"),
                        subtitle = c.optString("subtitle"),
                        result = c.optString("result"),
                    ),
                )
            }
            val atts = mutableListOf<AiChatAttachment>()
            val aa = m.optJSONArray("attachments") ?: JSONArray()
            for (j in 0 until aa.length()) {
                val a = aa.optJSONObject(j) ?: continue
                atts.add(
                    AiChatAttachment(
                        name = a.optString("name"),
                        mime = a.optString("mime"),
                        size = a.optLong("size"),
                        kind = runCatching { AiAttachmentKind.valueOf(a.optString("kind")) }
                            .getOrDefault(AiAttachmentKind.File),
                    ),
                )
            }
            val thinking = m.optJSONObject("thinking")?.let {
                AiThinkingBlock(text = it.optString("text"), complete = true)
            }
            val usage = m.optJSONObject("usage")?.let { u ->
                AiUsage(
                    promptTokens = u.optInt("promptTokens"),
                    completionTokens = u.optInt("completionTokens"),
                )
            }
            messages.add(
                AiChatMessage(
                    id = m.optString("id"),
                    role = if (m.optString("role") == "user") AiChatRole.User else AiChatRole.Assistant,
                    text = m.optString("text"),
                    error = m.optBoolean("error"),
                    thinking = thinking,
                    toolCalls = toolCalls,
                    attachments = atts,
                    compacted = m.optBoolean("compacted"),
                    usage = usage,
                    latencyMs = m.optLong("latencyMs"),
                    interrupted = m.optBoolean("interrupted"),
                ),
            )
        }
        val history = mutableListOf<AiEngineMessage>()
        val ha = o.optJSONArray("history") ?: JSONArray()
        for (i in 0 until ha.length()) {
            val h = ha.optJSONObject(i) ?: continue
            val calls = mutableListOf<AiToolCall>()
            val ca = h.optJSONArray("toolCalls") ?: JSONArray()
            for (j in 0 until ca.length()) {
                val c = ca.optJSONObject(j) ?: continue
                calls.add(AiToolCall(c.optString("id"), c.optString("name"), c.optString("arguments")))
            }
            history.add(
                AiEngineMessage(
                    role = h.optString("role"),
                    content = h.optString("content"),
                    toolCalls = calls,
                    toolCallId = h.optString("toolCallId").ifBlank { null },
                    reasoning = h.optString("reasoning"),
                ),
            )
        }
        return AiConversationSnapshot(
            version = o.optInt("version", AiConversationSnapshot.VERSION),
            featureKey = featureKey,
            sessionId = o.optString("sessionId"),
            idSeq = o.optLong("idSeq"),
            messages = messages,
            engineHistory = history,
            summary = o.optString("summary"),
            updatedAt = o.optLong("updatedAt"),
        )
    }

    companion object {
        @Volatile
        private var instance: AppAiSessionStore? = null

        fun get(context: Context): AppAiSessionStore =
            instance ?: synchronized(this) {
                instance ?: AppAiSessionStore(context.applicationContext).also { instance = it }
            }

        private fun activeKey(featureKey: String) = "active_$featureKey"
        private fun metaKey(featureKey: String) = "metas_$featureKey"
        private fun sessionKey(featureKey: String, sessionId: String) = "session_${featureKey}_$sessionId"
    }
}
