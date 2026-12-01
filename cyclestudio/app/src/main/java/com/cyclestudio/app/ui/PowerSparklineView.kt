package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

class PowerSparklineView(context: Context) : View(context) {
    private val maxPoints = 120
    private val powerPoints = ArrayDeque<Float>(maxPoints)
    private val cadencePoints = ArrayDeque<Float>(maxPoints)

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E2633")
        strokeWidth = 2f
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6B778C")
        textSize = 24f
    }

    private val powerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val powerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val cadenceStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A78BFA")
        strokeWidth = 3.5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val linePath = Path()
    private val fillPath = Path()
    private val cadencePath = Path()

    fun addSample(watts: Float, cadenceRpm: Int) {
        if (powerPoints.size >= maxPoints) powerPoints.removeFirst()
        if (cadencePoints.size >= maxPoints) cadencePoints.removeFirst()
        powerPoints.addLast(watts.coerceAtLeast(0f))
        cadencePoints.addLast(cadenceRpm.toFloat().coerceAtLeast(0f))
        invalidate()
    }

    fun clear() {
        powerPoints.clear()
        cadencePoints.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padTop = 28f
        val padBottom = 24f
        val padLeft = 16f
        val padRight = 16f
        val chartH = h - padTop - padBottom
        val chartW = w - padLeft - padRight

        val maxWatts = (powerPoints.maxOrNull() ?: 200f).coerceAtLeast(200f)
        val ceilingWatts = ((maxWatts / 50f).toInt() + 1) * 50f

        // Horizontal grid lines
        for (i in 0..3) {
            val frac = i / 3f
            val y = padTop + chartH * frac
            canvas.drawLine(padLeft, y, w - padRight, y, gridPaint)
            val wattLabel = ((1f - frac) * ceilingWatts).toInt()
            canvas.drawText("${wattLabel}W", padLeft + 6f, y - 6f, labelPaint)
        }

        if (powerPoints.size < 2) return

        val stepX = chartW / (maxPoints - 1).toFloat()
        val startIdx = maxPoints - powerPoints.size

        linePath.reset()
        fillPath.reset()
        cadencePath.reset()

        powerPoints.forEachIndexed { idx, watts ->
            val x = padLeft + (startIdx + idx) * stepX
            val y = padTop + chartH * (1f - (watts / ceilingWatts).coerceIn(0f, 1f))
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, padTop + chartH)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        val lastX = padLeft + (startIdx + powerPoints.size - 1) * stepX
        fillPath.lineTo(lastX, padTop + chartH)
        fillPath.close()

        powerFillPaint.shader = LinearGradient(
            0f, padTop, 0f, padTop + chartH,
            Color.parseColor("#4438BDF8"),
            Color.parseColor("#0038BDF8"),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, powerFillPaint)
        canvas.drawPath(linePath, powerStrokePaint)

        // Cadence line scaled 0..140 RPM
        cadencePoints.forEachIndexed { idx, rpm ->
            val x = padLeft + (startIdx + idx) * stepX
            val y = padTop + chartH * (1f - (rpm / 140f).coerceIn(0f, 1f))
            if (idx == 0) cadencePath.moveTo(x, y) else cadencePath.lineTo(x, y)
        }
        canvas.drawPath(cadencePath, cadenceStrokePaint)
    }
}
