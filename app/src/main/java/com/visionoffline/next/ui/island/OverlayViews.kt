package com.visionoffline.next.ui.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import com.visionoffline.next.theme.NexaThemeSpec
import kotlin.math.sin

/**
 * Lightweight in-memory icon cache so repeated overlay updates never stall
 * on PackageManager disk lookups.
 */
internal object AppIconCache {
    private val cache = LruCache<String, Drawable>(48)

    fun load(context: Context, packageName: String): Drawable? {
        cache.get(packageName)?.let { return it }
        val loaded = runCatching {
            context.packageManager.getApplicationIcon(packageName)
        }.getOrNull() ?: return null
        cache.put(packageName, loaded)
        return loaded
    }

    fun clear() {
        cache.evictAll()
    }
}

internal object GlassDrawableFactory {
    fun idlePill(theme: NexaThemeSpec, radiusPx: Float, strokePx: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.argb(242, 8, 10, 20), Color.argb(242, 16, 19, 36))
        ).apply {
            cornerRadius = radiusPx
            setStroke(strokePx, withAlpha(theme.glassBorderInt, 90))
        }

    fun compactPill(theme: NexaThemeSpec, radiusPx: Float, strokePx: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(238, 11, 14, 28),
                blend(Color.argb(238, 18, 22, 46), theme.accentStartInt, 0.14f)
            )
        ).apply {
            cornerRadius = radiusPx
            setStroke(strokePx, withAlpha(theme.glassBorderInt, 145))
        }

    fun glassPanel(theme: NexaThemeSpec, radiusPx: Float, strokePx: Int): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                withAlpha(theme.bgTopInt, 232),
                withAlpha(theme.glassSurfaceInt, 226),
                withAlpha(theme.bgBottomInt, 240)
            )
        ).apply {
            cornerRadius = radiusPx
            setStroke(strokePx, withAlpha(theme.glassBorderInt, 165))
        }

    fun glassCard(theme: NexaThemeSpec, radiusPx: Float, strokePx: Int, active: Boolean = false): GradientDrawable {
        val fill = if (active) {
            intArrayOf(withAlpha(theme.accentStartInt, 195), withAlpha(theme.accentEndInt, 180))
        } else {
            intArrayOf(Color.argb(58, 255, 255, 255), Color.argb(26, 200, 215, 255))
        }
        val border = if (active) withAlpha(Color.WHITE, 140) else withAlpha(theme.glassBorderInt, 105)
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, fill).apply {
            cornerRadius = radiusPx
            setStroke(strokePx, border)
        }
    }

    fun badgePill(theme: NexaThemeSpec, radiusPx: Float): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(withAlpha(theme.accentStartInt, 185), withAlpha(theme.accentEndInt, 185))
        ).apply {
            cornerRadius = radiusPx
        }

    fun circleButton(fillColor: Int, strokeColor: Int, strokePx: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(strokePx, strokeColor)
        }

    fun tabPill(active: Boolean, theme: NexaThemeSpec, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusPx
            if (active) {
                setColor(withAlpha(theme.accentStartInt, 155))
                setStroke(1, withAlpha(Color.WHITE, 100))
            } else {
                setColor(Color.TRANSPARENT)
            }
        }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun blend(base: Int, tint: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(base) * inv + Color.red(tint) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(base) * inv + Color.green(tint) * ratio).toInt().coerceIn(0, 255)
        val b = (Color.blue(base) * inv + Color.blue(tint) * ratio).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(base), r, g, b)
    }
}

/**
 * Circular download progress ring matching the 72% Download item in Nexa Stacked Notifications.
 */
internal class ProgressRingView(context: Context) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(70, 255, 255, 255)
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#60A5FA")
    }
    private val oval = RectF()
    private var percent = 0

    fun setProgress(value: Int, accentColor: Int) {
        percent = value.coerceIn(0, 100)
        progressPaint.color = accentColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = resources.displayMetrics.density * 2.6f
        trackPaint.strokeWidth = stroke
        progressPaint.strokeWidth = stroke
        val pad = stroke / 2f + 1f
        oval.set(pad, pad, width - pad, height - pad)
        canvas.drawOval(oval, trackPaint)
        canvas.drawArc(oval, -90f, 360f * (percent / 100f), false, progressPaint)
    }
}

/**
 * Lightweight 5-bar music visualizer drawn on Canvas; runs only when playing
 * and attached to a visible window.
 */
internal class EqualizerView(context: Context) : View(context) {
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val handler = Handler(Looper.getMainLooper())
    private var startColor = Color.parseColor("#60A5FA")
    private var endColor = Color.parseColor("#A855F7")
    private var animating = false
    private var phase = 0.0

    private val ticker = object : Runnable {
        override fun run() {
            if (!animating || !isAttachedToWindow) return
            phase += 0.38
            invalidate()
            handler.postDelayed(this, 90L)
        }
    }

    fun configure(accentStart: Int, accentEnd: Int, isPlaying: Boolean, animationsEnabled: Boolean) {
        startColor = accentStart
        endColor = accentEnd
        val shouldAnimate = isPlaying && animationsEnabled
        if (shouldAnimate != animating) {
            animating = shouldAnimate
            handler.removeCallbacks(ticker)
            if (animating && isAttachedToWindow) handler.post(ticker)
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animating) {
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            barPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                startColor, endColor, Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = 5
        val gap = resources.displayMetrics.density * 2.2f
        val barWidth = ((width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val maxH = height.toFloat()
        val baseFractions = floatArrayOf(0.45f, 0.78f, 1.0f, 0.65f, 0.42f)

        for (i in 0 until count) {
            val fraction = if (animating) {
                val wave = (sin(phase + i * 1.15) + 1.0) / 2.0
                (0.28 + wave * 0.72).toFloat()
            } else {
                baseFractions[i] * 0.45f
            }
            val barH = (maxH * fraction).coerceAtLeast(barWidth)
            val left = i * (barWidth + gap)
            val top = (maxH - barH) / 2f
            val radius = barWidth / 2f
            canvas.drawRoundRect(left, top, left + barWidth, top + barH, radius, radius, barPaint)
        }
    }
}
