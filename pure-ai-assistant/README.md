# Pure AI Assistant

Android 端轻量的内置 AI 助手（Jetpack Compose），兼容任意 OpenAI 格式的 `chat/completions` 接口。只保留基础对话能力，不含宿主业务子功能、账号体系或后台接口。

## 功能

- 多平台预设：Agnes / DeepSeek / 硅基流动 / 阿里百炼 / Kimi / 智谱 / OpenAI / Gemini / OpenRouter / 火山方舟 / Groq / Mistral / Perplexity / BytePlus / 自定义
- 流式对话：SSE 解析、思考过程折叠展示、重试与超时控制
- 会话管理：多会话保存、重命名、置顶、删除、清空、重新生成、模型切换
- 工具调用：多轮 Function Calling 循环，可通过 `tools` 注入自定义工具
- 上下文管理：token 估算、超限自动压缩、上下文占用展示
- 附件解析：图片（识图模型优先，纯文本模型回退本机 OCR）、PDF / Office / EPUB / 文本文件、音频元数据
- 长期记忆：按 `featureKey` 隔离的本地记忆存储与 `memory` 工具
- 回复动效：无 / 流光 / 柔雾 / 幻彩 / 极光 / 流霞 / 彩边
- 三级配置：平台 Token、模型名称、接口地址、上下文窗口、Max Tokens

## 目录结构

```
aiassistant/                        库模块（引入到你的工程）
  src/main/java/com/pureai/assistant/
    AppAiAssistant.kt               对外入口 AppAiAssistantContent
    AppAiUi.kt                      对话页 / 配置面板 / 会话与模型选择
    AiUiKit.kt                      内置 UI 基础组件
    AppAiConversation.kt            对话状态机：发送、流式、工具循环、压缩、撤销
    AiClient.kt                     OpenAI 兼容 SSE 客户端
    AiModels.kt                     配置存储、平台预设、数据模型
    AppAiSessionStore.kt            会话持久化
    AppAiMemoryStore.kt             长期记忆存储
    AppAiMemoryTool.kt              memory 工具
    AppAiDocParser.kt               文档 / 图片 OCR 解析
    AppAiAudioParser.kt             音频元数据解析
    AppAiReplyEffects.kt            回复动效
    AiTextPacer.kt                  流式文字节流
    AiToolKit.kt / AiSchemaKit.kt / AiToolJsonUtils.kt
sample/                             示例 App
```

## 快速开始

要求：Android Studio 与 Gradle 9.x、AGP 9.3、Kotlin 2.4、`compileSdk 37`、`minSdk 26`。

```bash
./gradlew :sample:assembleDebug
```

在业务页面中直接组合：

```kotlin
AppAiAssistantContent(
    featureKey = "demo",
    systemPrompt = { "你是一个示例应用内置的 AI 助手。" },
    tools = { emptyList() },
    intro = "可以直接提问，也可以让我读取图片、文档或音频信息。",
    quickPrompts = listOf("把一句话介绍改写成三条要点"),
    onBack = { finish() },
    modifier = Modifier.fillMaxSize(),
)
```

### 参数

| 参数 | 说明 |
| --- | --- |
| `featureKey` | 功能域标识，用于隔离会话与长期记忆 |
| `systemPrompt` | 当前功能的职责提示词 |
| `tools` | 返回可供模型调用的工具列表（`AiTool`） |
| `intro` | 空会话时的引导文案 |
| `quickPrompts` | 空会话时的快捷提问 |
| `emptyTitle` | 空会话标题，默认「AI 助手」 |
| `contextWindow` | 上下文窗口 token 上限，超过后自动压缩 |
| `dynamicContext` | 每次请求前拼接的实时上下文 |
| `captureDataSnapshot` / `restoreDataSnapshot` | 工具修改业务数据后的撤销支持 |
| `onBack` | 未配置或进入连接页时点击返回的回调 |

### 自定义工具

```kotlin
AiTool(
    name = "get_weather",
    label = "查询天气",
    description = "根据城市名查询天气",
    parameters = schemaObject(
        required = listOf("city"),
        properties = mapOf("city" to schemaString("城市名")),
    ),
) { args ->
    // 返回字符串结果
    "晴，24℃"
}
```

## 隐私与数据

- 全部配置、会话、记忆均保存在应用私有 `SharedPreferences` 中
- 不包含任何账号体系、云端同步、上传、统计、埋点或后台接口
- API Key 仅保存在本机，仅在请求时作为 `Authorization` 头发送到用户配置的 `baseUrl`
- 附件解析在设备本地完成（ML Kit 文字识别、PDFBox 文本提取），图片仅在用户配置了识图模型时发送给模型服务

## 依赖

- Jetpack Compose（BOM 2026.09.00）、Material3、Material Icons Extended
- OkHttp 5、Kotlin Coroutines
- ML Kit Text Recognition (Chinese)
- PDFBox Android

## 许可

[MIT](LICENSE)
