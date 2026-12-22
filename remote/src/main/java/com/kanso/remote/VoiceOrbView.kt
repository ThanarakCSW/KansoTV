package com.kanso.remote

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Lightweight 60fps Canvas Voice Orb in Black / White / Red reacting to microphone RMS levels.
 */
class VoiceOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * resources.displayMetrics.density
    }
    private val haloPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * resources.displayMetrics.density
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var phase = 0f
    private var targetEnergy = 0f
    private var smoothEnergy = 0f
    private var cachedRadius = 0f

    private val animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            phase = anim.animatedValue as Float
            smoothEnergy += (targetEnergy - smoothEnergy) * 0.18f
            invalidate()
        }
    }

    fun startAnimation() {
        targetEnergy = 0.18f
        if (!animator.isRunning) {
            animator.start()
        }
    }

    fun stopAnimation() {
        animator.cancel()
        targetEnergy = 0f
        smoothEnergy = 0f
    }

    fun updateRms(rmsDb: Float) {
        targetEnergy = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = minOf(width, height) * 0.5f
        if (maxR <= 0f) return

        val breathe = sin(phase.toDouble()).toFloat() * 0.045f
        val baseCoreR = maxR * (0.52f + breathe + smoothEnergy * 0.12f)

        // Outer crimson ambient glow
        glowPaint.shader = RadialGradient(
            cx, cy, maxR,
            intArrayOf(
                Color.argb((125 + (smoothEnergy * 75).toInt()).coerceAtMost(215), 239, 68, 68),
                Color.argb(45, 185, 28, 28),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.25f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, maxR, glowPaint)

        // Expanding white & crimson pulse halos
        val p1 = (phase / (Math.PI.toFloat() * 2f)) % 1f
        val p2 = ((phase / (Math.PI.toFloat() * 2f)) + 0.5f) % 1f
        drawHalo(canvas, cx, cy, baseCoreR, maxR, p1, haloPaint1, 255, 255, 255)
        drawHalo(canvas, cx, cy, baseCoreR, maxR, p2, haloPaint2, 239, 68, 68)

        // White-hot -> Scarlet -> Deep Ruby spherical core
        if (kotlin.math.abs(baseCoreR - cachedRadius) > 0.5f || corePaint.shader == null) {
            cachedRadius = baseCoreR
            corePaint.shader = RadialGradient(
                cx - baseCoreR * 0.28f,
                cy - baseCoreR * 0.28f,
                baseCoreR * 1.25f,
                intArrayOf(
                    Color.rgb(255, 255, 255),
                    Color.rgb(254, 202, 202),
                    Color.rgb(239, 68, 68),
                    Color.rgb(127, 29, 29),
                    Color.rgb(20, 5, 7)
                ),
                floatArrayOf(0.0f, 0.18f, 0.52f, 0.84f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, baseCoreR, corePaint)
    }

    private fun drawHalo(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        coreR: Float,
        maxR: Float,
        progress: Float,
        paint: Paint,
        r: Int,
        g: Int,
        b: Int
    ) {
        val radius = coreR + (maxR - coreR) * progress
        val alpha = ((1f - progress) * (115f + smoothEnergy * 80f)).toInt().coerceIn(0, 255)
        paint.color = Color.argb(alpha, r, g, b)
        canvas.drawCircle(cx, cy, radius, paint)
    }
}
