package com.pureai.assistant

import kotlinx.coroutines.delay

internal class AiTextPacer(
    private val delayFn: suspend (Long) -> Unit = ::delay,
) {

    var released: Int = 0
        private set

    private var lastFrameMs: Long = 0L

    suspend fun pace(targetChars: Int, onRelease: suspend (Int, Int) -> Unit) {
        if (targetChars <= released) return
        var firstFrame = lastFrameMs == 0L
        while (released < targetChars) {
            val now = System.currentTimeMillis()
            if (!firstFrame && now - lastFrameMs > STALL_SNAP_MS) {
                val from = released
                released = targetChars
                onRelease(from, released)
                break
            }
            val elapsedS = if (firstFrame) 0f else maxOf((now - lastFrameMs) / 1000f, FRAME_MS / 1000f)
            val step = advance(released.toFloat(), targetChars.toFloat(), elapsedS).toInt()
            if (step <= 0) {
                delayFn(FRAME_MS)
                lastFrameMs = System.currentTimeMillis()
                firstFrame = false
                continue
            }
            val from = released
            released = (released + step).coerceAtMost(targetChars)
            onRelease(from, released)
            if (released < targetChars) delayFn(FRAME_MS)
            lastFrameMs = System.currentTimeMillis()
            firstFrame = false
        }
        lastFrameMs = System.currentTimeMillis()
    }

    fun reset() {
        released = 0
        lastFrameMs = 0L
    }

    fun syncReleased(value: Int) {
        if (value > released) released = value
    }

    companion object {
        internal fun advance(current: Float, target: Float, elapsedSeconds: Float): Float {
            if (current >= target) return target
            val backlog = target - current
            val speed = maxOf(BASE_CHARS_PER_SECOND, backlog / CATCH_UP_SECONDS)
                .coerceAtMost(MAX_CHARS_PER_SECOND)
            val step = speed * elapsedSeconds.coerceIn(0f, MAX_FRAME_SECONDS)
            return (current + step).coerceAtMost(target)
        }

        const val BASE_CHARS_PER_SECOND = 36f
        const val MAX_CHARS_PER_SECOND = 240f
        const val CATCH_UP_SECONDS = 0.20f
        const val MAX_FRAME_SECONDS = 0.05f
        const val STALL_SNAP_MS = 250L
        const val FRAME_MS = 50L
    }
}
