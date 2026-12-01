package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live TrainerRoad / Peloton-style Target Power Gauge.
 * Shows a centered ±8% green sweet-spot zone, amber outer zones, a moving live power needle,
 * and an automatic Peloton resistance nudge ("LOCKED IN", "ADD +3 RES", "EASE -2 RES").
 */
class PowerTargetGaugeView(context: Context) : View(context) {

    private var targetWatts: Int = 150
    private var actualWatts: Int = 0

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0D131D") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#243044")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val amberZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33F59E0B") }
    private val greenZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5510B981") }
    private val greenBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#10B981")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val centerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#88FFFFFF")
        strokeWidth = 2f
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val needleGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 18f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6EE7B7")
        textSize = 21f
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }

    private val trackRect = RectF()
    private val zoneRect = RectF()

    companion object {
        /** Returns (nudgeText, colorHex, isInZone) for both the gauge and FloatingHudService. */
        fun computeCoaching(actualWatts: Int, targetWatts: Int): Triple<String, String, Boolean> {
            if (targetWatts <= 0) return Triple("FREE SPIN", "#94A3B8", true)
            val tol = maxOf(10, (targetWatts * 0.08f).roundToInt())
            val diff = targetWatts - actualWatts
            return when {
                abs(diff) <= tol -> Triple("LOCKED IN", "#6EE7B7", true)
                diff > 0 -> {
                    val resStep = (diff / 7f).roundToInt().coerceIn(1, 15)
                    Triple("ADD +$resStep RES (+${diff}W)", "#FDE68A", false)
                }
                else -> {
                    val over = -diff
                    val resStep = (over / 7f).roundToInt().coerceIn(1, 15)
                    Triple("EASE -$resStep RES (-${over}W)", "#7DD3FC", false)
                }
            }
        }
    }

    fun update(actualWatts: Int, targetWatts: Int) {
        if (this.actualWatts == actualWatts && this.targetWatts == targetWatts) return
        this.actualWatts = actualWatts
        this.targetWatts = targetWatts
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val tgt = targetWatts.coerceAtLeast(30)
        val (nudgeText, nudgeHex, inZone) = computeCoaching(actualWatts, targetWatts)

        val padL = 14f
        val padR = 14f
        val topLabelY = 21f
        val barTop = 30f
        val barBottom = (h - 8f).coerceAtLeast(barTop + 18f)
        val barW = w - padL - padR

        // Top labels: left range, right live resistance nudge
        val lo = (tgt * 0.92f).roundToInt()
        val hi = (tgt * 1.08f).roundToInt()
        canvas.drawText("TARGET WINDOW: $lo–$hi W", padL, topLabelY, labelPaint)
        statusPaint.color = Color.parseColor(nudgeHex)
        canvas.drawText(nudgeText, w - padR, topLabelY, statusPaint)

        // Background track
        trackRect.set(padL, barTop, w - padR, barBottom)
        canvas.drawRoundRect(trackRect, 12f, 12f, trackPaint)
        canvas.drawRoundRect(trackRect, 12f, 12f, borderPaint)

        // Normalized position: -35% -> 0.0, 0% (target) -> 0.5, +35% -> 1.0
        fun pctToX(deltaPct: Float): Float {
            val norm = ((deltaPct + 0.35f) / 0.70f).coerceIn(0f, 1f)
            return padL + norm * barW
        }

        // Amber ±18% band
        zoneRect.set(pctToX(-0.18f), barTop + 2f, pctToX(0.18f), barBottom - 2f)
        canvas.drawRoundRect(zoneRect, 8f, 8f, amberZonePaint)

        // Green ±8% sweet-spot band
        zoneRect.set(pctToX(-0.08f), barTop + 2f, pctToX(0.08f), barBottom - 2f)
        canvas.drawRoundRect(zoneRect, 8f, 8f, greenZonePaint)
        canvas.drawRoundRect(zoneRect, 8f, 8f, greenBorderPaint)

        // Exact center target tick
        val midX = pctToX(0f)
        canvas.drawLine(midX, barTop + 2f, midX, barBottom - 2f, centerTickPaint)

        // Live actual power needle
        val deltaPct = (actualWatts - tgt).toFloat() / tgt.toFloat()
        val needleX = pctToX(deltaPct).coerceIn(padL + 8f, w - padR - 8f)
        val needleColor = Color.parseColor(if (inZone) "#10B981" else nudgeHex)
        needleGlowPaint.color = needleColor
        needlePaint.color = Color.WHITE

        val midY = (barTop + barBottom) / 2f
        canvas.drawLine(needleX, barTop - 2f, needleX, barBottom + 2f, needlePaint)
        canvas.drawCircle(needleX, midY, 8f, needleGlowPaint)
        canvas.drawCircle(needleX, midY, 4f, needlePaint)
    }
}
