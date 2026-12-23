package com.example.arianav.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * v1.2.3: Gen5W 스타일 홈 화면의 파란 웨이브 글로우.
 * 화면이 보일 때만 30fps로 부드럽게 흔들리고, 숨겨지거나 분리되면 애니메이션을 멈춥니다.
 */
class WaveGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val wavePath = Path()
    private val fillPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var phase = 0f
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            phase += 0.016f
            if (phase > 1000f) phase -= 1000f
            invalidate()
            postDelayed(this, 33L)
        }
    }

    private fun start() {
        if (running || width == 0) return
        running = true
        removeCallbacks(tick)
        postDelayed(tick, 33L)
    }

    private fun stop() {
        running = false
        removeCallbacks(tick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) start() else stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) fillPaint.shader = LinearGradient(
            0f, h * 0.45f, 0f, h.toFloat(),
            intArrayOf(0x552E8BFF.toInt(), 0x331E5AC8.toInt(), 0x00000000),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        // 뒤쪽 옅은 웨이브 2겹 + 앞쪽 선명한 웨이브 1겹
        drawWave(canvas, w, h, baseFrac = 0.56f, ampFrac = 0.085f, freq = 2.4f, speed = 0.7f, shift = 1.4f, color = 0x552E8BFF.toInt(), strokeDp = 3f, fill = true)
        drawWave(canvas, w, h, baseFrac = 0.66f, ampFrac = 0.075f, freq = 3.1f, speed = 1.0f, shift = 0.3f, color = 0x88357BFF.toInt(), strokeDp = 2.5f, fill = true)
        drawWave(canvas, w, h, baseFrac = 0.76f, ampFrac = 0.06f, freq = 2.0f, speed = 1.35f, shift = 2.6f, color = 0xFF63B8FF.toInt(), strokeDp = 2f, fill = false)
    }

    private fun drawWave(
        canvas: Canvas,
        w: Float,
        h: Float,
        baseFrac: Float,
        ampFrac: Float,
        freq: Float,
        speed: Float,
        shift: Float,
        color: Int,
        strokeDp: Float,
        fill: Boolean
    ) {
        val baseY = h * baseFrac
        val amp = h * ampFrac
        val step = 6f
        wavePath.reset()
        fillPath.reset()
        var x = 0f
        var first = true
        while (x <= w + step) {
            val t = (x / w) * 2f * PI.toFloat() * freq + phase * speed + shift
            val y = baseY + sin(t) * amp + sin(t * 1.9f + shift) * amp * 0.32f
            if (first) {
                wavePath.moveTo(x, y)
                fillPath.moveTo(x, y)
                first = false
            } else {
                wavePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            x += step
        }
        if (fill) {
            fillPath.lineTo(w, h)
            fillPath.lineTo(0f, h)
            fillPath.close()
            fillPaint.alpha = ((color ushr 24) and 0xFF)
            fillPaint.color = color
            canvas.drawPath(fillPath, fillPaint)
        }
        val density = resources.displayMetrics.density
        // 글로우: 넓고 옅은 선 → 가는 선 순서로 겹쳐 그립니다.
        strokePaint.color = color
        strokePaint.strokeWidth = strokeDp * 4f * density
        strokePaint.alpha = 46
        canvas.drawPath(wavePath, strokePaint)
        strokePaint.strokeWidth = strokeDp * 2f * density
        strokePaint.alpha = 90
        canvas.drawPath(wavePath, strokePaint)
        strokePaint.strokeWidth = strokeDp * density
        strokePaint.alpha = 255
        canvas.drawPath(wavePath, strokePaint)
    }
}
