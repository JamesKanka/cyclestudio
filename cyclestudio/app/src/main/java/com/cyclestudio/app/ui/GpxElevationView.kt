package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.cyclestudio.app.data.GpxRoute
import kotlin.math.roundToInt

/**
 * Renders a GPX route elevation silhouette colored segment-by-segment by road gradient
 * with an animated live rider marker and upcoming grade callouts.
 */
class GpxElevationView(context: Context) : View(context) {
    private var route: GpxRoute? = null
    private var currentDistanceMeters: Float = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val riderOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val riderInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val markerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AA38BDF8")
        strokeWidth = 3f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 22f
    }
    private val slicePath = Path()
    private val ridgePath = Path()

    fun update(route: GpxRoute?, currentDistanceMeters: Float) {
        this.route = route
        this.currentDistanceMeters = currentDistanceMeters
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = route ?: return
        val pts = r.points
        if (pts.size < 2) return

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val isMini = w < 420f
        val padTop = if (isMini) 10f else 36f
        val padBottom = if (isMini) 8f else 30f
        val padLeft = if (isMini) 6f else 16f
        val padRight = if (isMini) 6f else 16f
        val chartW = w - padLeft - padRight
        val chartH = h - padTop - padBottom

        val totalDist = r.totalDistanceMeters.coerceAtLeast(1f)
        val minEle = pts.minOf { it.elevationMeters }
        val maxEle = pts.maxOf { it.elevationMeters }
        val eleSpan = (maxEle - minEle).coerceAtLeast(40f)

        fun xOf(dist: Float) = padLeft + (dist / totalDist).coerceIn(0f, 1f) * chartW
        fun yOf(ele: Float) = padTop + chartH * (1f - ((ele - minEle) / eleSpan).coerceIn(0f, 1f))

        ridgePath.reset()
        for (i in 0 until pts.size - 1) {
            val p1 = pts[i]
            val p2 = pts[i + 1]
            val x1 = xOf(p1.distanceMeters)
            val y1 = yOf(p1.elevationMeters)
            val x2 = xOf(p2.distanceMeters)
            val y2 = yOf(p2.elevationMeters)

            if (i == 0) ridgePath.moveTo(x1, y1)
            ridgePath.lineTo(x2, y2)

            fillPaint.color = gradeColor(p1.gradePercent)
            fillPaint.alpha = if (p2.distanceMeters <= currentDistanceMeters) 220 else 120

            slicePath.reset()
            slicePath.moveTo(x1, padTop + chartH)
            slicePath.lineTo(x1, y1)
            slicePath.lineTo(x2, y2)
            slicePath.lineTo(x2, padTop + chartH)
            slicePath.close()
            canvas.drawPath(slicePath, fillPaint)
        }

        canvas.drawPath(ridgePath, linePaint)

        // Rider marker (only in active full-size chart)
        if (!isMini) {
            val curPt = r.pointAtDistance(currentDistanceMeters)
            val rx = xOf(curPt.distanceMeters)
            val ry = yOf(curPt.elevationMeters)
            canvas.drawLine(rx, ry, rx, padTop + chartH, markerLinePaint)
            canvas.drawCircle(rx, ry, 14f, riderOuterPaint)
            canvas.drawCircle(rx, ry, 7f, riderInnerPaint)

            val minFt = (minEle * 3.28084f).roundToInt()
            val maxFt = (maxEle * 3.28084f).roundToInt()
            canvas.drawText("Peak: ${maxFt} ft", padLeft + 6f, 24f, labelPaint)
            canvas.drawText("Base: ${minFt} ft   •   Total: ${String.format("%.1f mi", r.totalDistanceMiles)}", w - 360f, 24f, labelPaint)
        }
    }

    private fun gradeColor(grade: Float): Int = when {
        grade < 0f -> Color.parseColor("#38BDF8")    // Descent (blue)
        grade < 3.5f -> Color.parseColor("#22C55E")  // Flat / gentle (green)
        grade < 6.5f -> Color.parseColor("#EAB308")  // Moderate climb (yellow)
        grade < 9.0f -> Color.parseColor("#F97316")  // Steep (orange)
        else -> Color.parseColor("#EF4444")          // Very steep (red)
    }
}
