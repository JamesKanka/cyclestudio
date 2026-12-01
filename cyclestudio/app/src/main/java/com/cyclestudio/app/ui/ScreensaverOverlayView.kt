package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cyclestudio.app.service.RideSessionManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Calm, OLED/LCD-friendly Ambient Screensaver overlay for CycleStudio.
 *
 * Shows a large studio clock, date, weekly Family Goal progress bar, top weekly standings,
 * and standby countdown while gently drifting its layout position to prevent screen retention.
 * Fades to pure black when transitioning into hardware standby after 15 minutes idle.
 */
class ScreensaverOverlayView(context: Context) : FrameLayout(context) {

    private val bgView: AmbientGlowView
    private val contentWrap: LinearLayout
    private val timeTv: TextView
    private val dateTv: TextView
    private val goalLabelTv: TextView
    private val goalBarRow: LinearLayout
    private val standingsRow: LinearLayout
    private val hintTv: TextView

    private val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE, MMMM d", Locale.US)
    private var driftAngle = 0.0
    private var isBlackout = false

    init {
        setBackgroundColor(Color.parseColor("#020408"))
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        bgView = AmbientGlowView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(bgView)

        contentWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(80, 60, 80, 60)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        val brandTv = TextView(context).apply {
            text = "CYCLESTUDIO"
            textSize = 14f
            letterSpacing = 0.28f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.CENTER
        }
        contentWrap.addView(brandTv)

        timeTv = TextView(context).apply {
            text = "12:00 PM"
            textSize = 112f
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
            setTextColor(Color.parseColor("#F1F5F9"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8 }
        }
        contentWrap.addView(timeTv)

        dateTv = TextView(context).apply {
            text = "Monday, January 1"
            textSize = 22f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 42 }
        }
        contentWrap.addView(dateTv)

        // Subtle Weekly Goal Card
        val goalBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.cardDrawable("#990B111C", "#1E293B", 20f)
            setPadding(32, 20, 32, 20)
            layoutParams = LinearLayout.LayoutParams(760, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        goalLabelTv = TextView(context).apply {
            text = "FAMILY WEEKLY GOAL"
            textSize = 14f
            letterSpacing = 0.08f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            gravity = Gravity.CENTER
        }
        goalBox.addView(goalLabelTv)

        goalBarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.cardDrawable("#05080F", "#1E293B", 99f)
            setPadding(4, 4, 4, 4)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                20
            ).apply { topMargin = 12; bottomMargin = 14 }
        }
        goalBox.addView(goalBarRow)

        standingsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        goalBox.addView(standingsRow)
        contentWrap.addView(goalBox)

