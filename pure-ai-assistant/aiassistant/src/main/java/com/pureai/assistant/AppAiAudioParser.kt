package com.pureai.assistant

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.util.Locale

internal const val AI_AUDIO_MAX_BYTES = 50L * 1024L * 1024L

private val AI_AUDIO_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "wma", "amr", "ape", "mka", "m4b", "aiff", "aif",
)

internal fun isAudioAttachment(name: String, mime: String): Boolean {
    val m = mime.lowercase(Locale.US)
    if (m.startsWith("audio/") || m == "application/ogg" || m == "application/x-flac") return true
    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
    return ext in AI_AUDIO_EXTENSIONS
}

internal suspend fun parseAiAudio(
    ctx: Context,
    uri: Uri,
    name: String,
    mime: String,
    size: Long,
    @Suppress("UNUSED_PARAMETER") charLimit: Int,
): AiDocParseResult {
    if (size > AI_AUDIO_MAX_BYTES) {
        return AiDocParseResult(error = "音频「$name」超过 50MB，请截取片段或压缩后再上传。")
    }
    val meta = readAudioMeta(ctx, uri, name, mime)
    if (meta.isBlank()) {
        return AiDocParseResult(
            error = "未能从音频「$name」读取到信息；如果只是纯音乐，可以告诉我文件名让我帮你分析。",
        )
    }
    return AiDocParseResult(
        label = "音频信息",
        content = meta,
        note = "仅读取本地音频元数据，不做语音转写",
    )
}

private fun readAudioMeta(ctx: Context, uri: Uri, name: String, mime: String): String {
    val rows = ArrayList<Pair<String, String>>()
    val mmr = MediaMetadataRetriever()
    try {
        mmr.setDataSource(ctx, uri)
        fun get(key: Int): String = runCatching { mmr.extractMetadata(key) ?: "" }.getOrDefault("").trim()
        val durationMs = get(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull()
        if (durationMs != null && durationMs > 0) rows.add("时长" to formatDuration(durationMs))
        get(MediaMetadataRetriever.METADATA_KEY_TITLE).takeIf { it.isNotEmpty() }?.let { rows.add("标题" to it) }
        get(MediaMetadataRetriever.METADATA_KEY_ARTIST).takeIf { it.isNotEmpty() }?.let { rows.add("艺术家" to it) }
        get(MediaMetadataRetriever.METADATA_KEY_ALBUM).takeIf { it.isNotEmpty() }?.let { rows.add("专辑" to it) }
        get(MediaMetadataRetriever.METADATA_KEY_BITRATE).takeIf { it.isNotEmpty() }?.let { b ->
            b.toLongOrNull()?.let { if (it > 0) rows.add("比特率" to "${it / 1000} kbps") }
        }
        get(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).takeIf { it.isNotEmpty() }?.let { rows.add("格式" to it) }
        get(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE).takeIf { it.isNotEmpty() }?.let { rows.add("采样率" to it) }
    } catch (_: Exception) {
    } finally {
        runCatching { mmr.release() }
    }
    if (rows.isEmpty()) return ""
    return "文件名：${name}\n" + rows.joinToString("\n") { (k, v) -> "$k：$v" }
}

private fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}
