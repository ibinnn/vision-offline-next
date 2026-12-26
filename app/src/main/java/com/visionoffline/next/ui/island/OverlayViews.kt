package com.visionoffline.next.ui.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import com.visionoffline.next.theme.IslandAppearance
import com.visionoffline.next.theme.NexaThemeSpec
import kotlin.math.sin

/**
 * Lightweight in-memory icon & label caches so repeated overlay updates never
 * stall on PackageManager disk lookups.
 */
internal object AppIconCache {
    private val iconCache = LruCache<String, Drawable>(48)
    private val labelCache = LruCache<String, String>(48)

    fun load(context: Context, packageName: String): Drawable? {
        iconCache.get(packageName)?.let { return it }
        val loaded = runCatching {
            context.packageManager.getApplicationIcon(packageName)
        }.getOrNull() ?: return null
        iconCache.put(packageName, loaded)
        return loaded
    }

    fun loadLabel(context: Context, packageName: String): String {
        labelCache.get(packageName)?.let { return it }
        val loaded = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info)?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: packageName
        labelCache.put(packageName, loaded)
        return loaded
    }

    fun clear() {
        iconCache.evictAll()
        labelCache.evictAll()
    }
}

/**
 * Applies smooth hardware-accelerated rounded/capsule clipping outline to any View.
 */
internal fun View.applyCapsuleOutline(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val r = radiusPx.coerceAtMost(minOf(view.width, view.height) / 2f)
            outline.setRoundRect(0, 0, view.width, view.height, r)
        }
    }
    clipToOutline = true
}

internal object GlassDrawableFactory {
    /**
     * Pure black capsule drawable for Classic Island mode:
     * zero borders, zero glow, smooth anti-aliased edges.
     */
    fun classicBlack(radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.BLACK)
            cornerRadius = radiusPx
        }

    fun classicSurface(radiusPx: Float, alpha: Int = 28): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.argb(alpha.coerceIn(0, 255), 255, 255, 255))
            cornerRadius = radiusPx
        }

    fun classicCircle(fillColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
        }

    fun pillBackground(
        appearance: IslandAppearance,
        theme: NexaThemeSpec,
        radiusPx: Float,
        strokePx: Int,
        isIdle: Boolean = false
    ): GradientDrawable {
        if (appearance == IslandAppearance.CLASSIC_ISLAND) {
            return classicBlack(radiusPx)
        }
        return if (isIdle) idlePill(theme, radiusPx, strokePx) else compactPill(theme, radiusPx, strokePx)
    }

    fun panelBackground(
        appearance: IslandAppearance,
        theme: NexaThemeSpec,
        radiusPx: Float,
        strokePx: Int
    ): GradientDrawable {
        if (appearance == IslandAppearance.CLASSIC_ISLAND) {
            return classicBlack(radiusPx)
        }
        return glassPanel(theme, radiusPx, strokePx)
    }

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

    fun glassCard(
        theme: NexaThemeSpec,
        radiusPx: Float,
        strokePx: Int,
        active: Boolean = false,
        appearance: IslandAppearance = IslandAppearance.NEXA_GLASS
    ): GradientDrawable {
        if (appearance == IslandAppearance.CLASSIC_ISLAND) {
            return GradientDrawable().apply {
                cornerRadius = radiusPx
                if (active) {
                    setColor(Color.argb(72, 255, 255, 255))
                } else {
                    setColor(Color.argb(28, 255, 255, 255))
                }
            }
        }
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
            if (strokePx > 0 && Color.alpha(strokeColor) > 0) {
                setStroke(strokePx, strokeColor)
            }
        }

    fun tabPill(
        active: Boolean,
        theme: NexaThemeSpec,
        radiusPx: Float,
        appearance: IslandAppearance = IslandAppearance.NEXA_GLASS
    ): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusPx
            if (active) {
                if (appearance == IslandAppearance.CLASSIC_ISLAND) {
                    setColor(Color.argb(56, 255, 255, 255))
                } else {
                    setColor(withAlpha(theme.accentStartInt, 155))
                    setStroke(1, withAlpha(Color.WHITE, 100))
                }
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
 * Circular progress ring used for download progress and expanded timer readout.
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
    private var fraction = 0f
    private var strokeWidthDp = 2.6f

    fun setProgress(value: Int, accentColor: Int, strokeDp: Float = 2.6f) {
        fraction = (value.coerceIn(0, 100)) / 100f
        strokeWidthDp = strokeDp
        progressPaint.color = accentColor
        invalidate()
    }

    fun setProgressFraction(value: Float, accentColor: Int, strokeDp: Float = 3.2f) {
        fraction = value.coerceIn(0f, 1f)
        strokeWidthDp = strokeDp
        progressPaint.color = accentColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = resources.displayMetrics.density * strokeWidthDp
        trackPaint.strokeWidth = stroke
        progressPaint.strokeWidth = stroke
        val pad = stroke / 2f + 1f
        oval.set(pad, pad, width - pad, height - pad)
        canvas.drawOval(oval, trackPaint)
        canvas.drawArc(oval, -90f, 360f * fraction, false, progressPaint)
    }
}

/**
 * Lightweight 5-bar playback-activity waveform drawn on Canvas.
 * Represents playback state (playing vs paused), not raw FFT audio amplitude.
 * Runs only while playing and attached to a visible window (battery-friendly ~15fps).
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
            phase += 0.34
            invalidate()
            handler.postDelayed(this, 66L)
        }
    }

    fun configure(accentStart: Int, accentEnd: Int, isPlaying: Boolean, animationsEnabled: Boolean) {
        val colorChanged = startColor != accentStart || endColor != accentEnd
        startColor = accentStart
        endColor = accentEnd
        if (colorChanged && width > 0 && height > 0) {
            updateShader(width, height)
        }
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
        if (w > 0 && h > 0) updateShader(w, h)
    }

    private fun updateShader(w: Int, h: Int) {
        barPaint.shader = if (startColor == endColor) {
            null
        } else {
            LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                startColor, endColor, Shader.TileMode.CLAMP
            )
        }
        barPaint.color = startColor
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = 5
        val gap = resources.displayMetrics.density * 2.0f
        val barWidth = ((width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val maxH = height.toFloat()
        val baseFractions = floatArrayOf(0.45f, 0.78f, 1.0f, 0.65f, 0.42f)

        for (i in 0 until count) {
            val fraction = if (animating) {
                val wave = (sin(phase + i * 1.15) + 1.0) / 2.0
                (0.24 + wave * 0.76).toFloat()
            } else {
                baseFractions[i] * 0.36f
            }
            val barH = (maxH * fraction).coerceAtLeast(barWidth)
            val left = i * (barWidth + gap)
            val top = (maxH - barH) / 2f
            val radius = barWidth / 2f
            canvas.drawRoundRect(left, top, left + barWidth, top + barH, radius, radius, barPaint)
        }
    }
}
