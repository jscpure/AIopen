package com.pureai.assistant

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppAiChatContent(
    conversation: AppAiConversation,
    intro: String,
    quickPrompts: List<String>,
    modifier: Modifier = Modifier,
    emptyTitle: String = "AI 助手",
    onBack: (() -> Unit)? = null,
) {
    val store = rememberAppAiConfigStore()
    val config = store.config
    val context = LocalContext.current
    var showConfig by rememberSaveable { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize().imePadding()) {
        AiChatTopBar(
            title = {
                if (store.config.configured && !showConfig) {
                    AiChatTopTitle(
                        platform = store.config.providerName,
                        model = store.config.model,
                        onClickModel = { showModelSheet = true },
                    )
                } else {
                    Text(
                        text = "连接 AI 平台",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            },
            left = if (config.configured && !showConfig) {
                AiTopAction(icon = AiIcons.List, contentDescription = "对话菜单") { showSessions = true }
            } else {
                AiTopAction(icon = AiIcons.ArrowBack, contentDescription = "返回") {
                    if (config.configured && showConfig) showConfig = false
                    else onBack?.invoke()
                }
            },
            right = AiTopAction(icon = AiIcons.Settings, contentDescription = "设置") { showConfig = true },
        )
        if (!config.configured || showConfig) {
            AppAiConfigPanel(
                store = store,
                onDone = { showConfig = false },
                onCancel = if (config.configured && showConfig) {
                    { showConfig = false }
                } else null,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            return@Column
        }

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf("") }
    val pendingAttachments = remember { mutableStateListOf<AiPendingAttachment>() }
    var showAttachMenu by remember { mutableStateOf(false) }
    var undoingChange by remember { mutableStateOf(false) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) addPickedAttachment(context, uri, pendingAttachments)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addPickedAttachment(context, uri, pendingAttachments)
    }
    val busy = conversation.isRunning
    val messages = conversation.messages
    val contextInfo = conversation.contextInfo

    val textPacer = remember { AiTextPacer() }
    val thinkingPacer = remember { AiTextPacer() }
    var paceTick by remember { mutableStateOf(0) }
    val lastId = messages.lastOrNull()?.id
    val tailLen = messages.lastOrNull()?.let { it.text.length + (it.thinking?.text?.length ?: 0) } ?: 0

    LaunchedEffect(lastId) {
        textPacer.reset()
        thinkingPacer.reset()
        paceTick++
    }

    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            info.visibleItemsInfo.lastOrNull()?.index == info.totalItemsCount - 1
        }
    }
    var followBottom by remember { mutableStateOf(true) }
    LaunchedEffect(atBottom) { if (atBottom) followBottom = true }

    LaunchedEffect(lastId, busy, tailLen) {
        val last = messages.lastOrNull() ?: return@LaunchedEffect
        val isAssistant = last.role == AiChatRole.Assistant
        if (isAssistant && busy) {
            if (last.thinking != null && last.thinking.text.length > thinkingPacer.released) {
                thinkingPacer.pace(last.thinking.text.length) { _, _ -> paceTick++ }
            }
            if (last.text.length > textPacer.released) {
                textPacer.pace(last.text.length) { _, _ -> paceTick++ }
            }
        } else {

            textPacer.syncReleased(last.text.length)
            thinkingPacer.syncReleased(last.thinking?.text?.length ?: 0)
            paceTick++
        }
    }

    val scrollTick = messages.size to ((messages.lastOrNull()?.text?.length ?: 0) / 80)
    LaunchedEffect(scrollTick) {
        if (followBottom && messages.isNotEmpty() &&
            listState.layoutInfo.totalItemsCount > messages.lastIndex
        ) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun submit(text: String, attachments: List<AiPendingAttachment> = emptyList()) {
        val trimmed = text.trim()
        if ((trimmed.isEmpty() && attachments.isEmpty()) || conversation.isRunning) return
        followBottom = true
        conversation.launchSend(trimmed, attachments)
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = 6.dp,
                    start = 20.dp,
                    end = 20.dp,
                    bottom = 108.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (messages.isEmpty()) {
                    item(key = "empty") {
                        ChatEmptyState(
                            title = emptyTitle,
                            intro = intro,
                            quickPrompts = quickPrompts,
                            enabled = !busy,
                            onPrompt = {
                                val attachments = pendingAttachments.toList()
                                pendingAttachments.clear()
                                submit(it, attachments)
                            },
                        )
                    }
                } else {
                    items(messages, key = { "${it.id}_$paceTick" }) { msg ->
                        val isTail = msg.id == lastId
                        val visibleText = if (isTail && msg.role == AiChatRole.Assistant && busy) {
                            msg.text.take(textPacer.released)
                        } else msg.text
                        val visibleThinking = msg.thinking?.let { th ->
                            if (isTail) th.copy(text = th.text.take(thinkingPacer.released)) else th
                        }
                        val canRegenHere = isTail && !busy && conversation.canRegenerate &&
                            msg.role == AiChatRole.Assistant && !msg.streaming && !msg.compacted &&
                            !msg.text.startsWith("已撤销上次 AI")
                        ChatMessageRow(
                            msg.copy(text = visibleText, thinking = visibleThinking),
                            onSwitchModel = { showModelSheet = true },
                            onRegenerate = if (canRegenHere) {
                                {
                                    followBottom = true
                                    conversation.regenerateLast()
                                }
                            } else null,
                        )
                    }
                }
            }
        }

    }

    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 8.dp),
    ) {

        if (conversation.canUndoChange) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .aiCardSurface(RoundedCornerShape(999.dp))
                        .clickable(enabled = !busy && !undoingChange) {
                            if (busy || undoingChange) return@clickable
                            undoingChange = true
                            scope.launch {
                                val err = conversation.undoLastChange()
                                undoingChange = false
                                showAiToast(context, err ?: "已撤销上次 AI 改动")
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AiIcons.Undo,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "撤销上次 AI 改动",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (messages.isNotEmpty() && contextInfo != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                ContextUsageRing(ratio = contextInfo.ratio, compacted = contextInfo.compacted)
            }
        }
        if (pendingAttachments.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pendingAttachments.forEach { att ->
                    PendingAttachmentChip(
                        att = att,
                        enabled = !busy,
                        onRemove = { pendingAttachments.remove(att) },
                    )
                }
            }
        }
        val imageNeedsVision = pendingAttachments.any {
            it.kind == AiAttachmentKind.Image || it.mime.lowercase().startsWith("image/")
        } && aiModelVisionSupport(config.model) == false
        if (imageNeedsVision && !busy) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f))
                    .clickable { showModelSheet = true }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AiIcons.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "当前模型「${config.model}」可能不支持识图，图片将先尝试本机 OCR 识别文字；复杂图片建议点此更换支持识图的模型（如 GPT-4o / Gemini / Claude / Qwen-VL）",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = AiIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        val composerFocused = input.isNotBlank() || pendingAttachments.isNotEmpty()
        val composerRadius by animateDpAsState(
            targetValue = if (composerFocused) 28.dp else 36.dp,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        )
        val composerShape = remember(composerRadius) { RoundedCornerShape(composerRadius) }

        val canJumpToBottom = !atBottom && messages.isNotEmpty()
        val canSend = busy || canJumpToBottom || input.isNotBlank() || pendingAttachments.isNotEmpty()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clip(composerShape)
                .aiCardSurface(composerShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy) { showAttachMenu = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AiIcons.AttachFile,
                    contentDescription = "添加图片或文件",
                    tint = if (busy) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 6.dp)
                    .heightIn(max = 110.dp)
                    .verticalScroll(rememberScrollState()),
                enabled = !busy,
                textStyle = TextStyle(
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 32.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (input.isEmpty()) {
                            Text(
                                text = "输入内容",
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        inner()
                    }
                },
            )
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .clickable(enabled = canSend) {
                        when {
                            busy -> conversation.stopSend()
                            canJumpToBottom -> {
                                followBottom = true
                                scope.launch { listState.animateScrollToItem(messages.lastIndex) }
                            }
                            input.isNotBlank() || pendingAttachments.isNotEmpty() -> {
                                val text = input
                                val attachments = pendingAttachments.toList()
                                input = ""
                                pendingAttachments.clear()
                                submit(text, attachments)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val sendTint = if (canSend) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                if (canJumpToBottom && !busy) {

                    Icon(
                        imageVector = AiIcons.ArrowDownward,
                        contentDescription = "一键到底",
                        tint = sendTint,
                        modifier = Modifier.size(20.dp),
                    )
                } else {

                    AiToggleIcon(
                        on = busy,
                        onIcon = AiIcons.Stop,
                        offIcon = AiIcons.Send,
                        contentDescription = if (busy) "停止" else "发送",
                        tint = sendTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    if (showAttachMenu) {
        AiBottomSheet(
            visible = true,
            onDismissRequest = { showAttachMenu = false },
        ) {
            Text(
                text = "添加附件",
                fontSize = 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "支持图片（JPG/PNG/WebP，最大 6MB）、音频（MP3/M4A/AAC/WAV/FLAC/OGG/OPUS/AMR 等，最大 50MB，提取元数据并语音转写）与文档：" +
                    "PDF、Excel(.xlsx)、Word(.docx)、PPT(.pptx)、EPUB/ODT/ODS/ODP、TXT/CSV/代码等。\n" +
                    "PDF / Excel / Word / PPT / EPUB 等在本机解析成文字，普通文本模型也能读；" +
                    "图片优先使用识图模型，纯文本模型会回退本机 OCR，识别不了时会提示更换模型；纯音乐可能没有语音文本。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (aiModelVisionSupport(config.model) == false) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "当前模型「${config.model}」可能不支持识图：发图片前建议点顶部模型名切换；文档解析不受影响。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AiTonalButton(
                    text = "选择图片",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showAttachMenu = false
                        pickImage.launch("image/*")
                    },
                )
                AiTonalButton(
                    text = "选择文件",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showAttachMenu = false
                        pickFile.launch(arrayOf("*/*"))
                    },
                )
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    if (showSessions) {
        AiSessionSheet(
            conversation = conversation,
            currentId = conversation.currentSessionId(),
            onDismiss = { showSessions = false },
            onPick = { id ->
                conversation.switchSession(id)
                followBottom = true
                showSessions = false
            },
        )
    }

    if (showModelSheet) {
        AiModelSheet(
            preset = config.preset,
            currentModel = config.model,
            onDismiss = { showModelSheet = false },
            onPick = { model ->
                conversation.switchModel(model)
                showModelSheet = false
            },
        )
    }
}
}
}

private val AI_URL_REGEX = Regex("https?://[^\\s<>\\[\\]\"'`]+")

private fun openLinkInBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure { showAiToast(context, "无法打开链接") }
}

@Composable
private fun AiLinkedText(
    text: String,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(text, linkColor) {
        buildAnnotatedString {
            var cursor = 0
            AI_URL_REGEX.findAll(text).forEach { match ->
                val raw = match.value
                val url = raw.trimEnd('.', ',', ';', ':', '!', '?', '，', '。', '；', '：', '！', '？')
                if (url.length < 8) return@forEach
                val from = match.range.first
                val to = from + url.length
                if (from < cursor || to <= from) return@forEach
                append(text.substring(cursor, from))
                val start = length
                append(url)
                addStyle(
                    SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    start,
                    length,
                )
                addLink(
                    LinkAnnotation.Clickable(tag = url) { openLinkInBrowser(context, url) },
                    start,
                    length,
                )
                cursor = to
            }
            append(text.substring(cursor.coerceAtMost(text.length)))
        }
    }
    Text(
        text = annotated,
        fontSize = fontSize,
        lineHeight = lineHeight,
        color = color,
        modifier = modifier,
    )
}

@Composable
private fun AiChatTopTitle(
    platform: String,
    model: String,
    onClickModel: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClickModel)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = platform,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = model,

            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AiModelSheet(
    preset: AiProviderPreset,
    currentModel: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val models = remember(preset.id) {
        (preset.models + currentModel).filter { it.isNotBlank() }.distinct()
    }
    AiBottomSheet(visible = true, onDismissRequest = onDismiss) {
        Text(
            text = "选择模型 · ${preset.name}",
            fontSize = 17.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.Bold,
            color = cs.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            models.forEach { m ->
                val selected = m == currentModel
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .aiCardSurface(RoundedCornerShape(14.dp))
                        .clickable { onPick(m) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = m,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        color = if (selected) cs.primary else cs.onSurface,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (aiModelVisionSupport(m) == true) {
                        Text(
                            text = "识图",
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(cs.primaryContainer)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    if (selected) {
                        Icon(
                            imageVector = AiIcons.Check,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        val hasVisionPreset = models.any { aiModelVisionSupport(it) == true }
        val hasTextOnlyPreset = models.any { aiModelVisionSupport(it) == false }
        if (models.size <= 1) {
            Text(
                text = "在「设置 → 高级设置 → 模型名称」里可填写其他模型。" +
                    if (aiModelVisionSupport(currentModel) == false) {
                        "\n当前模型可能不支持识图（纯文本）；要发送图片/截图，请填写支持识图的模型（如 gpt-4o / gemini-2.5-flash / qwen-vl-max）或切换平台。"
                    } else {
                        ""
                    },
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        } else if (!hasVisionPreset && hasTextOnlyPreset) {
            Text(
                text = "提示：该平台预设模型均不支持识图；要解析图片/截图，请点右上角设置切换平台（OpenAI / Gemini 等），或在「高级设置 → 模型名称」填写支持识图的模型（如 gpt-4o / gemini-2.5-flash / qwen-vl-max）。PDF / Excel / Word 等文档解析不需要识图模型。",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun AiSessionSheet(
    conversation: AppAiConversation,
    currentId: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    var revisions by remember { mutableStateOf(0) }
    var renaming by remember { mutableStateOf<AiSessionMeta?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val sessions = remember(revisions) { conversation.sessions() }
    AiBottomSheet(visible = true, onDismissRequest = onDismiss) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "会话列表",
                fontSize = 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (sessions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .aiCardSurface(RoundedCornerShape(999.dp))
                        .clickable(enabled = !conversation.isRunning) { confirmClear = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AiIcons.CleaningServices,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "清空当前",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(enabled = !conversation.isRunning) {
                        conversation.newSession()
                        revisions++
                        onPick(conversation.currentSessionId())
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AiIcons.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "新建会话",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (sessions.isEmpty()) {
            Text(
                text = "还没有会话，点「新建会话」开始。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sessions, key = { it.sessionId }) { meta ->
                    val active = meta.sessionId == currentId
                    val shape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .aiCardSurface(shape)
                            .then(
                                if (active) Modifier.border(
                                    width = 1.5.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                    shape = shape,
                                ) else Modifier
                            )
                            .clickable {
                                if (conversation.isRunning) {
                                    showAiToast(context, "AI 正在回复中，请稍后再试")
                                } else {
                                    onPick(meta.sessionId)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (meta.pinned) {
                                    Icon(
                                        imageVector = AiIcons.Star,
                                        contentDescription = "已置顶",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                }
                                Text(
                                    text = meta.title.ifBlank { "新对话" },
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (active) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "当前",
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.primaryContainer)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = meta.preview.ifBlank { "空对话" },
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                val timeText = formatAiSessionTime(meta.updatedAt)
                                if (timeText.isNotBlank()) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = timeText,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        renameDraft = meta.title
                                        renaming = meta
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AiIcons.Edit,
                                    contentDescription = "重命名会话",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        conversation.togglePin(meta.sessionId)
                                        revisions++
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                val pinned = meta.pinned
                                val pinTint = if (pinned) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                                val pinDesc = if (pinned) "取消置顶" else "置顶"

                                AiToggleIcon(
                                    on = pinned,
                                    onIcon = AiIcons.Star,
                                    offIcon = AiIcons.StarOutline,
                                    contentDescription = pinDesc,
                                    tint = pinTint,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        val text = conversation.sessionText(meta.sessionId)
                                        if (text.isBlank()) {
                                            showAiToast(context, "会话为空")
                                        } else {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                                as? android.content.ClipboardManager
                                            cm?.setPrimaryClip(
                                                android.content.ClipData.newPlainText("AI 会话", text),
                                            )
                                            showAiToast(context, "已复制会话")
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AiIcons.ContentCopy,
                                    contentDescription = "复制会话",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        if (conversation.isRunning) {
                                            showAiToast(context, "AI 正在回复中，请稍后再试")
                                        } else {
                                            conversation.deleteSession(meta.sessionId)
                                            revisions++
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AiIcons.Delete,
                                    contentDescription = "删除会话",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    val renameTarget = renaming
    if (renameTarget != null) {
        AiInputDialog(
            visible = true,
            onDismissRequest = { renaming = null },
            title = "重命名会话",
            value = renameDraft,
            onValueChange = { renameDraft = it.take(40) },
            placeholder = "会话名称",
            positiveButtonText = "保存",
            positiveEnabled = renameDraft.isNotBlank(),
            onPositiveClick = {
                conversation.renameSession(renameTarget.sessionId, renameDraft.trim())
                revisions++
                renaming = null
            },
        )
    }
    if (confirmClear) {
        AiConfirmDialog(
            visible = true,
            onDismissRequest = { confirmClear = false },
            title = "清空当前会话",
            text = "将清空当前会话的全部消息且无法恢复，确定继续？",
            negativeButtonText = "取消",
            positiveButtonText = "清空",
            onNegativeClick = { confirmClear = false },
            onPositiveClick = {
                confirmClear = false
                conversation.clear()
                revisions++
                onPick(conversation.currentSessionId())
            },
            destructive = true,
        )
    }
}

private fun formatAiSessionTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    return runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
    }.getOrDefault("")
}

@Composable
private fun PendingAttachmentChip(
    att: AiPendingAttachment,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.55f))
            .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (att.kind == AiAttachmentKind.Image) AiIcons.Image else AiIcons.AttachFile,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.size(5.dp))
        Text(
            text = att.name,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.dp),
        )
        Spacer(Modifier.size(2.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AiIcons.Close,
                contentDescription = "移除附件",
                tint = if (enabled) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private fun addPickedAttachment(
    context: Context,
    uri: Uri,
    pending: MutableList<AiPendingAttachment>,
) {
    if (pending.size >= 6) {
        showAiToast(context, "一次最多添加 6 个附件")
        return
    }
    val resolver = context.contentResolver
    var name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "附件"
    var size = 0L
    runCatching {
        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
    }
    val mime = determineMime(resolver, uri, name)
    val kind = if (mime.startsWith("image/")) AiAttachmentKind.Image else AiAttachmentKind.File
    pending.add(
        AiPendingAttachment(
            uri = uri.toString(),
            name = name,
            mime = mime,
            size = size,
            kind = kind,
        ),
    )
}

private fun determineMime(resolver: ContentResolver, uri: Uri, name: String): String {
    val fromResolver = runCatching { resolver.getType(uri) }.getOrNull().orEmpty().trim().lowercase()
    if (fromResolver.isNotBlank()) return fromResolver
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "svg" -> "image/svg+xml"
        "pdf" -> "application/pdf"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12"
        "xls" -> "application/vnd.ms-excel"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "doc" -> "application/msword"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "ppt" -> "application/vnd.ms-powerpoint"
        "rtf" -> "application/rtf"
        "txt", "log" -> "text/plain"
        "md", "markdown" -> "text/markdown"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        else -> "application/octet-stream"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatEmptyState(
    title: String,
    intro: String,
    quickPrompts: List<String>,
    enabled: Boolean,
    onPrompt: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(cs.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AiIcons.AutoAwesome,
                contentDescription = null,
                tint = cs.onPrimaryContainer,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            color = cs.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = intro,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = cs.onSurfaceVariant,
        )
        if (quickPrompts.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickPrompts.forEach { prompt ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(cs.surfaceVariant.copy(alpha = 0.55f))
                            .clickable(enabled = enabled) { onPrompt(prompt) }
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = prompt,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = cs.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: AiChatMessage,
    onSwitchModel: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    if (message.compacted) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.height(1.dp).weight(1f).background(cs.outline.copy(alpha = 0.3f)))
            Text(
                text = " 已压缩早期对话 ",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = cs.onSurfaceVariant,
            )
            Box(Modifier.height(1.dp).weight(1f).background(cs.outline.copy(alpha = 0.3f)))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(cs.surfaceVariant.copy(alpha = 0.4f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = message.text,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = cs.onSurfaceVariant,
                maxLines = 12,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
            )
        }
        return
    }
    val isUser = message.role == AiChatRole.User
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        if (isUser) {
            Column(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .clip(RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                    .background(cs.primary)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                message.attachments.forEach { att ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(cs.onPrimary.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (att.kind == AiAttachmentKind.Image) AiIcons.Image else AiIcons.AttachFile,
                            contentDescription = null,
                            tint = cs.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.size(5.dp))
                        Text(
                            text = att.name,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = cs.onPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 190.dp),
                        )
                    }
                }
                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = cs.onPrimary,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .then(
                        if (message.error) {
                            Modifier.background(cs.errorContainer)
                        } else {
                            Modifier.aiCardSurface(RoundedCornerShape(18.dp))
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (message.error) {
                    Text(
                        text = message.text.ifBlank { "请求失败" },
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = cs.onErrorContainer,
                    )
                    val switchModel = onSwitchModel
                    if (switchModel != null && message.text.let {
                            it.contains("支持识图的模型") || it.contains("识图模型") || it.contains("更换模型")
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(cs.error)
                                .clickable { switchModel() }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "更换模型",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onError,
                            )
                        }
                    }
                    if (onRegenerate != null) {
                        MessageActionChip(
                            text = "重试",
                            icon = AiIcons.Refresh,
                            onClick = onRegenerate,
                            tint = cs.onErrorContainer,
                        )
                    }
                } else {
                    message.thinking?.let { ThinkingBlock(thinking = it) }
                    if (message.streaming && message.text.isEmpty() &&
                        message.toolCalls.isEmpty() && message.thinking == null
                    ) {
                        AiLoading(
                            modifier = Modifier.padding(vertical = 2.dp),
                            size = 18.dp,
                            color = cs.primary,
                        )
                    } else if (message.text.isNotEmpty()) {
                        AiLinkedText(
                            text = message.text,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            color = cs.onSurface,
                        )
                    }
                    message.toolCalls.forEach { call -> ToolCallCard(call) }
                    if (message.interrupted) {
                        Row(
                            modifier = Modifier.padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = AiIcons.Info,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.size(4.dp))
                            Text(
                                text = "已停止生成",
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    } else if (!message.streaming && (message.usage != null || message.latencyMs > 0L)) {
                        AiUsageFooter(usage = message.usage, latencyMs = message.latencyMs)
                    }
                    if (!message.streaming && (message.text.isNotBlank() || onRegenerate != null)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (message.text.isNotBlank()) {
                                MessageActionChip(
                                    text = "复制",
                                    icon = AiIcons.ContentCopy,
                                    onClick = { copyAiReply(context, message.text) },
                                )
                            }
                            if (onRegenerate != null) {
                                MessageActionChip(
                                    text = "重新生成",
                                    icon = AiIcons.Refresh,
                                    onClick = onRegenerate,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageActionChip(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    tint: Color? = null,
) {
    val cs = MaterialTheme.colorScheme
    val fg = tint ?: cs.onSurfaceVariant
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = fg,
        )
    }
}

private fun copyAiReply(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
    cm.setPrimaryClip(android.content.ClipData.newPlainText("AI 回复", text))
    showAiToast(context, "已复制")
}

@Composable
private fun AiUsageFooter(usage: AiUsage?, latencyMs: Long) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(cs.outline.copy(alpha = 0.14f)),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (usage != null && usage.totalTokens > 0) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(cs.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AiIcons.DataUsage,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(11.dp),
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = formatTokenCount(usage.totalTokens),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(3.dp))
                    Text(
                        text = "tokens · 入 ${formatTokenCount(usage.promptTokens)} / 出 ${formatTokenCount(usage.completionTokens)}",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }
            if (latencyMs > 0L) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(cs.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = AiIcons.Timer,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(11.dp),
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = formatLatency(latencyMs),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatTokenCount(n: Int): String {
    val s = n.toString()
    val sb = StringBuilder()
    var count = 0
    for (i in s.indices.reversed()) {
        sb.append(s[i])
        count++
        if (count % 3 == 0 && i > 0) sb.append(',')
    }
    return sb.reverse().toString()
}

private fun formatLatency(ms: Long): String =
    if (ms < 1000L) "${ms}ms" else "${ms / 1000L}.${(ms % 1000L) / 100L}s"

@Composable
private fun ThinkingBlock(thinking: AiThinkingBlock) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val radius by animateDpAsState(
        targetValue = if (expanded) 12.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
    )
    val shape = remember(radius) { RoundedCornerShape(radius) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cs.tertiaryContainer.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(indication = null, interactionSource = interaction) {
                    expanded = !expanded
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AiIcons.AutoAwesome,
                contentDescription = null,
                tint = cs.onTertiaryContainer.copy(alpha = 0.8f),
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = "思考",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                color = cs.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            if (!thinking.complete) {
                AiLoading(size = 14.dp, color = cs.onTertiaryContainer)
            } else {
                AiExpandArrow(
                    expanded = expanded,
                    tint = cs.onTertiaryContainer.copy(alpha = 0.7f),
                    size = 16.dp,
                )
            }
        }
        val detail: @Composable () -> Unit = {
            Text(
                text = thinking.text.ifBlank { "正在思考…" },
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = cs.onTertiaryContainer.copy(alpha = 0.85f),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp)
                    .padding(horizontal = 10.dp, vertical = 2.dp)
                    .padding(bottom = 8.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) { detail() }
    }
}

@Composable
private fun ToolCallCard(call: AiToolCallUi) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val statusColor = when (call.status) {
        AiToolCallStatus.Running -> cs.primary
        AiToolCallStatus.Done -> Color(0xFF2E7D32)
        AiToolCallStatus.Failed -> cs.error
    }
    val statusText = when (call.status) {
        AiToolCallStatus.Running -> "执行中"
        AiToolCallStatus.Done -> "已应用"
        AiToolCallStatus.Failed -> "失败"
    }
    val radius by animateDpAsState(
        targetValue = if (expanded) 12.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
    )
    val shape = remember(radius) { RoundedCornerShape(radius) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cs.surfaceVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(indication = null, interactionSource = interaction) {
                    expanded = !expanded
                }
                .padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (call.status == AiToolCallStatus.Running) {
                AiLoading(size = 14.dp, color = cs.primary)
            } else {
                Icon(
                    imageVector = if (call.status == AiToolCallStatus.Done) AiIcons.Check else AiIcons.Warning,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.size(7.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = call.label,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (call.subtitle.isNotBlank()) {
                    Text(
                        text = call.subtitle,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = statusText,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = statusColor,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.size(3.dp))
            AiExpandArrow(
                expanded = expanded,
                tint = cs.onSurfaceVariant,
                size = 16.dp,
            )
        }
        val detail: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 2.dp)
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (call.arguments.isNotBlank() && call.arguments != "{}") {
                    Text(
                        text = "参数：${prettyJson(call.arguments)}",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()),
                    )
                }
                if (call.result.isNotBlank()) {
                    AiLinkedText(
                        text = "结果：${prettyJson(call.result)}",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) { detail() }
    }
}

private fun prettyJson(raw: String): String = runCatching {
    val trimmed = raw.trim()
    when {
        trimmed.startsWith("{") && trimmed.endsWith("}") -> org.json.JSONObject(trimmed).toString(2)
        trimmed.startsWith("[") && trimmed.endsWith("]") -> org.json.JSONArray(trimmed).toString(2)
        else -> trimmed
    }
}.getOrElse { raw.take(2000) }.take(4000)

@Composable
private fun ContextUsageRing(ratio: Float, compacted: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (ratio >= 0.4f) {
            val color = if (ratio > 0.85f) cs.error else cs.primary
            AiProgressBar(
                progress = { ratio },
                modifier = Modifier.width(16.dp),
                color = color,
                trackColor = cs.surfaceVariant,
                height = 3.dp,
            )
        } else {
            Box(Modifier.size(7.dp).clip(CircleShape).background(cs.primary.copy(alpha = 0.6f)))
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = "上下文 ${(ratio * 100).toInt()}%${if (compacted) " · 已压缩" else ""}",
            fontSize = 10.sp,
            lineHeight = 13.sp,
            color = if (ratio > 0.85f) cs.error else cs.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppAiConfigPanel(
    store: AppAiConfigStore,
    onDone: () -> Unit,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val current = store.config
    var providerId by remember { mutableStateOf(current.providerId) }
    val preset = aiProviderPreset(providerId)
    var token by remember { mutableStateOf(current.apiKey) }
    var baseUrl by remember { mutableStateOf(current.baseUrl.ifBlank { preset.baseUrl }) }
    var model by remember { mutableStateOf(current.model.ifBlank { preset.defaultModel }) }
    var contextWindow by remember {
        mutableStateOf(
            if (current.providerId == providerId && current.contextWindow > 0) current.contextWindow.toString()
            else preset.contextWindow.toString(),
        )
    }
    var maxTokens by remember {
        mutableStateOf(
            (if (current.providerId == providerId && current.maxTokens > 0) current.maxTokens
            else preset.maxTokens).toString(),
        )
    }
    var tokenVisible by remember { mutableStateOf(false) }

    var showAdvanced by remember {
        mutableStateOf(
            providerId == "custom" ||
                (current.providerId == providerId && current.model.isNotBlank() && current.model !in preset.models),
        )
    }
    var error by remember { mutableStateOf("") }

    fun selectProvider(p: AiProviderPreset) {

        store.rememberModelKey(model, token)
        providerId = p.id
        baseUrl = p.baseUrl
        model = p.defaultModel
        contextWindow = p.contextWindow.toString()
        maxTokens = p.maxTokens.toString()

        token = store.apiKeyForModel(p.defaultModel)
        showAdvanced = p.id == "custom"
        error = ""
    }

    fun applyConfig(c: AppAiConfig) {
        providerId = c.providerId
        token = c.apiKey
        baseUrl = c.baseUrl.ifBlank { aiProviderPreset(c.providerId).baseUrl }
        model = c.model.ifBlank { aiProviderPreset(c.providerId).defaultModel }
        contextWindow = if (c.contextWindow > 0) c.contextWindow.toString()
        else aiProviderPreset(c.providerId).contextWindow.toString()
        maxTokens = if (c.maxTokens > 0) c.maxTokens.toString()
        else aiProviderPreset(c.providerId).maxTokens.toString()
        showAdvanced = c.providerId == "custom" ||
            (c.model.isNotBlank() && c.model !in aiProviderPreset(c.providerId).models)
        tokenVisible = false
        error = ""
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp)
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AI_PROVIDER_PRESETS.forEach { p ->
                val selected = p.id == providerId
                ProviderRow(
                    preset = p,
                    selected = selected,
                    onClick = { selectProvider(p) },
                )
            }
        }

        if (preset.hint.isNotBlank()) {
            Text(
                text = preset.hint,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        if (preset.siteUrl.isNotBlank() || preset.tokenUrl.isNotBlank()) {
            val openUrl = preset.tokenUrl.ifBlank { preset.siteUrl }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .aiCardSurface(RoundedCornerShape(16.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openUrl)))
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(cs.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AiIcons.Link,
                        contentDescription = null,
                        tint = cs.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "去 ${preset.name} 官网获取 Key",
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                    )
                    Text(
                        text = "打开浏览器，登录后创建 API Key 并复制回来",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = cs.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = AiIcons.ChevronRight,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Text(
            text = "API Token",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
        AiTextField(
            value = token,
            onValueChange = {
                token = it
                error = ""
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = if (preset.id == "custom") "粘贴 Token" else "粘贴 ${preset.name} 的 Token",
            singleLine = true,
            keyboardType = KeyboardType.Password,
            visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingContent = {
                Text(
                    text = if (tokenVisible) "隐藏" else "显示",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = cs.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { tokenVisible = !tokenVisible }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            },
        )

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { showAdvanced = !showAdvanced }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (showAdvanced) "收起高级设置" else "高级设置（模型 / 接口 / 上下文 / 输出）",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = cs.primary,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.size(3.dp))
            AiExpandArrow(
                expanded = showAdvanced,
                tint = cs.primary,
                size = 16.dp,
            )
        }
        if (showAdvanced) {
            Text(
                text = "模型名称",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            AiTextField(
                value = model,
                onValueChange = {
                    val oldModel = model
                    if (it.trim() != oldModel.trim()) {

                        store.rememberModelKey(oldModel, token)
                        token = store.apiKeyForModel(it)
                    }
                    model = it
                    error = ""
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "例如 deepseek-chat",
                singleLine = true,
                keyboardType = KeyboardType.Ascii,
            )
            Text(
                text = "单次回复最大 token（0 = 不单独设置，用平台默认）",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            AiTextField(
                value = maxTokens,
                onValueChange = {
                    maxTokens = it
                    error = ""
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = preset.maxTokens.toString(),
                singleLine = true,
                keyboardType = KeyboardType.Number,
            )
            Text(
                text = "接口地址（OpenAI 兼容的完整 chat/completions 地址）",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            AiTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    error = ""
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "https://…/v1/chat/completions",
                singleLine = true,
                keyboardType = KeyboardType.Uri,
            )
            Text(
                text = "上下文窗口（token，聊天超过会自动压缩）",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            AiTextField(
                value = contextWindow,
                onValueChange = {
                    contextWindow = it
                    error = ""
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = preset.contextWindow.toString(),
                singleLine = true,
                keyboardType = KeyboardType.Number,
            )
            if (preset.contextHint.isNotBlank()) {
                Text(
                    text = preset.contextHint,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = cs.tertiary,
                )
            }
        }

        AiEffectPicker(
            title = "回复动效",
            options = AppAiReplyEffect.entries.toList(),
            selected = store.replyEffect,
            label = { it.label },
            preview = { effect -> AiEffectPreview(effect) },
            onSelected = { store.setReplyEffect(it) },
            columns = 2,
        )

        if (error.isNotBlank()) {
            Text(
                text = error,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = cs.error,
            )
        }

        AiPrimaryButton(
            text = if (current.configured) "保存配置" else "保存并开始使用",
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val t = token.trim()
                val m = model.trim()
                val u = baseUrl.trim()
                val window = contextWindow.trim().toIntOrNull() ?: preset.contextWindow
                val maxTok = maxTokens.trim().toIntOrNull() ?: preset.maxTokens
                error = when {
                    t.isEmpty() -> "请先粘贴 Token"
                    m.isEmpty() -> "请填写模型名称"
                    !u.startsWith("http://") && !u.startsWith("https://") ->
                        "接口地址需要以 http:// 或 https:// 开头"
                    window < 2048 -> "上下文窗口不能小于 2048，太小会导致对话很快丢失记忆"
                    maxTok < 0 -> "最大输出 token 不能为负数"
                    else -> ""
                }
                if (error.isEmpty()) {
                    store.save(
                        AppAiConfig(
                            providerId = providerId,
                            baseUrl = u,
                            model = m,
                            apiKey = t,
                            contextWindow = window,
                            maxTokens = maxTok,
                        ),
                    )
                    onDone()
                }
            },
        )

        if (onCancel != null) {
            AiTonalButton(
                text = "取消",
                modifier = Modifier.fillMaxWidth(),
                onClick = onCancel,
            )
        }
        if (current.apiKey.isNotBlank() || token.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        store.clearToken()
                        token = ""
                        error = "已清除 Token"
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "清除已保存的 Token",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AiEffectPreview(effect: AppAiReplyEffect) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF161C30), Color(0xFF0A0D16)))),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.46f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.30f)),
            )
            Box(
                Modifier
                    .align(Alignment.End)
                    .fillMaxWidth(0.56f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFF4C6BEA).copy(alpha = 0.78f)),
            )
            Box(
                Modifier
                    .fillMaxWidth(0.88f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.32f)),
            )
            Box(
                Modifier
                    .fillMaxWidth(0.74f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.24f)),
            )
            Box(
                Modifier
                    .fillMaxWidth(0.58f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.16f)),
            )
        }
        AppAiReplyEffectOverlay(
            effect = effect,
            active = true,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ProviderRow(
    preset: AiProviderPreset,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .aiCardSurface(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (selected) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = preset.name.take(1),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = cs.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(12.dp))
        Text(
            text = preset.name,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) cs.primary else cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = AiIcons.Check,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
