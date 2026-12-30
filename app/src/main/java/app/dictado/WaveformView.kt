package app.dictado

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin

/**
 * Animated waveform inside the bubble: rounded bars that follow the microphone level, plus a ring that glows
 * with it. [level] takes the raw RMS of the audio and is safe to set from any thread.
 */
class WaveformView(context: Context) : View(context) {

    /** RMS of the latest audio slice, in the range 0..1. */
    @Volatile var level = 0f

    var active = false
        set(value) {
            if (field == value) return
            field = value
            if (value) { shown = 0f; lastFrame = 0L; postInvalidateOnAnimation() }
        }

    private val density = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE }

    private val bar = RectF()
    private var shown = 0f        // smoothed, normalized level
    private var lastFrame = 0L
    private var t = 0f            // seconds since start, drives the bar motion

    override fun onDraw(canvas: Canvas) {
        if (!active) return
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = now
        t += dt

        // Fast attack, slower release, so syllables pop and pauses fade out gently.
        val target = normalize(level)
        val tau = if (target > shown) 0.05f else 0.22f
        shown += (target - shown) * (1f - exp(-dt / tau))

        val cx = width / 2f
        val cy = height / 2f

        val ring = 2f * density
        ringPaint.strokeWidth = ring
        ringPaint.alpha = (30 + 150 * shown).toInt()
        canvas.drawCircle(cx, cy, min(cx, cy) - ring / 2f - shown * 2f * density, ringPaint)

        val barW = 3.2f * density
        val gap = 2.6f * density
        val minH = barW
        val maxH = 24f * density
        val x0 = cx - (BARS - 1) * (barW + gap) / 2f
        for (i in 0 until BARS) {
            // Each bar wobbles at its own speed, so the shape keeps changing while the level holds.
            val wobble = 0.55f + 0.45f * sin(t * SPEED[i] + PHASE[i])
            val idle = 0.08f * (0.5f + 0.5f * sin(t * 2.4f + i * 0.9f))
            val h = minH + (maxH - minH) * (ENVELOPE[i] * shown * wobble + idle).coerceAtMost(1f)
            val x = x0 + i * (barW + gap)
            bar.set(x - barW / 2f, cy - h / 2f, x + barW / 2f, cy + h / 2f)
            canvas.drawRoundRect(bar, barW / 2f, barW / 2f, barPaint)
        }
        postInvalidateOnAnimation()
    }

    /** Maps RMS to 0..1 on a log scale: about -55 dBFS is silence, -15 dBFS is a loud voice. */
    private fun normalize(rms: Float): Float {
        val db = 20f * log10(rms + 1e-6f)
        return ((db + 55f) / 40f).coerceIn(0f, 1f)
    }

    private companion object {
        const val BARS = 5
        val ENVELOPE = floatArrayOf(0.45f, 0.75f, 1f, 0.75f, 0.45f)
        val SPEED = floatArrayOf(9.1f, 11.7f, 8.3f, 12.9f, 10.2f)
        val PHASE = floatArrayOf(0f, 1.7f, 3.1f, 0.8f, 2.4f)
    }
}
