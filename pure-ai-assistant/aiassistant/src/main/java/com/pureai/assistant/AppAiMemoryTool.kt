package com.pureai.assistant

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal fun appAiMemoryTool(context: Context, featureKey: String): AiTool {
    val appContext = context.applicationContext
    return AiTool(
        name = "memory",
        label = "记忆",
        description = "保存当前功能的长期记忆。action=add 新增；replace 用 old_text 唯一片段更新；remove 删除。" +
            "只存当前功能的稳定偏好、事实或明确要求，临时任务不记；内容精简，最多 ${AppAiMemoryStore.MAX_CONTENT_CHARS} 字。",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "action",
                        JSONObject()
                            .put("type", "string")
                            .put("enum", JSONArray().put("add").put("replace").put("remove")),
                    )
                    .put(
                        "content",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "记忆内容；add/replace 必填"),
                    )
                    .put(
                        "old_text",
                        JSONObject()
                            .put("type", "string")
                            .put("description", "replace/remove 必填：目标记忆中的唯一短片段"),
                    ),
            )
            .put("required", JSONArray().put("action")),
        execute = { args ->
            try {
                val action = args.optString("action").trim().lowercase()
                val content = args.optString("content").trim()
                val oldText = args.optString("old_text").trim()
                when (action) {
                    "add" -> {
                        if (content.isBlank()) {
                            memoryError("INVALID_ARGUMENTS", "add 需要 content")
                        } else {
                            val entry = AppAiMemoryStore.add(appContext, featureKey, content)
                            JSONObject()
                                .put("ok", entry != null)
                                .put("action", action)
                                .put("message", if (entry == null) "记忆数量已达上限" else "已保存到当前功能记忆")
                                .toString()
                        }
                    }

                    "replace" -> {
                        if (oldText.isBlank() || content.isBlank()) {
                            memoryError("INVALID_ARGUMENTS", "replace 需要 old_text 和 content")
                        } else {
                            memoryMutationJson(
                                AppAiMemoryStore.replaceByText(appContext, featureKey, oldText, content),
                                action,
                                oldText,
                            )
                        }
                    }

                    "remove" -> {
                        if (oldText.isBlank()) {
                            memoryError("INVALID_ARGUMENTS", "remove 需要 old_text")
                        } else {
                            memoryMutationJson(
                                AppAiMemoryStore.removeByText(appContext, featureKey, oldText),
                                action,
                                oldText,
                            )
                        }
                    }

                    else -> memoryError("INVALID_ARGUMENTS", "action 只能是 add/replace/remove")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                memoryError("SETTINGS_WRITE_FAILED", e.message ?: "记忆保存失败")
            }
        },
    )
}

private fun memoryMutationJson(
    result: AppAiMemoryMutationResult,
    action: String,
    oldText: String,
): String = when (result) {
    AppAiMemoryMutationResult.Ok -> JSONObject()
        .put("ok", true)
        .put("action", action)
        .toString()

    AppAiMemoryMutationResult.NotFound -> memoryError(
        "NOT_FOUND",
        "没有匹配「$oldText」的记忆",
    )

    AppAiMemoryMutationResult.Ambiguous -> memoryError(
        "AMBIGUOUS_MATCH",
        "有多条记忆匹配「$oldText」，请提供更精确的片段",
    )
}

private fun memoryError(code: String, message: String): String = JSONObject()
    .put("ok", false)
    .put("code", code)
    .put("error", message)
    .toString()
