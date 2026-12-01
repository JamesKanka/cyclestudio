package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import com.cyclestudio.app.data.TelemetrySample

class PostRideGraphView(context: Context) : View(context) {
    private var samples: List<TelemetrySample> = emptyList()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        strokeWidth = 2f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 22f
    }
    private val powerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val powerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cadenceStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A78BFA")
        strokeWidth = 3f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val powerPath = Path()
    private val fillPath = Path()
    private val cadPath = Path()

    fun setSamples(samples: List<TelemetrySample>) {
        this.samples = samples
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padT = 24f
        val padB = 24f
        val padL = 14f
        val padR = 14f
        val cw = w - padL - padR
        val ch = h - padT - padB

        val maxW = (samples.maxOfOrNull { it.watts } ?: 200f).coerceAtLeast(150f)
        val ceilW = ((maxW / 50f).toInt() + 1) * 50f

        for (i in 0..3) {
            val f = i / 3f
            val y = padT + ch * f
            canvas.drawLine(padL, y, w - padR, y, gridPaint)
            canvas.drawText("${((1f - f) * ceilW).toInt()}W", padL + 4f, y - 4f, labelPaint)
        }

        if (samples.size < 2) {
            canvas.drawText("No per-second telemetry samples recorded.", padL + 80f, h / 2f, labelPaint)
            return
        }

        val maxT = samples.last().elapsedSec.coerceAtLeast(1).toFloat()
        powerPath.reset()
        fillPath.reset()
        cadPath.reset()

        samples.forEachIndexed { i, s ->
            val x = padL + (s.elapsedSec / maxT).coerceIn(0f, 1f) * cw
            val py = padT + ch * (1f - (s.watts / ceilW).coerceIn(0f, 1f))
            val cy = padT + ch * (1f - (s.cadence / 140f).coerceIn(0f, 1f))
            if (i == 0) {
                powerPath.moveTo(x, py)
                fillPath.moveTo(x, padT + ch)
                fillPath.lineTo(x, py)
                cadPath.moveTo(x, cy)
            } else {
                powerPath.lineTo(x, py)
                fillPath.lineTo(x, py)
                cadPath.lineTo(x, cy)
            }
        }
        fillPath.lineTo(padL + cw, padT + ch)
        fillPath.close()

        powerFill.shader = LinearGradient(
            0f, padT, 0f, padT + ch,
            Color.parseColor("#4438BDF8"),
            Color.parseColor("#0038BDF8"),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, powerFill)
        canvas.drawPath(powerPath, powerStroke)
        canvas.drawPath(cadPath, cadenceStroke)
    }
}
