package com.pureai.assistant

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class AppAiMemoryEntry(
    val id: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long,
)

internal enum class AppAiMemoryMutationResult {
    Ok,
    NotFound,
    Ambiguous,
}

internal object AppAiMemoryStore {
    const val MAX_CONTENT_CHARS = 300
    const val MAX_ENTRIES = 100
    private const val PREF_NAME = "app_ai_memory"
    private const val MAX_PROMPT_ENTRIES = 12
    private const val MAX_PROMPT_CHARS = 1_800

    val revision = mutableIntStateOf(0)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun key(featureKey: String) = "memories_$featureKey"

    fun list(context: Context, featureKey: String): List<AppAiMemoryEntry> {
        if (featureKey.isBlank()) return emptyList()
        val raw = prefs(context).getString(key(featureKey), null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching { decode(raw) }.getOrDefault(emptyList())
    }

    fun add(context: Context, featureKey: String, content: String): AppAiMemoryEntry? {
        val normalized = normalize(content)
        if (featureKey.isBlank() || normalized == null) return null
        synchronized(this) {
            val current = list(context, featureKey)
            current.firstOrNull { it.content == normalized }?.let { return it }
            if (current.size >= MAX_ENTRIES) return null
            val now = System.currentTimeMillis()
            val entry = AppAiMemoryEntry(
                id = "mem_${now}_${UUID.randomUUID().toString().take(8)}",
                content = normalized,
                createdAt = now,
                updatedAt = now,
            )
            save(context, featureKey, current + entry)
            return entry
        }
    }

    fun update(context: Context, featureKey: String, id: String, content: String): Boolean {
        val normalized = normalize(content)
        synchronized(this) {
            val current = list(context, featureKey)
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return false
            val updated = if (normalized == null) {
                current.filterIndexed { i, _ -> i != index }
            } else {
                current.mapIndexed { i, entry ->
                    if (i == index) entry.copy(content = normalized, updatedAt = System.currentTimeMillis())
                    else entry
                }
            }
            save(context, featureKey, updated)
            return true
        }
    }

    fun delete(context: Context, featureKey: String, id: String): Boolean {
        synchronized(this) {
            val current = list(context, featureKey)
            val updated = current.filterNot { it.id == id }
            if (updated.size == current.size) return false
            save(context, featureKey, updated)
            return true
        }
    }

    fun clear(context: Context, featureKey: String) {
        synchronized(this) {
            if (list(context, featureKey).isNotEmpty()) save(context, featureKey, emptyList())
        }
    }

    fun removeByText(context: Context, featureKey: String, oldText: String): AppAiMemoryMutationResult {
        val query = oldText.trim()
        if (query.isBlank()) return AppAiMemoryMutationResult.NotFound
        synchronized(this) {
            val current = list(context, featureKey)
            val matches = current.filter { query in it.content }
            if (matches.isEmpty()) return AppAiMemoryMutationResult.NotFound
            if (matches.size > 1 && matches.map { it.content }.distinct().size > 1) {
                return AppAiMemoryMutationResult.Ambiguous
            }
            val targetId = matches.first().id
            save(context, featureKey, current.filterNot { it.id == targetId })
            return AppAiMemoryMutationResult.Ok
        }
    }

    fun replaceByText(
        context: Context,
        featureKey: String,
        oldText: String,
        content: String,
    ): AppAiMemoryMutationResult {
        val query = oldText.trim()
        val normalized = normalize(content)
            ?: return AppAiMemoryMutationResult.NotFound
        if (query.isBlank()) return AppAiMemoryMutationResult.NotFound
        synchronized(this) {
            val current = list(context, featureKey)
            val matches = current.filter { query in it.content }
            if (matches.isEmpty()) return AppAiMemoryMutationResult.NotFound
            if (matches.size > 1 && matches.map { it.content }.distinct().size > 1) {
                return AppAiMemoryMutationResult.Ambiguous
            }
            val targetId = matches.first().id
            val updated = current.map { entry ->
                if (entry.id == targetId) {
                    entry.copy(content = normalized, updatedAt = System.currentTimeMillis())
                } else entry
            }
            save(context, featureKey, updated)
            return AppAiMemoryMutationResult.Ok
        }
    }

    fun promptBlock(context: Context, featureKey: String): String {
        val entries = list(context, featureKey).takeLast(MAX_PROMPT_ENTRIES)
        if (entries.isEmpty()) return ""
        val out = StringBuilder()
        for (entry in entries) {
            val line = "- " + entry.content.take(MAX_CONTENT_CHARS)
            if (out.isNotEmpty() && out.length + line.length + 1 > MAX_PROMPT_CHARS) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
        }
        return out.toString()
    }

    private fun save(context: Context, featureKey: String, entries: List<AppAiMemoryEntry>) {
        prefs(context).edit().putString(key(featureKey), encode(entries)).apply()
        revision.intValue++
    }

    private fun normalize(content: String): String? =
        content.trim().takeIf { it.isNotEmpty() }?.take(MAX_CONTENT_CHARS)

    private fun encode(entries: List<AppAiMemoryEntry>): String {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("content", entry.content)
                    .put("created_at", entry.createdAt)
                    .put("updated_at", entry.updatedAt),
            )
        }
        return JSONObject().put("memories", arr).toString()
    }

    private fun decode(raw: String): List<AppAiMemoryEntry> {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("memories") ?: return emptyList()
        val out = ArrayList<AppAiMemoryEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.opt(i) ?: continue
            val content = when (item) {
                is JSONObject -> item.optString("content").trim()
                is String -> item.trim()
                else -> ""
            }
            if (content.isBlank()) continue
            val obj = item as? JSONObject
            val now = System.currentTimeMillis()
            out.add(
                AppAiMemoryEntry(
                    id = obj?.optString("id")?.takeIf { it.isNotBlank() }
                        ?: "mem_${now}_$i",
                    content = content.take(MAX_CONTENT_CHARS),
                    createdAt = obj?.optLong("created_at", now) ?: now,
                    updatedAt = obj?.optLong("updated_at", now) ?: now,
                ),
            )
        }
        return out.distinctBy { it.content }.take(MAX_ENTRIES)
    }
}
