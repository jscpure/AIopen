package com.pureai.assistant

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

private const val AI_MAX_ATTACHMENTS = 6
private const val AI_MAX_IMAGE_BYTES = 6 * 1024 * 1024
private const val AI_MAX_TEXT_BYTES = 2 * 1024 * 1024
private const val AI_COMPACT_RATIO = 0.70f
private const val AI_KEEP_TURNS = 2
private const val AI_TOOL_RESULT_MAX_CHARS = 2000
private const val AI_CHANGE_UNDO_MAX = 10

private val AI_TEXT_MIME_TYPES = setOf(
    "application/json",
    "application/xml",
    "application/javascript",
    "application/x-javascript",
    "application/x-yaml",
    "application/yaml",
    "application/csv",
    "application/sql",
    "application/x-sh",
    "application/toml",
    "application/x-ndjson",
)

private val AI_TEXT_EXTENSIONS = setOf(
    "txt", "md", "markdown", "json", "csv", "tsv", "xml", "yaml", "yml", "ini", "conf", "log",
    "kt", "kts", "java", "js", "ts", "jsx", "tsx", "html", "htm", "css", "py", "sh", "sql",
    "properties", "gradle", "toml", "c", "h", "cpp", "cc", "hpp", "cs", "go", "rs", "rb", "php",
    "swift", "vue", "srt", "vtt", "ass", "tex", "bat", "cmd", "ps1", "env", "gitignore",
)

private val AI_DOCUMENT_EXTENSIONS = setOf(
    "pdf", "xlsx", "xlsm", "xls", "xlsb", "docx", "doc", "pptx", "ppt", "rtf", "odt", "ods", "odp", "epub",
)

private val AI_DOCUMENT_MIMES = setOf(
    "application/pdf",
    "application/vnd.ms-excel",
    "application/vnd.ms-excel.sheet.macroenabled.12",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.ms-powerpoint",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/rtf",
    "application/vnd.oasis.opendocument.text",
    "application/vnd.oasis.opendocument.spreadsheet",
    "application/vnd.oasis.opendocument.presentation",
    "application/epub+zip",
)

private data class AiResolvedAttachment(
    val info: AiChatAttachment,
    val imageDataUrl: String? = null,
    val textBlock: String = "",
)

