package com.pureai.assistant

import org.json.JSONArray
import org.json.JSONObject

internal fun propString(description: String): JSONObject =
    JSONObject().put("type", "string").put("description", description)

internal fun propEnum(description: String, values: List<String>): JSONObject =
    JSONObject()
        .put("type", "string")
        .put("description", description)
        .put("enum", JSONArray().apply { values.forEach { put(it) } })

internal fun jsonError(message: String): String =
    JSONObject().put("ok", false).put("error", message).toString()

internal fun propInt(description: String): JSONObject =
    JSONObject().put("type", "integer").put("description", description)

internal fun propBoolean(description: String): JSONObject =
    JSONObject().put("type", "boolean").put("description", description)

internal fun propStringArray(description: String): JSONObject =
    JSONObject()
        .put("type", "array")
        .put("description", description)
        .put("items", JSONObject().put("type", "string"))

internal fun JSONObject.optText(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).trim().takeIf { it.isNotEmpty() } else null
