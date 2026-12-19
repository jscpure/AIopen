package com.pureai.assistant

import org.json.JSONObject

internal fun tool(
    name: String,
    label: String,
    description: String,
    parameters: JSONObject,
    block: suspend (JSONObject) -> String,
): AiTool = AiTool(
    name = name,
    label = label,
    description = description,
    parameters = parameters,
    execute = { args ->
        try {
            block(args)
        } catch (e: Exception) {
            jsonError(e.message ?: "执行失败")
        }
    },
)
