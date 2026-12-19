package com.pureai.assistant

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

internal enum class AppAiReplyEffect(val key: String, val label: String) {
    None("none", "无"),
    Flow("flow", "流光"),
    Fog("fog", "柔雾"),
    Hologram("holo", "幻彩"),
    Aurora("aurora", "极光"),
    FlowBand("band", "流霞"),
    EdgeAura("edge", "彩边");

    companion object {
        fun fromKey(key: String?): AppAiReplyEffect =
            AppAiReplyEffect.entries.firstOrNull { it.key == key } ?: Flow
    }
}

@Composable
internal fun AppAiReplyEffectOverlay(
    effect: AppAiReplyEffect,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    if (effect == AppAiReplyEffect.None) return
    val reduceMotion = reduceMotionEnabled()
    val progress = remember(effect) { Animatable(0f) }
    LaunchedEffect(active, reduceMotion, effect) {
        val target = if (active) 1f else 0f
        if (reduceMotion) {
            progress.snapTo(target)
        } else {
            progress.animateTo(
                target,
                tween(durationMillis = if (active) 760 else 480),
            )
        }
    }
    val shown by remember(effect) { derivedStateOf { progress.value > 0f } }
    val running = active || shown

    var time by remember(effect) { mutableFloatStateOf(0f) }
    if (!running) return

    if (!reduceMotion) {
        LaunchedEffect(effect) {
            var last = withFrameMillis { it }
            while (true) {
                withFrameMillis { now ->
                    time += (now - last) / 1000f
                    last = now
                }
            }
        }
    }

    val spec = remember(effect) { buildAuraSpec(effect) }
    Canvas(modifier) {
        val p = progress.value.coerceIn(0f, 1f)
        if (p <= 0f) return@Canvas
        drawAura(spec, size, if (reduceMotion) 0f else time, p)
    }
}

private data class AuraBlob(

    val radiusFrac: Float,

    val alpha: Float,

    val speed: Float,

    val phase: Float,

    val breath: Float,

    val breathSpeed: Float,

    val stretch: Float = 1f,

    val rotationDeg: Float = 0f,

    val spinDeg: Float = 0f,

    val paletteShift: Float = 0f,

    val paletteRate: Float = 0.04f,

    val core: Float = 0f,

    val inset: Float = 0f,
)

private data class AuraBand(
    val palette: List<Color>,

    val count: Int = 14,

    val heightFrac: Float = 0.26f,

    val alpha: Float = 0.42f,

    val speed: Float = 0.07f,

    val waveSpeed: Float = 1.0f,

    val coreAlpha: Float = 0.22f,

    val edgeMist: Boolean = false,
)

private data class AuraSpec(
    val palette: List<Color>,
    val blobs: List<AuraBlob>,
    val intensity: Float = 1f,

    val band: AuraBand? = null,
)

