package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.cyclestudio.app.data.PowerZone
import com.cyclestudio.app.data.TelemetrySample
import com.cyclestudio.app.data.Workout

/**
 * Renders a Zwift / Peloton Power Zone colored interval profile bar chart
 * with a live playhead cursor and actual recorded watts trace overlaid.
 */
class WorkoutProfileView(context: Context) : View(context) {
    private var workout: Workout? = null
    private var ftpWatts: Int = 160
    private var intensityBiasPct: Int = 100
    private var elapsedSec: Int = 0
    private var samples: List<TelemetrySample> = emptyList()

    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val blockStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#0A0D12")
        strokeWidth = 2f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        strokeWidth = 2f
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
    }
    private val actualPowerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4.5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ftpLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66EAB308")
        strokeWidth = 2.5f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 22f
    }

    private val blockPath = Path()
    private val tracePath = Path()

    fun update(
        workout: Workout?,
        ftpWatts: Int,
        elapsedSec: Int,
        samples: List<TelemetrySample>,
        intensityBiasPct: Int = 100
    ) {
        this.workout = workout
        this.ftpWatts = ftpWatts.coerceAtLeast(50)
        this.intensityBiasPct = intensityBiasPct.coerceIn(70, 130)
        this.elapsedSec = elapsedSec
        this.samples = samples
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val wk = workout ?: return
        val totalSec = wk.totalDurationSec.coerceAtLeast(1).toFloat()
        if (w <= 0f || h <= 0f) return

        val isMini = w < 420f
        val padTop = if (isMini) 8f else 26f
        val padBottom = if (isMini) 8f else 26f
        val padLeft = if (isMini) 4f else 12f
        val padRight = if (isMini) 4f else 12f
        val chartW = w - padLeft - padRight
        val chartH = h - padTop - padBottom

        val maxRatio = (wk.segments.maxOfOrNull { maxOf(it.startFtpRatio, it.endFtpRatio) } ?: 1.2f)
            .coerceAtLeast(1.25f) * 1.15f

        // FTP 100% horizontal reference line
        val ftpY = padTop + chartH * (1f - (1.0f / maxRatio).coerceIn(0f, 1f))
        canvas.drawLine(padLeft, ftpY, w - padRight, ftpY, ftpLinePaint)
        if (!isMini) {
            val biasLabel = if (intensityBiasPct != 100) "  (${intensityBiasPct}%)" else ""
            canvas.drawText("FTP ${ftpWatts}W$biasLabel", padLeft + 8f, ftpY - 6f, labelPaint)
        }

        // Draw colored Power Zone trapezoids/blocks
        var cursorSec = 0f
        for (seg in wk.segments) {
            val x1 = padLeft + (cursorSec / totalSec) * chartW
            val x2 = padLeft + ((cursorSec + seg.durationSec) / totalSec) * chartW
            val y1 = padTop + chartH * (1f - (seg.startFtpRatio / maxRatio).coerceIn(0f, 1f))
            val y2 = padTop + chartH * (1f - (seg.endFtpRatio / maxRatio).coerceIn(0f, 1f))
            val midRatio = (seg.startFtpRatio + seg.endFtpRatio) * 0.5f
            val zone = PowerZone.forRatio(midRatio)

            val isPast = (cursorSec + seg.durationSec) <= elapsedSec
            blockPaint.color = zone.colorInt
            blockPaint.alpha = if (isPast) 115 else 210

            blockPath.reset()
            blockPath.moveTo(x1, padTop + chartH)
            blockPath.lineTo(x1, y1)
            blockPath.lineTo(x2, y2)
            blockPath.lineTo(x2, padTop + chartH)
            blockPath.close()
            canvas.drawPath(blockPath, blockPaint)
            canvas.drawPath(blockPath, blockStrokePaint)

            cursorSec += seg.durationSec
        }

        // Actual watts line trace
        if (samples.size >= 2) {
            tracePath.reset()
            var started = false
            for (s in samples) {
                val x = padLeft + (s.elapsedSec / totalSec).coerceIn(0f, 1f) * chartW
                val ratio = (s.watts / ftpWatts.toFloat())
                val y = padTop + chartH * (1f - (ratio / maxRatio).coerceIn(0f, 1f))
                if (!started) {
                    tracePath.moveTo(x, y)
                    started = true
                } else {
                    tracePath.lineTo(x, y)
                }
            }
            canvas.drawPath(tracePath, actualPowerPaint)
        }

        // Playhead vertical bar (only in full-size active chart)
        if (!isMini) {
            val playX = padLeft + (elapsedSec / totalSec).coerceIn(0f, 1f) * chartW
            canvas.drawLine(playX, padTop, playX, padTop + chartH, playheadPaint)
            canvas.drawCircle(playX, padTop, 7f, playheadPaint)
        }
    }
}
