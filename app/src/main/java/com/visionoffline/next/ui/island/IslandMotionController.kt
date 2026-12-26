package com.visionoffline.next.ui.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.Interpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Physically-modeled damped harmonic spring interpolator mirroring iOS Dynamic
 * Island fluid capsule morphing without requiring external physics libraries.
 */
internal class SpringCurveInterpolator(
    dampingRatio: Float = 0.78f,
    private val stiffness: Float = 420f
) : Interpolator {
    private val zeta = dampingRatio.coerceIn(0.25f, 1.0f)
    private val omegaN = sqrt(stiffness)
    private val omegaD = omegaN * sqrt((1f - zeta * zeta).coerceAtLeast(0.0001f))
    private val durationSec = 0.55f

    override fun getInterpolation(input: Float): Float {
        if (input <= 0f) return 0f
        if (input >= 1f) return 1f
        val t = input * durationSec
        val displacement = if (zeta < 0.999f) {
            exp((-zeta * omegaN * t).toDouble()) *
                (cos((omegaD * t).toDouble()) +
                    ((zeta * omegaN) / omegaD) * sin((omegaD * t).toDouble()))
        } else {
            exp((-omegaN * t).toDouble()) * (1.0 + omegaN * t)
        }
        return (1.0 - displacement).toFloat()
    }
}

/**
 * Target geometry for a single spring-interpolated pill transition.
 */
internal data class PillGeometry(
    val widthPx: Int,
    val heightPx: Int,
    val cornerRadiusPx: Float,
    val bubbleVisible: Boolean = false,
    val bubbleSizePx: Int = 0,
    val bubbleGapPx: Int = 0
)

/**
 * Centralized spring motion controller ensuring:
 * - Single source of truth for pill width, height, radius, and split-bubble morphs.
 * - Clean interruption/cancellation on rapid repeated state changes.
 * - No overlay recreation or animation restart when metadata ticks unchanged.
 */
internal class IslandMotionController(
    private val onApplyFrame: (
        widthPx: Float,
        heightPx: Float,
        cornerRadiusPx: Float,
        bubbleScale: Float,
        bubbleGapPx: Float,
        contentAlpha: Float
    ) -> Unit
) {
    private var activeAnimator: ValueAnimator? = null
    private var currentWidth = 0f
    private var currentHeight = 0f
    private var currentRadius = 0f
    private var currentBubbleScale = 0f
    private var currentBubbleGap = 0f
    private var hasInitialGeometry = false

    private val expandSpring = SpringCurveInterpolator(dampingRatio = 0.78f, stiffness = 430f)
    private val collapseSpring = SpringCurveInterpolator(dampingRatio = 0.88f, stiffness = 480f)
    private val morphSpring = SpringCurveInterpolator(dampingRatio = 0.82f, stiffness = 460f)

    fun isAnimating(): Boolean = activeAnimator?.isRunning == true

    fun cancel() {
        activeAnimator?.cancel()
        activeAnimator = null
    }

    fun snapTo(target: PillGeometry) {
        cancel()
        currentWidth = target.widthPx.toFloat()
        currentHeight = target.heightPx.toFloat()
        currentRadius = target.cornerRadiusPx
        currentBubbleScale = if (target.bubbleVisible) 1f else 0f
        currentBubbleGap = if (target.bubbleVisible) target.bubbleGapPx.toFloat() else 0f
        hasInitialGeometry = true
        onApplyFrame(
            currentWidth,
            currentHeight,
            currentRadius,
            currentBubbleScale,
            currentBubbleGap,
            1f
        )
    }

    fun animateTo(
        target: PillGeometry,
        animationsEnabled: Boolean,
        isExpanding: Boolean = false,
        isCollapsing: Boolean = false,
        onStart: (() -> Unit)? = null,
        onEnd: (() -> Unit)? = null
    ) {
        if (!animationsEnabled || !hasInitialGeometry) {
            onStart?.invoke()
            snapTo(target)
            onEnd?.invoke()
            return
        }

        val startW = currentWidth
        val startH = currentHeight
        val startR = currentRadius
        val startBubbleScale = currentBubbleScale
        val startBubbleGap = currentBubbleGap

        val endW = target.widthPx.toFloat()
        val endH = target.heightPx.toFloat()
        val endR = target.cornerRadiusPx
        val endBubbleScale = if (target.bubbleVisible) 1f else 0f
        val endBubbleGap = if (target.bubbleVisible) target.bubbleGapPx.toFloat() else 0f

        // Skip redundant animation if geometry is virtually unchanged
        if (kotlin.math.abs(startW - endW) < 1f &&
            kotlin.math.abs(startH - endH) < 1f &&
            kotlin.math.abs(startR - endR) < 1f &&
            kotlin.math.abs(startBubbleScale - endBubbleScale) < 0.01f
        ) {
            onStart?.invoke()
            onEnd?.invoke()
            return
        }

        cancel()
        onStart?.invoke()

        val durationMs = when {
            isExpanding -> 420L
            isCollapsing -> 360L
            else -> 380L
        }
        val interpolator = when {
            isExpanding -> expandSpring
            isCollapsing -> collapseSpring
            else -> morphSpring
        }

        var completedNormally = true
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            this.interpolator = interpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                currentWidth = (startW + (endW - startW) * f).coerceAtLeast(1f)
                currentHeight = (startH + (endH - startH) * f).coerceAtLeast(1f)
                currentRadius = (startR + (endR - startR) * f).coerceAtLeast(0f)
                currentBubbleScale = (startBubbleScale + (endBubbleScale - startBubbleScale) * f).coerceIn(0f, 1.15f)
                currentBubbleGap = (startBubbleGap + (endBubbleGap - startBubbleGap) * f).coerceAtLeast(0f)
                val alpha = (0.35f + 0.65f * f.coerceIn(0f, 1f))
                onApplyFrame(
                    currentWidth,
                    currentHeight,
                    currentRadius,
                    currentBubbleScale,
                    currentBubbleGap,
                    alpha
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    completedNormally = false
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (activeAnimator === animation) {
                        activeAnimator = null
                    }
                    if (completedNormally) {
                        currentWidth = endW
                        currentHeight = endH
                        currentRadius = endR
                        currentBubbleScale = endBubbleScale
                        currentBubbleGap = endBubbleGap
                        onApplyFrame(endW, endH, endR, endBubbleScale, endBubbleGap, 1f)
                        onEnd?.invoke()
                    }
                }
            })
            start()
        }
    }
}