private fun buildAuraSpec(effect: AppAiReplyEffect): AuraSpec = when (effect) {
    AppAiReplyEffect.Flow -> {
        val palette = listOf(
            Color(0xFF6EC6FF),
            Color(0xFF8E7CFF),
            Color(0xFF5FE3FF),
            Color(0xFF7D8BFF),
        )
        val count = 12
        val blobs = List(count) { i ->
            val vary = sin(i * 1.73f + 0.5f)
            val dir = if (i % 2 == 0) 1f else -1f
            AuraBlob(
                radiusFrac = 0.15f + 0.03f * vary,
                alpha = 0.44f,
                speed = dir * (0.022f + (i % 3) * 0.006f),
                phase = i / count.toFloat(),
                breath = 0.16f,
                breathSpeed = 0.9f + 0.12f * (i % 4),
                paletteShift = i * 0.21f,
                paletteRate = 0.06f,
                core = 0.4f,
                inset = 0.006f,
            )
        }
        AuraSpec(palette = palette, blobs = blobs, intensity = 1f)
    }


    AppAiReplyEffect.Fog -> {
        val palette = listOf(
            Color(0xFF8FB8FF),
            Color(0xFFB79CFF),
            Color(0xFF8FE3FF),
            Color(0xFFA9C6FF),
            Color(0xFFC9B4FF),
        )
        val count = 14
        val blobs = List(count) { i ->
            val vary = sin(i * 2.37f)
            val dir = if (i % 2 == 0) 1f else -1f
            AuraBlob(
                radiusFrac = 0.36f + 0.08f * vary,
                alpha = 0.34f,
                speed = dir * (0.011f + (i % 3) * 0.0035f),
                phase = i / count.toFloat(),
                breath = 0.08f + 0.06f * ((i + 1) % 3) / 2f,
                breathSpeed = 0.55f + 0.14f * (i % 4),
                paletteShift = i * 0.17f,
                paletteRate = 0.018f,
            )
        }
        AuraSpec(palette = palette, blobs = blobs, intensity = 1f)
    }

    AppAiReplyEffect.Hologram -> {
        val palette = listOf(
            Color(0xFFFF6FD8),
            Color(0xFFA877FF),
            Color(0xFF57D8FF),
            Color(0xFF6C8BFF),
            Color(0xFFFFA86B),
            Color(0xFFFF7AC8),
        )
        val count = 9
        val blobs = buildList {
            repeat(count) { i ->
                val vary = sin(i * 1.91f + 0.6f)
                val dir = if (i % 2 == 0) 1f else -1f
                add(
                    AuraBlob(
                        radiusFrac = 0.27f + 0.10f * vary,
                        alpha = 0.44f,
                        speed = dir * (0.028f + (i % 3) * 0.008f),
                        phase = i / count.toFloat(),
                        breath = 0.18f + 0.12f * ((i + 1) % 3) / 2f,
                        breathSpeed = 1.15f + 0.22f * (i % 4),
                        paletteShift = i * 0.23f,
                        paletteRate = 0.085f,
                        core = 0.55f,
                    ),
                )
            }

            repeat(4) { i ->
                add(
                    AuraBlob(
                        radiusFrac = 0.074f + 0.018f * i,
                        alpha = 0.52f,
                        speed = (if (i % 2 == 0) 1f else -1f) * (0.045f + i * 0.012f),
                        phase = 0.14f + i * 0.27f,
                        breath = 0.38f,
                        breathSpeed = 2.3f + i * 0.5f,
                        paletteShift = i * 0.31f,
                        paletteRate = 0.12f,
                        core = 1f,
                        inset = 0.015f,
                    ),
                )
            }
        }

        AuraSpec(
            palette = palette,
            blobs = blobs,
            intensity = 1f,
            band = AuraBand(
                palette = palette,
                count = 14,
                heightFrac = 0.24f,
                alpha = 0.30f,
                speed = 0.055f,
                waveSpeed = 1.05f,
                coreAlpha = 0.16f,
            ),
        )
    }

    AppAiReplyEffect.Aurora -> {
        val palette = listOf(
            Color(0xFF4DFFB6),
            Color(0xFF39E0E8),
            Color(0xFF6A8CFF),
            Color(0xFFB080FF),
            Color(0xFF4DFFD0),
        )
        val count = 8
        val blobs = List(count) { i ->
            val vary = sin(i * 2.13f + 1.1f)
            val dir = if (i % 2 == 0) 1f else -1f
            AuraBlob(
                radiusFrac = 0.34f + 0.06f * vary,
                alpha = 0.36f,
                speed = dir * (0.014f + (i % 2) * 0.006f),
                phase = i / count.toFloat(),
                breath = 0.12f + 0.06f * ((i + 1) % 3) / 2f,
                breathSpeed = 0.72f + 0.18f * (i % 4),
                stretch = 2.1f + 0.5f * vary,
                rotationDeg = -42f + 16f * sin(i * 1.3f),
                spinDeg = dir * (5f + (i % 3) * 3f),
                paletteShift = i * 0.19f,
                paletteRate = 0.045f,
                core = 0.28f,
                inset = 0.01f,
            )
        }
        AuraSpec(palette = palette, blobs = blobs, intensity = 1f)
    }

    AppAiReplyEffect.FlowBand -> {
        val palette = listOf(
            Color(0xFFFF7EC8),
            Color(0xFFFF9C7D),
            Color(0xFFFFD08A),
            Color(0xFFC39BFF),
            Color(0xFF7FD4FF),
        )
        AuraSpec(
            palette = palette,
            blobs = emptyList(),
            intensity = 1f,
            band = AuraBand(
                palette = palette,
                count = 16,
                heightFrac = 0.29f,
                alpha = 0.46f,
                speed = 0.075f,
                waveSpeed = 1.15f,
                coreAlpha = 0.26f,
                edgeMist = true,
            ),
        )
    }

    AppAiReplyEffect.EdgeAura -> {
        val palette = listOf(
            Color(0xFFDFFF6B),
            Color(0xFF9BFF6B),
            Color(0xFF4CE8A8),
            Color(0xFF4FD4FF),
            Color(0xFF5B8CFF),
            Color(0xFF7CF0FF),
        )
        val count = 18
        val blobs = buildList {
            repeat(count) { i ->
                val vary = sin(i * 2.11f + 0.4f)
                val dir = if (i % 2 == 0) 1f else -1f
                add(
                    AuraBlob(
                        radiusFrac = 0.34f + 0.07f * vary,
                        alpha = 0.36f,
                        speed = dir * (0.008f + (i % 3) * 0.0025f),
                        phase = i / count.toFloat(),
                        breath = 0.12f + 0.06f * ((i + 1) % 3) / 2f,
                        breathSpeed = 0.62f + 0.16f * (i % 4),
                        paletteShift = i * 0.045f,
                        paletteRate = 0.03f,
                        core = if (i % 5 == 0) 0.22f else 0f,
                    ),
                )
            }

            repeat(2) { i ->
                add(
                    AuraBlob(
                        radiusFrac = 0.10f + 0.02f * i,
                        alpha = 0.62f,
                        speed = 0.035f + i * 0.012f,
                        phase = 0.06f + i * 0.47f,
                        breath = 0.30f,
                        breathSpeed = 1.8f + i * 0.6f,
                        paletteShift = i * 0.28f,
                        paletteRate = 0.06f,
                        core = 1f,
                        inset = 0.012f,
                    ),
                )
            }
        }
        AuraSpec(palette = palette, blobs = blobs, intensity = 1f)
    }

    else -> AuraSpec(palette = listOf(Color.White), blobs = emptyList())
}

