package com.pureai.assistant

import org.json.JSONArray
import org.json.JSONObject

internal fun schemaObject(
    required: List<String> = emptyList(),
    properties: Map<String, JSONObject> = emptyMap(),
): JSONObject {
    val props = JSONObject()
    properties.forEach { (key, value) -> props.put(key, value) }
    return JSONObject()
        .put("type", "object")
        .put("properties", props)
        .put("required", JSONArray().apply { required.forEach { put(it) } })
}
