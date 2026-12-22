package com.kanso.remote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * Precision dot-matrix trackpad background with a subtle reticle and live finger-follow glow.
 */
class TrackpadDeckView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val dotSpacing = 16f * density
    private val dotRadius = 1.1f * density

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(24, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(14, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var glowX = -1f
    private var glowY = -1f
    private var isTouching = false

    fun updateFingerGlow(x: Float, y: Float, active: Boolean) {
        glowX = x
        glowY = y
        isTouching = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Finger-following crimson-white glow
        val gx = if (glowX >= 0f) glowX else w * 0.5f
        val gy = if (glowY >= 0f) glowY else h * 0.5f
        val radius = minOf(w, h) * (if (isTouching) 0.58f else 0.42f)
        val centerAlpha = if (isTouching) 72 else 22
        glowPaint.shader = RadialGradient(
            gx, gy, radius,
            intArrayOf(
                Color.argb(centerAlpha, 239, 68, 68),
                Color.argb(centerAlpha / 3, 255, 255, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        // Subtle dot-matrix texture
        var y = dotSpacing * 0.75f
        while (y < h - dotSpacing * 0.5f) {
            var x = dotSpacing * 0.75f
            while (x < w - dotSpacing * 0.5f) {
                canvas.drawCircle(x, y, dotRadius, dotPaint)
                x += dotSpacing
            }
            y += dotSpacing
        }

        // Subtle concentric reticle
        canvas.drawCircle(w * 0.5f, h * 0.5f, minOf(w, h) * 0.34f, reticlePaint)
    }
}
