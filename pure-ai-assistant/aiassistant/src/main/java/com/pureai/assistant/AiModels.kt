package com.pureai.assistant

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Locale

data class AiProviderPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val tokenUrl: String = "",
    val hint: String = "",


    val siteUrl: String = "",

    val models: List<String> = emptyList(),

    val contextWindow: Int = 32_000,

    val maxTokens: Int = 0,

    val contextHint: String = "",
)

val AI_PROVIDER_PRESETS: List<AiProviderPreset> = listOf(
    AiProviderPreset(
        id = "agnes",
        name = "Agnes",
        baseUrl = "https://api.agnes-ai.cn/v1/chat/completions",
        defaultModel = "agnes-2.5-flash",
        tokenUrl = "https://console.agnes-ai.cn/api-keys",
        siteUrl = "https://agnes-ai.cn",
        hint = "在 Agnes AI 控制台创建 API Key。默认模型 agnes-2.5-flash，接口为 OpenAI 兼容。",
        models = listOf("agnes-2.5-flash", "agnes-2.5-pro"),
        contextWindow = 32_000,
        maxTokens = 16_384,
        contextHint = "Agnes 免费档上下文较小（max_tokens 上限 65536）。已默认用 32000 上下文 + 16384 输出，若报上下文超限请在高级设置调小「上下文窗口」。",
    ),
    AiProviderPreset(
        id = "deepseek",
        name = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1/chat/completions",
        defaultModel = "deepseek-chat",
        tokenUrl = "https://platform.deepseek.com/api_keys",
        siteUrl = "https://www.deepseek.com",
        hint = "在 DeepSeek 开放平台创建 API Key，复制后粘贴到下方即可。",
        models = listOf("deepseek-chat", "deepseek-reasoner"),
        contextWindow = 64_000,
    ),
    AiProviderPreset(
        id = "siliconflow",
        name = "硅基流动",
        baseUrl = "https://api.siliconflow.cn/v1/chat/completions",
        defaultModel = "deepseek-ai/DeepSeek-V3",
        tokenUrl = "https://cloud.siliconflow.cn/account/ak",
        siteUrl = "https://siliconflow.cn",
        hint = "在硅基流动控制台「API 密钥」里新建密钥。",
        models = listOf("deepseek-ai/DeepSeek-V3", "Qwen/Qwen2.5-72B-Instruct"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "bailian",
        name = "阿里百炼",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
        defaultModel = "qwen-max",
        tokenUrl = "https://bailian.console.aliyun.com/",
        siteUrl = "https://bailian.console.aliyun.com/",
        hint = "在阿里云百炼控制台创建通义千问 API Key。",
        models = listOf("qwen-max", "qwen-plus", "qwen-turbo"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "kimi",
        name = "Kimi",
        baseUrl = "https://api.moonshot.cn/v1/chat/completions",
        defaultModel = "kimi-latest",
        tokenUrl = "https://platform.moonshot.cn/console/api-keys",
        siteUrl = "https://platform.moonshot.cn",
        hint = "在月之暗面开放平台创建 API Key。",
        models = listOf("kimi-latest", "moonshot-v1-128k"),
        contextWindow = 128_000,
    ),
    AiProviderPreset(
        id = "zhipu",
        name = "智谱 GLM",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4/chat/completions",
        defaultModel = "glm-4.5-air",
        tokenUrl = "https://open.bigmodel.cn/usercenter/apikeys",
        siteUrl = "https://open.bigmodel.cn",
        hint = "在智谱开放平台复制 API 密钥。",
        models = listOf("glm-4.5-air", "glm-4.5", "glm-4-flash"),
        contextWindow = 128_000,
    ),
    AiProviderPreset(
        id = "openai",
        name = "OpenAI",
        baseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
        tokenUrl = "https://platform.openai.com/api-keys",
        siteUrl = "https://platform.openai.com",
        hint = "在 OpenAI 平台创建 API Key（需自备可用网络环境）。",
        models = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini"),
        contextWindow = 128_000,
    ),
    AiProviderPreset(
        id = "gemini",
        name = "Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-3.5-flash",
        tokenUrl = "https://aistudio.google.com/apikey",
        siteUrl = "https://aistudio.google.com",
        hint = "在 Google AI Studio 获取 API Key。",
        models = listOf("gemini-3.5-flash", "gemini-2.5-flash", "gemini-2.5-pro"),
        contextWindow = 128_000,
    ),
    AiProviderPreset(
        id = "openrouter",
        name = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "auto",
        tokenUrl = "https://openrouter.ai/keys",
        siteUrl = "https://openrouter.ai",
        hint = "在 OpenRouter 创建 Key，一个 Key 可调用多家模型。",
        models = listOf("auto", "openai/gpt-4o-mini", "deepseek/deepseek-chat"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "volcengine",
        name = "火山方舟",
        baseUrl = "https://ark.cn-beijing.volces.com/api/v3/chat/completions",
        defaultModel = "doubao-seed-1-8-251228",
        tokenUrl = "https://console.volcengine.com/ark",
        siteUrl = "https://console.volcengine.com/ark",
        hint = "在火山方舟控制台创建 API Key，模型名可填接入点 ID 或模型名。",
        models = listOf("doubao-seed-1-8-251228", "doubao-pro-32k"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "groq",
        name = "Groq",
        baseUrl = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "llama-3.3-70b-versatile",
        tokenUrl = "https://console.groq.com/keys",
        siteUrl = "https://console.groq.com",
        hint = "在 Groq Cloud 控制台创建 API Key，免费额度高、响应快。",
        models = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "mistral",
        name = "Mistral",
        baseUrl = "https://api.mistral.ai/v1/chat/completions",
        defaultModel = "mistral-large-2411",
        tokenUrl = "https://console.mistral.ai/api-keys",
        siteUrl = "https://console.mistral.ai",
        hint = "在 Mistral 控制台创建 API Key；如账号模型不同可在高级设置改模型名。",
        models = listOf("mistral-large-2411", "mistral-small-latest"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "perplexity",
        name = "Perplexity",
        baseUrl = "https://api.perplexity.ai/chat/completions",
        defaultModel = "sonar",
        tokenUrl = "https://www.perplexity.ai/settings/api",
        siteUrl = "https://www.perplexity.ai",
        hint = "在 Perplexity API 设置里生成 Key（仅对话模型，多用于联网问答）。",
        models = listOf("sonar", "sonar-pro"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "byteplus",
        name = "BytePlus",
        baseUrl = "https://ark.ap-southeast.bytepluses.com/api/v3/chat/completions",
        defaultModel = "seed-1.8",
        tokenUrl = "https://console.byteplus.com/ark",
        siteUrl = "https://console.byteplus.com/ark",
        hint = "海外版火山方舟 BytePlus ModelArk：创建 Key 后填写对应模型或接入点 ID。",
        models = listOf("seed-1.8", "seed-1.6"),
        contextWindow = 32_000,
    ),
    AiProviderPreset(
        id = "custom",
        name = "自定义",
        baseUrl = "",
        defaultModel = "",
        tokenUrl = "",
        siteUrl = "",
        hint = "填写任意 OpenAI 兼容的完整 chat/completions 地址、模型名和 Token；上下文窗口按实际模型填写。",
        contextWindow = 32_000,
    ),
)

fun aiProviderPreset(id: String): AiProviderPreset =
    AI_PROVIDER_PRESETS.firstOrNull { it.id == id } ?: AI_PROVIDER_PRESETS.first()

private val AI_VISION_MODEL_PATTERN = Regex(
    """(gpt-4o|gpt-4\.1|gpt-4-turbo|gpt-4-vision|gpt-5|chatgpt-4o|o[34](-|$)|claude-3|claude-4|claude-sonnet|claude-opus|gemini|qwen[^\s]*vl|qwen-vl|glm-4v|glm-4\.5v|doubao[^\s]*vision|doubao-seed|kimi[^\s]*vision|kimi-latest|moonshot[^\s]*vision|pixtral|llava|minicpm-v|internvl|step-1v|vision|multimodal|deepseek[^\s]*vl)""",
)

private val AI_TEXT_ONLY_MODEL_PATTERN = Regex(
    """(deepseek-chat|deepseek-reasoner|deepseek-v[23]|deepseek-r1|llama-3|llama3|mixtral|qwen-max|qwen-plus|qwen-turbo|qwen2\.5-72b|qwen2\.5-7b|mistral-large|mistral-small|moonshot-v1|doubao-pro-32k|sonar|sonar-pro)""",
)

internal fun aiModelVisionSupport(model: String): Boolean? {
    val m = model.trim().lowercase(Locale.US)
    if (m.isBlank()) return null
    if (AI_VISION_MODEL_PATTERN.containsMatchIn(m)) return true
    if (AI_TEXT_ONLY_MODEL_PATTERN.containsMatchIn(m)) return false
    return null
}

internal fun aiVisionErrorGuidance(model: String, detail: String): String? {
    val d = detail.lowercase(Locale.US)
    val imageRelated = listOf(
        "image", "vision", "multimodal", "image_url", "content type", "content_type",
        "invalid_type", "unsupported content", "unsupported type", "does not support",
        "unknown variant", "expected text", "图片", "识图", "多模态", "不支持该类型",
    ).any { d.contains(it) }
    val knownTextOnly = aiModelVisionSupport(model) == false
    if (!imageRelated && !knownTextOnly) return null
    if (!imageRelated && listOf(
            "timeout", "超时", "429", "401", "403", "余额", "额度", "频繁", "网络",
        ).any { d.contains(it) }
    ) return null
    return buildString {
        append("当前模型「${model.ifBlank { "未命名" }}」或当前平台接口不支持图片识别（可能是纯文本模型）。\n")
        append("请点顶部模型名或下方「更换模型」，切换支持识图的模型（如 GPT-4o / Gemini / Claude / Qwen-VL 等）后重新发送图片；")
        append("如果当前平台没有识图模型，请点右上角设置切换平台。\n")
        append("PDF / Excel / Word / TXT 等文档已在本机解析为文字，不需要识图模型。\n")
        append("原始错误：${detail.take(160)}")
    }
}

data class AppAiConfig(
    val providerId: String = AI_PROVIDER_PRESETS.first().id,
    val baseUrl: String = AI_PROVIDER_PRESETS.first().baseUrl,
    val model: String = AI_PROVIDER_PRESETS.first().defaultModel,
    val apiKey: String = "",

    val contextWindow: Int = AI_PROVIDER_PRESETS.first().contextWindow,

    val maxTokens: Int = 0,
) {
    val configured: Boolean
        get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()

    val providerName: String
        get() = aiProviderPreset(providerId).name

    val preset: AiProviderPreset get() = aiProviderPreset(providerId)
}

class AppAiConfigStore private constructor(context: Context) {
    internal val appContext: Context = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences("app_ai_prefs", Context.MODE_PRIVATE)

    private val modelKeys: MutableMap<String, String> = loadModelKeys()

    private fun loadModelKeys(): MutableMap<String, String> {
        val map = HashMap<String, String>()
        runCatching {
            val raw = prefs.getString(KEY_MODEL_KEYS, null) ?: return@runCatching
            val o = JSONObject(raw)
            o.keys().forEach { k ->
                val v = o.optString(k, "").trim()
                if (k.isNotBlank() && v.isNotEmpty()) map[k] = v
            }
        }
        return map
    }

    private fun persistModelKeys() {
        prefs.edit().putString(KEY_MODEL_KEYS, JSONObject(modelKeys as Map<*, *>).toString()).apply()
    }

    fun apiKeyForModel(model: String): String = modelKeys[model.trim()].orEmpty()

    fun rememberModelKey(model: String, key: String) {
        val m = model.trim()
        if (m.isBlank()) return
        val k = key.trim()
        if (k.isNotEmpty()) modelKeys[m] = k else modelKeys.remove(m)
        persistModelKeys()
    }

    var config by mutableStateOf(load())
        private set

    internal var replyEffect by mutableStateOf(loadReplyEffect())
        private set

    private fun loadReplyEffect(): AppAiReplyEffect =
        AppAiReplyEffect.fromKey(prefs.getString(KEY_REPLY_EFFECT, null))

    internal fun setReplyEffect(effect: AppAiReplyEffect) {
        if (replyEffect == effect) return
        replyEffect = effect
        prefs.edit().putString(KEY_REPLY_EFFECT, effect.key).apply()
    }

    private fun load(): AppAiConfig {
        val preset = aiProviderPreset(prefs.getString(KEY_PROVIDER, null) ?: AI_PROVIDER_PRESETS.first().id)
        val savedUrl = prefs.getString(KEY_BASE_URL, null).orEmpty()
        val savedModel = prefs.getString(KEY_MODEL, null).orEmpty().ifBlank { preset.defaultModel }
        val savedWindow = prefs.getInt(KEY_CONTEXT_WINDOW, 0)
        val savedMaxTokens = prefs.getInt(KEY_MAX_TOKENS, 0)

        val legacyKey = prefs.getString(KEY_TOKEN, "").orEmpty()
        val key = modelKeys[savedModel]?.takeIf { it.isNotBlank() } ?: legacyKey

        if (key.isNotBlank() && modelKeys[savedModel].orEmpty().isBlank()) {
            modelKeys[savedModel] = key
            persistModelKeys()
        }
        return AppAiConfig(
            providerId = preset.id,
            baseUrl = savedUrl.ifBlank { preset.baseUrl },
            model = savedModel,
            apiKey = key,
            contextWindow = if (savedWindow > 0) savedWindow else preset.contextWindow,
            maxTokens = if (savedMaxTokens > 0) savedMaxTokens else preset.maxTokens,
        )
    }

    fun save(config: AppAiConfig) {
        commit(config)
    }

    private fun commit(config: AppAiConfig) {

        val model = config.model.trim()
        if (model.isNotBlank()) {
            if (config.apiKey.isNotBlank()) modelKeys[model] = config.apiKey.trim()
            else modelKeys.remove(model)
            persistModelKeys()
        }
        prefs.edit()
            .putString(KEY_PROVIDER, config.providerId)
            .putString(KEY_BASE_URL, config.baseUrl)
            .putString(KEY_MODEL, config.model)
            .putString(KEY_TOKEN, config.apiKey)
            .putInt(KEY_CONTEXT_WINDOW, config.contextWindow)
            .putInt(KEY_MAX_TOKENS, config.maxTokens)
            .apply()
        this.config = config
    }

    fun clearToken() {
        save(config.copy(apiKey = ""))
    }

    companion object {
        private const val KEY_PROVIDER = "provider_id"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_TOKEN = "api_key"
        private const val KEY_CONTEXT_WINDOW = "context_window"
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val KEY_MODEL_KEYS = "model_keys"
        private const val KEY_REPLY_EFFECT = "reply_effect"

        @Volatile
        private var instance: AppAiConfigStore? = null

        fun get(context: Context): AppAiConfigStore =
            instance ?: synchronized(this) {
                instance ?: AppAiConfigStore(context.applicationContext).also { instance = it }
            }
    }
}

@Composable
fun rememberAppAiConfigStore(): AppAiConfigStore {
    val context = LocalContext.current
    return remember(context) { AppAiConfigStore.get(context) }
}

data class AiTool(
    val name: String,
    val label: String,
    val description: String,
    val parameters: org.json.JSONObject,
    val execute: suspend (org.json.JSONObject) -> String,
)

data class AiAgentSpec(
    val systemPrompt: () -> String,
    val tools: () -> List<AiTool>,
    val maxToolRounds: Int = 8,

    val contextWindow: Int = 0,

    val captureDataSnapshot: (() -> String?)? = null,

    val restoreDataSnapshot: (suspend (String) -> Boolean)? = null,
)

internal data class AiToolCall(
    val id: String,
    val name: String,
    val arguments: String,
)

internal data class AiEngineMessage(
    val role: String,
    val content: String,
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val imageDataUrls: List<String> = emptyList(),

    val reasoning: String = "",
)

internal data class AiTurnResult(
    val content: String,
    val toolCalls: List<AiToolCall>,
    val reasoning: String = "",
    val usage: AiUsage = AiUsage(),
)

data class AiUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
) {
    val totalTokens: Int get() = promptTokens + completionTokens
}

data class AiContextInfo(
    val estimatedTokens: Int,
    val contextWindow: Int,
    val compacted: Boolean,
) {
    val ratio: Float
        get() = if (contextWindow > 0) (estimatedTokens.toFloat() / contextWindow.toFloat()).coerceIn(0f, 1f) else 0f
}

enum class AiChatRole { User, Assistant }

enum class AiAttachmentKind { Image, File }

data class AiPendingAttachment(
    val uri: String,
    val name: String,
    val mime: String,
    val size: Long,
    val kind: AiAttachmentKind,
)

data class AiChatAttachment(
    val name: String,
    val mime: String,
    val size: Long,
    val kind: AiAttachmentKind,
)

enum class AiToolCallStatus { Running, Done, Failed }

data class AiToolCallUi(
    val id: String,
    val name: String,
    val label: String,
    val status: AiToolCallStatus = AiToolCallStatus.Running,
    val arguments: String = "",
    val subtitle: String = "",
    val result: String = "",
)

data class AiThinkingBlock(
    val text: String,
    val complete: Boolean = false,
)

data class AiChatMessage(
    val id: String,
    val role: AiChatRole,
    val text: String = "",
    val streaming: Boolean = false,
    val error: Boolean = false,
    val thinking: AiThinkingBlock? = null,
    val toolCalls: List<AiToolCallUi> = emptyList(),
    val attachments: List<AiChatAttachment> = emptyList(),

    val compacted: Boolean = false,

    val usage: AiUsage? = null,

    val latencyMs: Long = 0L,

    val interrupted: Boolean = false,
)

internal data class AiConversationSnapshot(
    val version: Int = AiConversationSnapshot.VERSION,
    val featureKey: String,
    val sessionId: String,
    val idSeq: Long,
    val messages: List<AiChatMessage>,
    val engineHistory: List<AiEngineMessage>,
    val summary: String = "",
    val updatedAt: Long = 0L,
) {
    companion object {
        const val VERSION = 1
    }
}

data class AiSessionMeta(
    val sessionId: String,
    val title: String,
    val preview: String,
    val updatedAt: Long,
    val pinned: Boolean = false,
)