private fun DrawScope.drawAura(spec: AuraSpec, size: Size, time: Float, progress: Float) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val short = min(w, h)

    spec.band?.let { drawAuraBand(it, w, h, short, time, progress) }
    if (spec.blobs.isEmpty()) return
    val corner = short * 0.12f
    val count = spec.blobs.size
    val center = Offset(w / 2f, h / 2f)
    spec.blobs.forEachIndexed { index, blob ->
        val t = blob.phase + index / count.toFloat() + time * blob.speed
        val wrapped = t - floor(t)
        var pos = perimeterPoint(wrapped, w, h, corner)
        if (blob.inset > 0f) {
            pos = Offset(
                pos.x + (center.x - pos.x) * blob.inset,
                pos.y + (center.y - pos.y) * blob.inset,
            )
        }
        val breath = 1f + blob.breath * sin(time * blob.breathSpeed + blob.phase * 6.2831853f)
        val radius = short * blob.radiusFrac * breath
        val color = sampleAuraColor(spec.palette, wrapped + time * blob.paletteRate + blob.paletteShift)
        val alpha = (blob.alpha * progress * spec.intensity).coerceIn(0f, 1f)
        if (alpha <= 0.002f) return@forEachIndexed
        drawAuraBlob(
            center = pos,
            radius = radius,
            color = color,
            alpha = alpha,
            stretch = blob.stretch,
            rotationDeg = blob.rotationDeg + time * blob.spinDeg,
            core = blob.core,
        )
    }
}

private fun DrawScope.drawAuraBlob(
    center: Offset,
    radius: Float,
    color: Color,
    alpha: Float,
    stretch: Float,
    rotationDeg: Float,
    core: Float,
) {
    if (radius <= 0f) return
    val brush = Brush.radialGradient(
        colorStops = arrayOf(
            0f to color.copy(alpha = alpha),
            0.16f to color.copy(alpha = alpha * 0.86f),
            0.36f to color.copy(alpha = alpha * 0.56f),
            0.58f to color.copy(alpha = alpha * 0.28f),
            0.80f to color.copy(alpha = alpha * 0.09f),
            1f to color.copy(alpha = 0f),
        ),
        center = center,
        radius = radius,
    )
    withTransform({
        if (rotationDeg != 0f) rotate(degrees = rotationDeg, pivot = center)
        if (stretch != 1f) scale(scaleX = stretch, scaleY = 1f, pivot = center)
    }) {
        drawCircle(brush = brush, radius = radius, center = center)
    }
    if (core > 0f) {
        val coreAlpha = (alpha * core).coerceIn(0f, 1f)
        val coreBrush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = coreAlpha),
                0.45f to Color.White.copy(alpha = coreAlpha * 0.4f),
                1f to Color.White.copy(alpha = 0f),
            ),
            center = center,
            radius = radius * 0.42f,
        )
        drawCircle(brush = coreBrush, radius = radius * 0.42f, center = center)
    }
}

