package com.pureai.assistant.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.pureai.assistant.AppAiAssistantContent

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                AppAiAssistantContent(
                    featureKey = "demo",
                    systemPrompt = { "你是一个示例应用内置的 AI 助手。" },
                    tools = { emptyList() },
                    intro = "可以直接提问，也可以让我读取图片、文档或音频信息。",
                    quickPrompts = listOf(
                        "把一句话介绍改写成三条要点",
                        "解释一下什么是 SSE 流式输出",
                    ),
                    onBack = { finish() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
