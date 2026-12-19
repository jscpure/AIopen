package com.pureai.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier

internal fun appAiGlobalSystemPrompt(featurePrompt: String): String = buildString {
    append("你是一个应用内置的 AI 助手。用中文纯文本回答；先查实际状态再行动，能调用工具就直接调用，结论以工具结果为准。失败先换可行路径，仍失败如实说明。\n")
    append("涉及今天/明天/本周等相对日期，先按[当前时间]换算，不臆测日期。\n")
    append("长期偏好、事实或明确要求用 memory 工具保存；临时任务不记，不存敏感信息。内容精简；冲突时先 replace 更新。\n")
    if (featurePrompt.isNotBlank()) {
        append("[当前功能职责]\n").append(featurePrompt.trim()).append('\n')
    }
}

@Composable
fun AppAiAssistantContent(
    featureKey: String,
    systemPrompt: () -> String,
    tools: () -> List<AiTool>,
    intro: String,
    quickPrompts: List<String> = emptyList(),
    emptyTitle: String = "AI 助手",
    contextWindow: Int = 32_000,
    dynamicContext: (() -> String)? = null,
    captureDataSnapshot: (() -> String?)? = null,
    restoreDataSnapshot: (suspend (String) -> Boolean)? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val store = rememberAppAiConfigStore()
    val sessionStore = remember { AppAiSessionStore.get(store.appContext) }
    val currentSystemPrompt = rememberUpdatedState(systemPrompt)
    val currentTools = rememberUpdatedState(tools)
    val currentDynamicContext = rememberUpdatedState(dynamicContext)
    val currentCaptureDataSnapshot = rememberUpdatedState(captureDataSnapshot)
    val currentRestoreDataSnapshot = rememberUpdatedState(restoreDataSnapshot)
    val conversation = remember(featureKey, store, sessionStore) {
        AppAiConversationSessions.get(
            featureKey = featureKey,
            store = store,
            sessionStore = sessionStore,
            contextWindow = contextWindow,
            specFactory = {
                AiAgentSpec(
                    systemPrompt = {
                        buildString {
                            append(currentSystemPrompt.value())
                            append("\n\n").append(appAiCurrentTimeContext())
                            val extra = currentDynamicContext.value?.invoke().orEmpty()
                            if (extra.isNotBlank()) {
                                append("\n\n[当前功能实时数据]\n")
                                append(extra.trim())
                            }
                            val memory = AppAiMemoryStore.promptBlock(store.appContext, featureKey)
                            if (memory.isNotBlank()) {
                                append("\n\n[当前功能长期记忆]\n")
                                append(memory)
                            }
                        }
                    },
                    tools = {
                        currentTools.value() + appAiMemoryTool(store.appContext, featureKey)
                    },
                    contextWindow = contextWindow,
                    captureDataSnapshot = if (captureDataSnapshot != null) {
                        { currentCaptureDataSnapshot.value?.invoke() }
                    } else null,
                    restoreDataSnapshot = if (restoreDataSnapshot != null) {
                        { snapshot -> currentRestoreDataSnapshot.value?.invoke(snapshot) ?: false }
                    } else null,
                )
            },
        )
    }
    AppAiChatContent(
        conversation = conversation,
        intro = intro,
        quickPrompts = quickPrompts,
        emptyTitle = emptyTitle,
        onBack = onBack,
        modifier = modifier,
    )
}

internal fun appAiCurrentTimeContext(): String {
    val now = java.util.Date()
    val time = java.text.SimpleDateFormat("yyyy年M月d日 EEEE HH:mm", java.util.Locale.CHINA).format(now)
    return "[当前时间] $time"
}

internal object AppAiConversationSessions {
    private val sessions = LinkedHashMap<String, AppAiConversation>()

    fun get(
        featureKey: String,
        store: AppAiConfigStore,
        sessionStore: AppAiSessionStore,
        contextWindow: Int,
        specFactory: () -> AiAgentSpec,
    ): AppAiConversation =
        sessions.getOrPut(featureKey) {
            AppAiConversation(featureKey, specFactory(), store, sessionStore)
        }
}