private fun DrawScope.drawAuraBand(
    band: AuraBand,
    w: Float,
    h: Float,
    short: Float,
    time: Float,
    progress: Float,
) {
    val n = band.count.coerceAtLeast(2)
    for (i in 0 until n) {
        val f = i / (n - 1f)

        val sway = sin(time * band.waveSpeed * 0.55f + i * 0.55f) * w * 0.045f
        val bob = sin(time * band.waveSpeed * 0.8f + i * 0.9f) * short * 0.018f
        val center = Offset(f * w + sway, h - short * 0.02f + bob)
        val radius = short * band.heightFrac * (1f + 0.14f * sin(time * 0.7f + i * 1.7f))
        val color = sampleAuraColor(band.palette, f * 1.25f + time * band.speed)
        val pulse = 0.72f + 0.28f * sin(time * 1.35f - i * 0.62f)
        val alpha = (band.alpha * pulse * progress).coerceIn(0f, 1f)
        if (alpha <= 0.002f) continue
        drawAuraBlob(
            center = center,
            radius = radius,
            color = color,
            alpha = alpha,
            stretch = 1.55f,
            rotationDeg = 0f,
            core = 0f,
        )
    }

    if (band.coreAlpha > 0f) {
        val corePulse = 0.75f + 0.25f * sin(time * 1.1f + 0.6f)
        val coreX = w * 0.5f + sin(time * 0.5f) * w * 0.08f
        drawAuraBlob(
            center = Offset(coreX, h - short * 0.02f),
            radius = short * band.heightFrac * 0.88f,
            color = Color(0xFFFFF0F6),
            alpha = (band.coreAlpha * corePulse * progress).coerceIn(0f, 1f),
            stretch = 1.8f,
            rotationDeg = 0f,
            core = 0f,
        )
    }

    if (band.edgeMist) {
        val mistPulse = 0.85f + 0.15f * sin(time * 0.8f + 1.2f)
        val mistAlpha = (0.16f * mistPulse * progress).coerceIn(0f, 1f)
        val palette = band.palette
        drawAuraBlob(
            center = Offset(0f, h - short * 0.10f),
            radius = short * 0.34f,
            color = palette.first(),
            alpha = mistAlpha,
            stretch = 1f,
            rotationDeg = 0f,
            core = 0f,
        )
        drawAuraBlob(
            center = Offset(w, h - short * 0.10f),
            radius = short * 0.34f,
            color = palette.last(),
            alpha = mistAlpha,
            stretch = 1f,
            rotationDeg = 0f,
            core = 0f,
        )
    }
}

private fun sampleAuraColor(palette: List<Color>, t: Float): Color {
    val n = palette.size
    if (n == 1) return palette[0]
    val x = (t - floor(t)) * n
    val i = floor(x).toInt() % n
    val f = x - floor(x)
    return lerp(palette[i], palette[(i + 1) % n], f)
}

private fun perimeterPoint(t: Float, w: Float, h: Float, r: Float): Offset {
    val sw = (w - 2f * r).coerceAtLeast(0f)
    val sh = (h - 2f * r).coerceAtLeast(0f)
    val arc = (PI * r / 2.0).toFloat()
    val total = 2f * sw + 2f * sh + 4f * arc
    if (total <= 0f) return Offset(w / 2f, h / 2f)
    var d = (t - floor(t)) * total

    if (d <= sw) return Offset(r + d, 0f)
    d -= sw

    if (d <= arc) {
        val a = if (arc > 0f) -PI.toFloat() / 2f + (d / arc) * (PI.toFloat() / 2f) else 0f
        return Offset(w - r + cos(a) * r, r + sin(a) * r)
    }
    d -= arc

    if (d <= sh) return Offset(w, r + d)
    d -= sh

    if (d <= arc) {
        val a = if (arc > 0f) (d / arc) * (PI.toFloat() / 2f) else PI.toFloat() / 2f
        return Offset(w - r + cos(a) * r, h - r + sin(a) * r)
    }
    d -= arc

    if (d <= sw) return Offset(w - r - d, h)
    d -= sw

    if (d <= arc) {
        val a = if (arc > 0f) PI.toFloat() / 2f + (d / arc) * (PI.toFloat() / 2f) else PI.toFloat()
        return Offset(r + cos(a) * r, h - r + sin(a) * r)
    }
    d -= arc

    if (d <= sh) return Offset(0f, h - r - d)
    d -= sh

    val a = if (arc > 0f) PI.toFloat() + (d.coerceAtMost(arc) / arc) * (PI.toFloat() / 2f) else PI.toFloat()
    return Offset(r + cos(a) * r, r + sin(a) * r)
}

@Composable
private fun reduceMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val scale = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return scale == 0f
}