        hintTv = TextView(context).apply {
            text = "Tap screen or start pedaling to wake"
            textSize = 14f
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 44 }
        }
        contentWrap.addView(hintTv)

        addView(contentWrap)
    }

    fun setBlackout(blackout: Boolean) {
        isBlackout = blackout
        if (blackout) {
            contentWrap.animate().cancel()
            contentWrap.animate().alpha(0f).setDuration(900L).start()
            bgView.animate().cancel()
            bgView.animate().alpha(0f).setDuration(900L).start()
            setBackgroundColor(Color.BLACK)
        } else {
            setBackgroundColor(Color.parseColor("#020408"))
            contentWrap.alpha = 1f
            bgView.alpha = 1f
        }
    }

    fun refresh(minutesUntilStandby: Int) {
        if (isBlackout) return
        val now = Date()
        timeTv.text = timeFmt.format(now)
        dateTv.text = dateFmt.format(now)

        // Gentle anti-burn-in drift (±34px horizontal, ±22px vertical)
        driftAngle += 0.28
        contentWrap.translationX = (sin(driftAngle) * 34.0).toFloat()
        contentWrap.translationY = (cos(driftAngle * 0.7) * 22.0).toFloat()
        bgView.setPhase(driftAngle)

        val weekStart = startOfWeekMs()
        val entries = runCatching { RideSessionManager.db.getFamilyLeaderboard(weekStart) }.getOrDefault(emptyList())
        val goalKj = RideSessionManager.getFamilyWeeklyGoalKj().coerceAtLeast(100)
        val totalKj = entries.sumOf { it.totalKj.toDouble() }.roundToInt()
        val pct = ((totalKj * 100f) / goalKj).roundToInt()
        goalLabelTv.text = "WEEKLY GOAL: $totalKj / $goalKj kJ ($pct%)"

        goalBarRow.removeAllViews()
        val contribs = entries.filter { it.totalKj > 0.5f }
        if (contribs.isEmpty()) {
            goalBarRow.addView(View(context).apply {
                background = UiKit.pillDrawable("#1E293B", "#1E293B")
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.04f)
            })
            goalBarRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.96f)
            })
        } else {
            val denom = maxOf(goalKj.toFloat(), totalKj.toFloat(), 1f)
            for (e in contribs) {
                val w = (e.totalKj / denom).coerceAtLeast(0.02f)
                goalBarRow.addView(View(context).apply {
                    background = UiKit.pillDrawable(e.rider.avatarColor, e.rider.avatarColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, w).apply { rightMargin = 3 }
                })
            }
            val rem = (denom - totalKj).coerceAtLeast(0f) / denom
            if (rem > 0.01f) {
                goalBarRow.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, rem)
                })
            }
        }

        standingsRow.removeAllViews()
        val topActive = entries.filter { it.totalKj > 0f }.take(3)
        if (topActive.isEmpty()) {
            standingsRow.addView(UiKit.makeLabel(context, "Spin the pedals to log the first ride of the week!", 13.5f, "#64748B"))
        } else {
            topActive.forEachIndexed { idx, e ->
                val pill = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(14, 6, 14, 6)
                    background = UiKit.pillDrawable("#0F172A", "#1E293B")
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = if (idx < topActive.lastIndex) 12 else 0 }
                }
                pill.addView(View(context).apply {
                    background = UiKit.pillDrawable(e.rider.avatarColor, e.rider.avatarColor)
                    layoutParams = LinearLayout.LayoutParams(10, 10).apply { rightMargin = 8 }
                })
                pill.addView(UiKit.makeLabel(context, "#${idx + 1} ${e.rider.name}", 13.5f, "#E2E8F0", bold = true))
                pill.addView(UiKit.makeLabel(context, "  ${e.totalKj.roundToInt()} kJ", 13.5f, "#38BDF8", bold = true))
                standingsRow.addView(pill)
            }
        }

        hintTv.text = if (minutesUntilStandby > 0) {
            "Tap screen or start pedaling to wake  •  Standby in ${minutesUntilStandby}m"
        } else {
            "Entering standby..."
        }
    }

    private fun startOfWeekMs(): Long {
        val cal = Calendar.getInstance()
        cal.firstDayOfWeek = Calendar.MONDAY
        cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private class AmbientGlowView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0.0

        fun setPhase(p: Double) {
            phase = p
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val cx1 = w * (0.35f + (sin(phase * 0.6) * 0.12).toFloat())
            val cy1 = h * (0.35f + (cos(phase * 0.5) * 0.10).toFloat())
            paint.shader = RadialGradient(
                cx1, cy1, w * 0.42f,
                Color.parseColor("#180EA5E9"),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(RectF(0f, 0f, w, h), paint)

            val cx2 = w * (0.68f + (cos(phase * 0.45) * 0.12).toFloat())
            val cy2 = h * (0.68f + (sin(phase * 0.55) * 0.10).toFloat())
            paint.shader = RadialGradient(
                cx2, cy2, w * 0.38f,
                Color.parseColor("#1410B981"),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(RectF(0f, 0f, w, h), paint)
            paint.shader = null
        }
    }
}