internal class AppAiConversation(
    private val featureKey: String,
    private val spec: AiAgentSpec,
    private val configStore: AppAiConfigStore,
    private val sessionStore: AppAiSessionStore,
) {
    val messages = mutableStateListOf<AiChatMessage>()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeSendJob: Job? = null

    private data class LastTurn(
        val userMessageId: String,
        val rawInput: String,
        val attachments: List<AiPendingAttachment>,

        val turnUserIndex: Int,
    )
    private var lastTurn: LastTurn? = null

    var canRegenerate by mutableStateOf(false)
        private set

    var isRunning by mutableStateOf(false)
        private set

    var contextInfo by mutableStateOf<AiContextInfo?>(null)
        private set

    var canUndoChange by mutableStateOf(false)
        private set

    private data class AiChangeUndo(val before: String, val after: String, val label: String)
    private val changeUndoStack = ArrayDeque<AiChangeUndo>()

    private fun captureChangeSnapshot(): String? {
        val cap = spec.captureDataSnapshot ?: return null
        if (spec.restoreDataSnapshot == null) return null
        return runCatching { cap() }.getOrNull()
    }

    private fun pushChangeUndo(before: String, after: String, label: String) {
        changeUndoStack.addLast(AiChangeUndo(before = before, after = after, label = label))
        while (changeUndoStack.size > AI_CHANGE_UNDO_MAX) changeUndoStack.removeFirst()
        canUndoChange = true
    }

    suspend fun undoLastChange(): String? {
        if (isRunning) return "AI 正在回复中，请稍后再撤销"
        val restore = spec.restoreDataSnapshot ?: return "当前功能不支持撤销"
        val entry = changeUndoStack.lastOrNull() ?: return "没有可撤销的 AI 改动"
        val current = captureChangeSnapshot() ?: return "无法读取当前数据，撤销失败"
        if (current != entry.after) {
            return "数据在 AI 改动后已被修改过，无法安全撤销那次改动"
        }
        val ok = runCatching { restore(entry.before) }.getOrDefault(false)
        if (!ok) return "撤销失败，请稍后重试"
        changeUndoStack.removeLast()
        canUndoChange = changeUndoStack.isNotEmpty()
        messages.add(
            AiChatMessage(
                id = nextId(),
                role = AiChatRole.Assistant,
                text = "已撤销上次 AI 对功能的修改，数据已恢复到操作前。",
            ),
        )
        history.add(
            AiEngineMessage(
                role = "assistant",
                content = "[系统提示] 用户点击了「撤销上次 AI 改动」，功能数据已恢复到那次修改前的状态。",
            ),
        )
        persist()
        return null
    }

    private val history = mutableListOf<AiEngineMessage>()
    private var idSeq = 0L
    private var sessionId: String = ""
    private var summary: String = ""
    private var compactedFlag = false

    init {
        restoreOrCreate()
    }

    fun currentSessionId(): String = sessionId

    fun sessions(): List<AiSessionMeta> = sessionStore.sessionMetas(featureKey)

    private fun restoreOrCreate() {
        val active = sessionStore.activeSessionId(featureKey)
        val snapshot = if (active.isNotBlank()) sessionStore.loadSnapshot(featureKey, active) else null
        if (snapshot != null) {
            applySnapshot(snapshot)
        } else {
            resetSession(newId = true)
        }
    }

    fun switchModel(newModel: String) {
        if (isRunning || newModel.isBlank()) return
        val c = configStore.config
        val target = newModel.trim()
        if (c.model == target) return
        val targetKey = configStore.apiKeyForModel(target)
        configStore.save(c.copy(model = target, apiKey = targetKey))
    }

    private fun applySnapshot(s: AiConversationSnapshot) {
        sessionId = s.sessionId
        idSeq = s.idSeq
        summary = s.summary
        messages.clear()
        messages.addAll(s.messages.map { it.copy(streaming = false) })
        history.clear()
        history.addAll(s.engineHistory)
        compactedFlag = false
        lastTurn = null
        canRegenerate = false
        refreshContextInfo()
    }

    fun newSession() {
        if (isRunning) return
        resetSession(newId = true)
    }

    fun switchSession(id: String) {
        if (isRunning || id.isBlank() || id == sessionId) return
        val snapshot = sessionStore.loadSnapshot(featureKey, id) ?: return
        applySnapshot(snapshot)
        sessionStore.setActiveSessionId(featureKey, id)
    }

    fun deleteSession(id: String) {
        if (isRunning) return
        sessionStore.deleteSession(featureKey, id)
        if (id == sessionId) {
            val remaining = sessionStore.sessionMetas(featureKey)
            if (remaining.isNotEmpty()) {
                switchSession(remaining.first().sessionId)
            } else {
                resetSession(newId = true)
            }
        }
    }

    fun togglePin(id: String) {
        val meta = sessions().firstOrNull { it.sessionId == id } ?: return
        sessionStore.setPinned(featureKey, id, !meta.pinned)
    }

    fun sessionText(id: String): String {
        val msgs = if (id == sessionId) {
            messages.toList()
        } else {
            sessionStore.loadSnapshot(featureKey, id)?.messages.orEmpty()
        }
        return buildString {
            msgs.forEach { m ->
                if (m.compacted) return@forEach
                append(if (m.role == AiChatRole.User) "我：" else "AI：")
                append(m.text)
                append('\n')
            }
        }.trimEnd()
    }

    fun renameSession(id: String, title: String) {
        if (title.isBlank()) return
        sessionStore.renameSession(featureKey, id, title.trim())
    }

    private fun resetSession(newId: Boolean) {
        messages.clear()
        history.clear()
        summary = ""
        idSeq = 0
        compactedFlag = false
        lastTurn = null
        canRegenerate = false
        if (newId || sessionId.isBlank()) {
            sessionId = "s_${System.currentTimeMillis().toString(36)}_${(Math.random() * 1_000_000).toInt()}"
        }
        sessionStore.setActiveSessionId(featureKey, sessionId)
        refreshContextInfo()

    }

    private fun persist() {
        sessionStore.saveSnapshot(
            AiConversationSnapshot(
                featureKey = featureKey,
                sessionId = sessionId,
                idSeq = idSeq,
                messages = messages.toList().map { it.copy(streaming = false) },
                engineHistory = history.toList(),
                summary = summary,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun clear() {
        if (isRunning) return
        lastTurn = null
        canRegenerate = false
        sessionStore.deleteSession(featureKey, sessionId)
        resetSession(newId = true)
    }

    private fun nextId(): String {
        idSeq += 1
        return "ai_${System.currentTimeMillis().toString(36)}_$idSeq"
    }

    private fun addUser(text: String, attachments: List<AiChatAttachment> = emptyList()): String {
        val id = nextId()
        messages.add(
            AiChatMessage(
                id = id,
                role = AiChatRole.User,
                text = text,
                attachments = attachments,
            ),
        )
        return id
    }

    private fun addAssistantError(text: String) {
        messages.add(
            AiChatMessage(
                id = nextId(),
                role = AiChatRole.Assistant,
                text = text,
                error = true,
            ),
        )
    }

    private fun updateMessage(id: String, transform: (AiChatMessage) -> AiChatMessage) {
        val index = messages.indexOfFirst { it.id == id }
        if (index >= 0) {
            messages[index] = transform(messages[index])
        }
    }

    private fun updateToolCall(id: String, callId: String, status: AiToolCallStatus, result: String) {
        updateMessage(id) { msg ->
            msg.copy(
                toolCalls = msg.toolCalls.map { call ->
                    if (call.id == callId) call.copy(status = status, result = result) else call
                },
            )
        }
    }

    private fun stopActiveUi(interrupted: Boolean = false) {
        val active = messages.lastOrNull { it.streaming || it.toolCalls.any { call -> call.status == AiToolCallStatus.Running } }
        if (active != null) {
            updateMessage(active.id) { msg ->
                val markInterrupted = interrupted && !msg.error
                msg.copy(
                    streaming = false,
                    interrupted = msg.interrupted || markInterrupted,
                    thinking = msg.thinking?.copy(complete = true),
                    toolCalls = msg.toolCalls.map { call ->
                        if (call.status == AiToolCallStatus.Running) {
                            call.copy(status = AiToolCallStatus.Failed, result = "已停止")
                        } else {
                            call
                        }
                    },
                )
            }
        }
        persist()
    }

    private fun estimateTextTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        for (ch in text) {
            val code = ch.code
            if (code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF ||
                code in 0x3000..0x303F || code in 0xFF00..0xFFEF
            ) {
                cjk++
            }
        }
        val other = text.length - cjk
        return cjk + (other + 3) / 4
    }

    private fun fixedRequestTokens(): Int {
        val system = runCatching { appAiGlobalSystemPrompt(spec.systemPrompt()) }
            .getOrDefault("")
        val tools = runCatching { spec.tools() }.getOrDefault(emptyList()).sumOf {
            estimateTextTokens(it.description) + estimateTextTokens(it.parameters.toString())
        }
        return estimateTextTokens(system) + tools
    }

    private fun estimateTokens(
        list: List<AiEngineMessage>,
        fixedTokens: Int = fixedRequestTokens(),
    ): Int = fixedTokens + list.sumOf {
        estimateTextTokens(it.content) + estimateTextTokens(it.reasoning) + it.imageDataUrls.size * 512
    }

    private fun effectiveWindow(): Int {
        val fromConfig = configStore.config.contextWindow
        return if (fromConfig > 0) fromConfig else spec.contextWindow
    }

    private fun refreshContextInfo() {
        val window = effectiveWindow()
        contextInfo = if (window > 0) {
            AiContextInfo(estimateTokens(history), window, compactedFlag)
        } else {
            null
        }
    }

    private fun trimHistoryToBudget(config: AppAiConfig) {
        val window = effectiveWindow()
        if (window <= 0) return
        val budget = (window - outputReserve(config, window) - 512).coerceAtLeast(window / 4)
        val fixed = fixedRequestTokens()
        var trimmed = false
        while (history.size > 1 && estimateTokens(history, fixed) > budget) {
            val first = history[0]

            if (first.role == "tool" || first.toolCalls.isNotEmpty()) break
            history.removeAt(0)
            trimmed = true
        }
        if (trimmed) compactedFlag = true
        refreshContextInfo()
    }

    private fun serializeHistory(): String = buildString {
        history.forEach { h ->
            when (h.role) {
                "user" -> append("[用户]: ").append(h.content)
                "assistant" -> {
                    append("[助手]: ").append(h.content)
                    if (h.toolCalls.isNotEmpty()) {
                        append("\n[工具调用]: ").append(
                            h.toolCalls.joinToString { "${it.name}(${it.arguments})" },
                        )
                    }
                }
                "tool" -> append("[工具结果]: ").append(h.content.take(AI_TOOL_RESULT_MAX_CHARS))
            }
            append("\n\n")
        }
    }.take(12_000)

    private fun outputReserve(config: AppAiConfig, window: Int): Int {
        val maxOut = config.maxTokens.takeIf { it > 0 } ?: config.preset.maxTokens
        return maxOut.coerceIn(0, window / 2)
    }

    private suspend fun compactIfNeeded(config: AppAiConfig) {
        val window = effectiveWindow()
        if (window <= 0 || history.size < 4) return

        val threshold = minOf(
            window * AI_COMPACT_RATIO,
            (window - outputReserve(config, window)) * AI_COMPACT_RATIO,
        ).coerceAtLeast(1f)
        val fixed = fixedRequestTokens()
        if (estimateTokens(history, fixed) < threshold) return

        val previous = summary
        val conversationText = serializeHistory()
        val system = "你是对话摘要助手。把下面的对话压缩成结构化摘要，保留：目标、约束与偏好、已完成事项、进行中事项、关键决定、下一步。只输出摘要正文，不要回应对话里的问题。"
        val user = buildString {
            if (previous.isNotBlank()) append("<上一轮摘要>\n").append(previous).append("\n</上一轮摘要>\n\n")
            append("新的对话：\n").append(conversationText)
        }
        val messagesForSummary = listOf(
            AiEngineMessage(role = "system", content = system),
            AiEngineMessage(role = "user", content = user),
        )
        val sb = StringBuilder()
        AppAiClient.streamChat(config, messagesForSummary, emptyList()).collect { event ->
            when (event) {
                is AiStreamEvent.TextDelta -> sb.append(event.text)
                is AiStreamEvent.Completed -> if (sb.isEmpty()) sb.append(event.result.content)
                else -> Unit
            }
        }
        val newSummary = sb.toString().trim()
        if (newSummary.isEmpty()) return

        val keep = history.takeLast(AI_KEEP_TURNS * 2)
        history.clear()
        summary = newSummary
        history.add(AiEngineMessage(role = "user", content = "[对话摘要]\n$newSummary"))
        history.add(AiEngineMessage(role = "assistant", content = "已了解，我会基于以上摘要继续。"))
        history.addAll(keep)
        compactedFlag = true

        messages.add(
            0,
            AiChatMessage(
                id = nextId(),
                role = AiChatRole.Assistant,
                text = newSummary,
                compacted = true,
            ),
        )
        refreshContextInfo()
        persist()
    }

    fun launchSend(
        text: String,
        attachments: List<AiPendingAttachment> = emptyList(),
        preservedUserMessageId: String? = null,
    ) {
        if (isRunning || activeSendJob?.isActive == true) return
        val job = appScope.launch { send(text, attachments, preservedUserMessageId) }
        activeSendJob = job
        job.invokeOnCompletion { if (activeSendJob === job) activeSendJob = null }
    }

    fun stopSend() {
        activeSendJob?.cancel()
        activeSendJob = null
    }

    fun regenerateLast() {
        if (isRunning || activeSendJob?.isActive == true || !canRegenerate) return
        val last = lastTurn ?: return
        val uiUserIndex = messages.indexOfLast { it.id == last.userMessageId }
        if (uiUserIndex < 0) return
        if (last.rawInput.isEmpty() && last.attachments.isEmpty()) return
        if (!configStore.config.configured) {
            addAssistantError("还没有配置 AI 平台 Token，请先点右上角设置完成配置。")
            return
        }
        if (last.turnUserIndex >= 0) {

            if (last.turnUserIndex !in history.indices || history[last.turnUserIndex].role != "user") return
            if (history.size > last.turnUserIndex) {
                history.subList(last.turnUserIndex, history.size).clear()
            }
        }

        while (messages.size > uiUserIndex + 1) {
            messages.removeAt(messages.lastIndex)
        }
        lastTurn = null
        canRegenerate = false
        launchSend(last.rawInput, last.attachments, preservedUserMessageId = last.userMessageId)
    }

    private fun restorePreservedRetry(
        preservedUserMessageId: String?,
        rawInput: String,
        attachments: List<AiPendingAttachment>,
    ) {
        if (preservedUserMessageId == null) return
        if (messages.none { it.id == preservedUserMessageId }) return
        lastTurn = LastTurn(
            userMessageId = preservedUserMessageId,
            rawInput = rawInput,
            attachments = attachments.toList(),
            turnUserIndex = -1,
        )
        canRegenerate = true
    }

    suspend fun send(
        raw: String,
        attachments: List<AiPendingAttachment> = emptyList(),
        preservedUserMessageId: String? = null,
    ) {
        val input = raw.trim()
        if ((input.isEmpty() && attachments.isEmpty()) || isRunning) return
        val config = configStore.config
        if (!config.configured) {
            addAssistantError("还没有配置 AI 平台 Token，请先点右上角设置完成配置。")
            return
        }
        lastTurn = null
        canRegenerate = false

        val historyMark = history.size
        val messageMark = messages.size

        val changeSnapshotBefore = captureChangeSnapshot()
        val attachmentsUseImage = attachments.any {
            it.kind == AiAttachmentKind.Image || it.mime.lowercase(Locale.US).startsWith("image/")
        }

        val windowTokens = (config.contextWindow.takeIf { it > 0 } ?: 32_000).coerceAtLeast(8_000)
        val docCount = attachments.count {
            !(it.kind == AiAttachmentKind.Image || it.mime.lowercase(Locale.US).startsWith("image/"))
        }.coerceAtLeast(1)
        val parseCharLimit = ((windowTokens * 0.45f) / docCount).toInt().coerceIn(5_000, 60_000)
        isRunning = true
        var turnRecorded = false
        try {
            val resolved = resolveAttachments(attachments, parseCharLimit)
            val userUiId = if (preservedUserMessageId != null && messages.any { it.id == preservedUserMessageId }) {
                preservedUserMessageId
            } else {
                addUser(input, resolved.map { it.info })
            }
            val attachmentText = resolved
                .map { it.textBlock }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
            val historyText = buildString {
                if (input.isNotEmpty()) append(input)
                if (attachmentText.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append(attachmentText)
                }
                if (isEmpty()) append("请查看我上传的内容。")
            }
            history.add(
                AiEngineMessage(
                    role = "user",
                    content = historyText,
                    imageDataUrls = resolved.mapNotNull { it.imageDataUrl },
                ),
            )

            lastTurn = LastTurn(
                userMessageId = userUiId,
                rawInput = input,
                attachments = attachments.toList(),
                turnUserIndex = history.lastIndex,
            )
            turnRecorded = true
            canRegenerate = true

            compactIfNeeded(config)
            trimHistoryToBudget(config)

            lastTurn = lastTurn?.copy(turnUserIndex = history.lastIndex)

            var round = 0
            while (true) {
                if (round > spec.maxToolRounds) {
                    addAssistantError("工具调用轮次过多，已停止。请把需求拆开再说一次。")
                    break
                }

                val tools = spec.tools()
                val assistantId = nextId()
                messages.add(
                    AiChatMessage(
                        id = assistantId,
                        role = AiChatRole.Assistant,
                        streaming = true,
                    ),
                )

                val requestMessages = ArrayList<AiEngineMessage>(history.size + 1)
                requestMessages.add(
                    AiEngineMessage(
                        role = "system",
                        content = appAiGlobalSystemPrompt(spec.systemPrompt()),
                    ),
                )
                requestMessages.addAll(history)
                refreshContextInfo()

                var streamedText = ""
                var streamedReasoning = ""
                var turnResult: AiTurnResult? = null
                val turnStartMs = System.currentTimeMillis()
                AppAiClient.streamChat(config, requestMessages, tools).collect { event ->
                    when (event) {
                        is AiStreamEvent.TextDelta -> {
                            streamedText += event.text
                            updateMessage(assistantId) { it.copy(text = streamedText, streaming = true) }
                        }
                        is AiStreamEvent.ReasoningDelta -> {
                            streamedReasoning += event.text
                            updateMessage(assistantId) {
                                it.copy(thinking = AiThinkingBlock(streamedReasoning, complete = false))
                            }
                        }
                        is AiStreamEvent.Completed -> turnResult = event.result
                    }
                }

                val turn = turnResult
                if (turn == null) {
                    updateMessage(assistantId) { it.copy(streaming = false, error = true, text = "AI 服务没有返回结果") }
                    break
                }
                val finalText = turn.content.ifEmpty { streamedText }
                val finalReasoning = turn.reasoning.ifBlank { streamedReasoning }
                val toolUi = turn.toolCalls.map { tc ->
                    val tool = tools.firstOrNull { it.name == tc.name }
                    AiToolCallUi(
                        id = tc.id,
                        name = tc.name,
                        label = tool?.label ?: tc.name,
                        status = AiToolCallStatus.Running,
                        arguments = tc.arguments,
                        subtitle = toolSubtitle(tc.name, tc.arguments),
                    )
                }
                updateMessage(assistantId) {
                    it.copy(
                        text = finalText,
                        streaming = false,
                        thinking = if (finalReasoning.isNotBlank()) AiThinkingBlock(finalReasoning, true) else null,
                        toolCalls = toolUi,
                        usage = turn.usage.takeIf { u -> u.totalTokens > 0 },
                        latencyMs = System.currentTimeMillis() - turnStartMs,
                    )
                }
                history.add(
                    AiEngineMessage(
                        role = "assistant",
                        content = finalText,
                        toolCalls = turn.toolCalls,
                        reasoning = finalReasoning,
                    ),
                )
                compactedFlag = false
                refreshContextInfo()
                persist()

                if (turn.toolCalls.isEmpty()) break

                for (tc in turn.toolCalls) {
                    val tool = tools.firstOrNull { it.name == tc.name }
                    if (tool == null) {
                        val result = JSONObject()
                            .put("ok", false)
                            .put("error", "未知工具：${tc.name}")
                            .toString()
                        updateToolCall(assistantId, tc.id, AiToolCallStatus.Failed, result)
                        history.add(AiEngineMessage(role = "tool", content = result, toolCallId = tc.id))
                        continue
                    }
                    val argsObj = runCatching { JSONObject(tc.arguments.ifBlank { "{}" }) }.getOrElse { null }
                    val resultText: String
                    val failed: Boolean
                    if (argsObj == null) {
                        resultText = JSONObject().put("ok", false).put("error", "工具参数不是合法 JSON").toString()
                        failed = true
                    } else {
                        val outcome = runCatching { tool.execute(argsObj) }

                        val cancellation = outcome.exceptionOrNull() as? CancellationException
                        if (cancellation != null) throw cancellation
                        if (outcome.isSuccess) {
                            resultText = outcome.getOrNull().orEmpty().ifBlank { "{\"ok\":true}" }
                            failed = false
                        } else {
                            resultText = JSONObject()
                                .put("ok", false)
                                .put("error", outcome.exceptionOrNull()?.message ?: "工具执行失败")
                                .toString()
                            failed = true
                        }
                    }
                    updateToolCall(
                        assistantId,
                        tc.id,
                        if (failed) AiToolCallStatus.Failed else AiToolCallStatus.Done,
                        resultText,
                    )
                    history.add(AiEngineMessage(role = "tool", content = resultText, toolCallId = tc.id))
                    persist()
                }
                round += 1
            }
        } catch (e: CancellationException) {
            stopActiveUi(interrupted = true)
            if (history.size > historyMark) history.subList(historyMark, history.size).clear()
            if (turnRecorded) {
                lastTurn = lastTurn?.copy(turnUserIndex = -1)
                canRegenerate = true
            } else {
                restorePreservedRetry(preservedUserMessageId, input, attachments)
            }

            var marked = false
            for (i in messages.lastIndex downTo messageMark) {
                val m = messages[i]
                if (m.role == AiChatRole.Assistant && m.streaming && !m.error && !marked) {
                    messages[i] = m.copy(streaming = false, interrupted = true)
                    marked = true
                }
            }
            persist()
            throw e
        } catch (e: AppAiException) {
            stopActiveUi()
            if (history.size > historyMark) history.subList(historyMark, history.size).clear()
            if (turnRecorded) {
                lastTurn = lastTurn?.copy(turnUserIndex = -1)
                canRegenerate = true
            } else {
                restorePreservedRetry(preservedUserMessageId, input, attachments)
            }
            val detail = e.message ?: "请求失败"
            val friendly = if (attachmentsUseImage) aiVisionErrorGuidance(config.model, detail) else null
            addAssistantError(friendly ?: detail)
            persist()
        } catch (e: Exception) {
            stopActiveUi()
            if (history.size > historyMark) history.subList(historyMark, history.size).clear()
            if (turnRecorded) {
                lastTurn = lastTurn?.copy(turnUserIndex = -1)
                canRegenerate = true
            } else {
                restorePreservedRetry(preservedUserMessageId, input, attachments)
            }
            addAssistantError(e.message ?: "请求失败，请稍后重试")
            persist()
        } finally {
            isRunning = false
            refreshContextInfo()
            if (changeSnapshotBefore != null) {
                val changeSnapshotAfter = captureChangeSnapshot()
                if (changeSnapshotAfter != null && changeSnapshotAfter != changeSnapshotBefore) {
                    val label = input.take(24).ifBlank { "本次请求" }
                    pushChangeUndo(changeSnapshotBefore, changeSnapshotAfter, label)
                }
            }
        }
    }

    private fun toolSubtitle(name: String, arguments: String): String {
        val obj = runCatching { JSONObject(arguments.ifBlank { "{}" }) }.getOrNull() ?: return ""
        val keys = when {
            name.startsWith("app_") -> listOf("query", "url", "title", "page", "name")
            name.contains("intent", true) -> listOf("ui_intent")
            name in setOf("open_uri", "launch_app") -> listOf("uri", "url", "name", "package_name", "app")
            name.contains("search", true) -> listOf("query", "keyword")
            name.contains("notify", true) -> listOf("content", "title")
            name.contains("memory", true) -> listOf("content", "query")
            else -> listOf("query", "name", "path", "title", "content")
        }
        for (key in keys) {
            val value = obj.opt(key)?.toString().orEmpty().trim()
            if (value.isNotBlank()) {
                return value.replace(Regex("\\s+"), " ").take(60)
            }
        }
        return ""
    }

    private suspend fun resolveAttachments(
        attachments: List<AiPendingAttachment>,
        charLimit: Int,
    ): List<AiResolvedAttachment> {
        if (attachments.isEmpty()) return emptyList()
        if (attachments.size > AI_MAX_ATTACHMENTS) {
            throw IllegalArgumentException("一次最多上传 $AI_MAX_ATTACHMENTS 个附件")
        }
        val limit = charLimit.coerceIn(5_000, 60_000)
        return withContext(Dispatchers.IO) {
            attachments.map { resolveAttachment(it, limit) }
        }
    }

    private suspend fun resolveAttachment(att: AiPendingAttachment, charLimit: Int): AiResolvedAttachment {
        val info = AiChatAttachment(name = att.name, mime = att.mime, size = att.size, kind = att.kind)
        val resolver = configStore.appContext.contentResolver
        val uri = Uri.parse(att.uri)
        val mimeLower = att.mime.lowercase(Locale.US)
        if (isAudioAttachment(att.name, att.mime)) {
            val parsed = parseAiAudio(
                configStore.appContext, uri, att.name, att.mime, att.size, charLimit,
            )
            if (parsed.error != null) throw IllegalArgumentException(parsed.error)
            val body = buildString {
                append("【音频附件：${att.name}")
                if (att.mime.isNotBlank()) append("，${att.mime}")
                append("，${parsed.label}】\n")
                append(parsed.content)
                if (parsed.note.isNotBlank()) append("\n（${parsed.note}）")
            }
            return AiResolvedAttachment(info = info, textBlock = body)
        }
        if (att.kind == AiAttachmentKind.Image || mimeLower.startsWith("image/")) {
            val bytes = resolver.openInputStream(uri)?.use { readBytesLimited(it, AI_MAX_IMAGE_BYTES) }
                ?: throw IllegalArgumentException("无法读取图片：${att.name}")
            if (bytes.size > AI_MAX_IMAGE_BYTES) {
                throw IllegalArgumentException("图片「${att.name}」超过 6MB，请压缩后再发送")
            }

            val model = configStore.config.model
            if (aiModelVisionSupport(model) == false) {
                val ocr = ocrAiImage(configStore.appContext, uri, charLimit)
                if (ocr.isNotBlank()) {
                    val body = buildString {
                        append("【图片附件：${att.name}】\n")
                        append("（当前模型「$model」可能不支持识图，已在本机 OCR 识别图片中的文字；表格/图表/复杂排版可能不准确，如需更准确的图片理解请切换支持识图的模型）\n")
                        append(ocr)
                    }
                    return AiResolvedAttachment(info = info, textBlock = body)
                }
                throw IllegalArgumentException(
                    "当前模型「$model」不支持识图，且本机 OCR 未能从图片「${att.name}」识别出文字。" +
                        "请点顶部模型名或下方「更换模型」，切换支持识图的模型（如 GPT-4o / Gemini / Claude / Qwen-VL 等）后重新发送图片。",
                )
            }
            val dataUrl = encodeImageDataUrl(bytes)
                ?: rawImageDataUrl(bytes, att.mime)
                ?: throw IllegalArgumentException("图片「${att.name}」无法解析，请换成 JPG / PNG 图片")
            return AiResolvedAttachment(
                info = info,
                imageDataUrl = dataUrl,
                textBlock = "【图片附件：${att.name}】",
            )
        }
        if (isTextAttachment(att.name, att.mime)) {
            val bytes = resolver.openInputStream(uri)?.use { readBytesLimited(it, AI_MAX_TEXT_BYTES) }
                ?: throw IllegalArgumentException("无法读取文件：${att.name}")
            if (bytes.size > AI_MAX_TEXT_BYTES) {
                throw IllegalArgumentException("文本文件「${att.name}」超过 2MB，请拆分后再上传")
            }

            val decoded = decodeAiTextBytes(bytes)
            val truncated = decoded.length > charLimit
            val text = if (truncated) decoded.take(charLimit) else decoded
            val body = buildString {
                append("【文件附件：${att.name}")
                if (att.mime.isNotBlank()) append("，${att.mime}")
                append("，纯文本】\n")
                append(text)
                if (truncated) append("\n（文件较长，共 ${decoded.length} 字符，已截取前 ${text.length} 个字符）")
            }
            return AiResolvedAttachment(info = info, textBlock = body)
        }
        if (isDocumentAttachment(att.name, att.mime)) {
            val parsed = parseAiDocument(
                configStore.appContext, uri, att.name, att.mime, att.size, charLimit,
            )
            if (parsed.error != null) throw IllegalArgumentException(parsed.error)
            val body = buildString {
                append("【文件附件：${att.name}")
                if (att.mime.isNotBlank()) append("，${att.mime}")
                append("，${parsed.label}】\n")
                append(parsed.content)
                if (parsed.note.isNotBlank()) append("\n（${parsed.note}）")
            }
            return AiResolvedAttachment(info = info, textBlock = body)
        }
        val note = buildString {
            append("【文件附件：${att.name}")
            if (att.mime.isNotBlank()) append("，${att.mime}")
            append("，大小 ${formatFileSize(att.size)}】")
            append("该文件格式暂不支持直接解析。目前支持：PDF、Excel(.xlsx)、Word(.docx)、PPT(.pptx)、EPUB/ODT/ODS/ODP、")
            append("MP3/M4A/AAC/WAV/FLAC/OGG/OPUS/AMR 等音频（元数据+语音转写）、")
            append("TXT/CSV/TSV/JSON/XML/HTML/Markdown/代码等文本，以及常见图片；")
            append("旧版 .xls/.doc/.ppt/.rtf 请先另存为对应新格式或 PDF；也可把文件内容复制粘贴到聊天框。")
        }
        return AiResolvedAttachment(info = info, textBlock = note)
    }

    private fun isTextAttachment(name: String, mime: String): Boolean {
        val m = mime.lowercase(Locale.US)
        if (m.startsWith("text/") || m in AI_TEXT_MIME_TYPES) return true
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in AI_TEXT_EXTENSIONS
    }

    private fun isDocumentAttachment(name: String, mime: String): Boolean {
        val m = mime.lowercase(Locale.US)
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in AI_DOCUMENT_EXTENSIONS ||
            m in AI_DOCUMENT_MIMES ||
            m.startsWith("application/vnd.openxmlformats-officedocument.") ||
            m.startsWith("application/vnd.oasis.opendocument.")
    }

    private fun readBytesLimited(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            val remain = maxBytes + 1 - total
            if (remain <= 0) break
            val write = minOf(n, remain)
            out.write(buf, 0, write)
            total += write
            if (total > maxBytes) break
        }
        return out.toByteArray()
    }

    private fun encodeImageDataUrl(bytes: ByteArray): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        val maxSide = maxOf(decoded.width, decoded.height)
        val scaled = if (maxSide > 1600) {
            val ratio = 1600f / maxSide
            val w = maxOf(1, (decoded.width * ratio).toInt())
            val h = maxOf(1, (decoded.height * ratio).toInt())
            Bitmap.createScaledBitmap(decoded, w, h, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
        val encoded = runCatching {
            val out = ByteArrayOutputStream()
            val ok = scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            if (!ok || out.size() == 0) {
                null
            } else {
                "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        }.getOrNull()
        scaled.recycle()
        return encoded
    }

    private fun rawImageDataUrl(bytes: ByteArray, mime: String): String? {
        val safeMime = mime.trim().lowercase(Locale.US)
        if (!safeMime.startsWith("image/") || bytes.size > 2 * 1024 * 1024) return null
        return "data:$safeMime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun formatFileSize(bytes: Long): String = when {
        bytes <= 0L -> "大小未知"
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> "${bytes / 1024L}KB"
        else -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
    }
}
