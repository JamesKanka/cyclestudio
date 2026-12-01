package com.cyclestudio.app.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cyclestudio.app.service.RideSessionManager
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Family Leaderboard, Weekly Combined Goal bar (with per-rider color slices & customizable goal),
 * Workout Crown Holders, and Arcade Champions.
 */
class FamilyLeaderboardPane(
    context: Context,
    private val onSwitchToRider: () -> Unit
) : ScrollView(context) {

    private enum class Period { WEEK, MONTH, LIFETIME }

    private var activePeriod = Period.WEEK
    private val weeklyBtn: Button
    private val monthlyBtn: Button
    private val lifetimeBtn: Button
    private val goalTitleTv: TextView
    private val goalBarTrack: LinearLayout
    private val goalLegendRow: LinearLayout
    private val standingsContainer: LinearLayout
    private val crownsContainer: LinearLayout
    private val arcadeContainer: LinearLayout

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 8, 24)
        }

        // Top Header + Week / Month / Lifetime toggle
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        header.addView(UiKit.makeLabel(context, "FAMILY LEADERBOARD & CHALLENGES", 20f, "#FFFFFF", bold = true))
        header.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        weeklyBtn = UiKit.makeButton(context, "This Week", "#0EA5E9", "#38BDF8", padH = 18, padV = 10) {
            activePeriod = Period.WEEK
            refresh()
        }
        monthlyBtn = UiKit.makeButton(context, "This Month", UiKit.BG_CARD, "#334155", padH = 18, padV = 10) {
            activePeriod = Period.MONTH
            refresh()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }
        lifetimeBtn = UiKit.makeButton(context, "Lifetime", UiKit.BG_CARD, "#334155", padH = 18, padV = 10) {
            activePeriod = Period.LIFETIME
            refresh()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 8 }
        }
        header.addView(weeklyBtn)
        header.addView(monthlyBtn)
        header.addView(lifetimeBtn)
        root.addView(header)

        // Family Combined Weekly Goal Card (stacked per-rider colors + editable target)
        val goalCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, "#1F2937", 18f)
            setPadding(22, 16, 22, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
        }
        val goalHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        goalTitleTv = UiKit.makeLabel(context, "FAMILY WEEKLY GOAL: 0 / 1,000 kJ", 15f, "#6EE7B7", bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        goalHeaderRow.addView(goalTitleTv)
        goalHeaderRow.addView(UiKit.makeButton(context, "Edit Goal", "#1E293B", "#475569", "#7DD3FC", 12.5f, 14, 7) {
            showEditWeeklyGoalDialog()
        })

        goalBarTrack = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.pillDrawable("#0A0D12", "#334155")
            setPadding(4, 4, 4, 4)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 24).apply { topMargin = 10 }
        }
        goalLegendRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
        }
        goalCard.addView(goalHeaderRow)
        goalCard.addView(goalBarTrack)
        goalCard.addView(goalLegendRow)
        root.addView(goalCard)

        // Standings list
        standingsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
        }
        root.addView(standingsContainer)

        // Bottom Split: Workout Crowns (left) + Arcade Champions (right)
        val bottomSplit = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val crownCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 10 }
        }
        crownCard.addView(UiKit.makeLabel(context, "WORKOUT & CLIMB CROWNS", 15f, "#FACC15", bold = true))
        crownsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 10 }
        }
        crownCard.addView(crownsContainer)

        val arcadeCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 10 }
        }
        arcadeCard.addView(UiKit.makeLabel(context, "ARCADE HIGH SCORES", 15f, "#A78BFA", bold = true))
        arcadeContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 10 }
        }
        arcadeCard.addView(arcadeContainer)

        bottomSplit.addView(crownCard)
        bottomSplit.addView(arcadeCard)
        root.addView(bottomSplit)

        addView(root)
    }

    fun refresh() {
        weeklyBtn.background = if (activePeriod == Period.WEEK) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
        monthlyBtn.background = if (activePeriod == Period.MONTH) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")
        lifetimeBtn.background = if (activePeriod == Period.LIFETIME) UiKit.pillDrawable("#0EA5E9", "#38BDF8") else UiKit.pillDrawable(UiKit.BG_CARD, "#334155")

        val since = when (activePeriod) {
            Period.WEEK -> startOfWeekMs()
            Period.MONTH -> startOfMonthMs()
            Period.LIFETIME -> 0L
        }
        val board = RideSessionManager.db.getFamilyLeaderboard(sinceMs = since)

        // Update combined Family Goal / Lifetime Milestone bar for the active period
        val combinedKj = board.sumOf { it.totalKj.toDouble() }.toFloat()
        val combinedMiles = board.sumOf { it.totalMiles.toDouble() }.toFloat()
        val combinedSessions = board.sumOf { it.ridesCount + it.arcadeGames }
        val weeklyTarget = RideSessionManager.getFamilyWeeklyGoalKj().toFloat()
        val (goalText, targetKj) = when (activePeriod) {
            Period.WEEK -> {
                val t = weeklyTarget
                val suffix = if (combinedKj >= t) "  •  GOAL CRUSHED!" else ""
                "FAMILY WEEKLY GOAL: ${combinedKj.roundToInt()} / ${t.roundToInt()} kJ  (${((combinedKj / t) * 100f).roundToInt()}%)$suffix" to t
            }
            Period.MONTH -> {
                val t = weeklyTarget * 4f
                "FAMILY MONTHLY GOAL: ${combinedKj.roundToInt()} / ${t.roundToInt()} kJ  (${((combinedKj / t) * 100f).roundToInt()}%)" to t
            }
            Period.LIFETIME -> {
                val nextMilestone = when {
                    combinedKj < 5000f -> 5000f
                    combinedKj < 10000f -> 10000f
                    combinedKj < 25000f -> 25000f
                    combinedKj < 50000f -> 50000f
                    else -> ((combinedKj / 50000f).toInt() + 1) * 50000f
                }
                "FAMILY LIFETIME TOTAL: ${combinedKj.roundToInt()} kJ  •  ${String.format("%.1f", combinedMiles)} mi  •  $combinedSessions sessions  (Next milestone: ${nextMilestone.roundToInt()} kJ)" to nextMilestone
            }
        }
        goalTitleTv.text = goalText
        goalBarTrack.removeAllViews()
        goalLegendRow.removeAllViews()

        val denom = maxOf(targetKj, combinedKj).coerceAtLeast(1f)
        val contributors = board.filter { it.totalKj > 0.5f }
        if (contributors.isEmpty()) {
            goalBarTrack.addView(View(context).apply {
                background = UiKit.pillDrawable("#1E293B", "#334155")
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.02f)
            })
            goalBarTrack.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.98f)
            })
            goalLegendRow.addView(UiKit.makeLabel(context, "Hop on and pedal — every rider's output fills the shared family goal bar!", 12.5f, UiKit.TEXT_MUTED))
        } else {
            var filledWeight = 0f
            for (c in contributors) {
                val w = (c.totalKj / denom).coerceAtLeast(0.015f)
                filledWeight += w
                goalBarTrack.addView(View(context).apply {
                    background = UiKit.pillDrawable(c.rider.avatarColor, c.rider.avatarColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, w).apply { rightMargin = 2 }
                })
                val chip = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 14 }
                }
                chip.addView(View(context).apply {
                    background = UiKit.circleDrawable(c.rider.avatarColor)
                    layoutParams = LinearLayout.LayoutParams(10, 10).apply { rightMargin = 6 }
                })
                chip.addView(UiKit.makeLabel(context, "${c.rider.name} ${c.totalKj.roundToInt()} kJ", 12.5f, "#E2E8F0", bold = true))
                goalLegendRow.addView(chip)
            }
            val remaining = (1f - filledWeight).coerceAtLeast(0f)
            if (remaining > 0.005f) {
                goalBarTrack.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, remaining)
                })
            }
        }

        // Standings rows
        standingsContainer.removeAllViews()
        val activeId = RideSessionManager.activeRider.value.id
        val medalColors = listOf("#FACC15", "#CBD5E1", "#FB923C")

        board.forEachIndexed { idx, entry ->
            val rankColor = medalColors.getOrElse(idx) { UiKit.TEXT_DIM }
            val isActive = entry.rider.id == activeId
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(20, 14, 22, 14)
                background = UiKit.cardDrawable(
                    fillHex = if (isActive) "#142438" else UiKit.BG_CARD,
                    strokeHex = if (idx == 0 && (entry.totalKj > 0f || entry.arcadeScore > 0)) "#FACC15" else if (isActive) "#38BDF8" else UiKit.BORDER_SUBTLE,
                    radius = 16f
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
                setOnClickListener {
                    RideSessionManager.selectRider(entry.rider.id)
                    onSwitchToRider()
                }
            }

            val rankTv = TextView(context).apply {
                text = "#${idx + 1}"
                textSize = 22f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.parseColor(rankColor))
                layoutParams = LinearLayout.LayoutParams(56, LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            val avatar = UiKit.makeAvatarView(context, entry.rider, 52, 18f).apply {
                layoutParams = LinearLayout.LayoutParams(52, 52).apply { rightMargin = 16 }
            }

            val nameCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f)
            }
            nameCol.addView(UiKit.makeLabel(context, entry.rider.name + if (isActive) "  (ACTIVE)" else "", 18f, "#FFFFFF", bold = true))
            nameCol.addView(UiKit.makeLabel(context, "FTP ${entry.rider.ftpWatts}W  •  ${entry.streakDays}d streak", 13f, UiKit.TEXT_MUTED))

            fun statCol(label: String, valText: String, color: String = "#FFFFFF"): LinearLayout {
                return LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f)
                    addView(UiKit.makeLabel(context, label, 11f, UiKit.TEXT_DIM, bold = true).apply { gravity = Gravity.CENTER })
                    addView(UiKit.makeLabel(context, valText, 18f, color, bold = true).apply { gravity = Gravity.CENTER })
                }
            }

            val arcadeDisplay = when {
                entry.arcadeScore >= 1_000_000 -> String.format("%.1fM", entry.arcadeScore / 1_000_000f)
                entry.arcadeScore >= 10_000 -> String.format("%.1fk", entry.arcadeScore / 1_000f)
                else -> entry.arcadeScore.toString()
            }
            val totalSessions = entry.ridesCount + entry.arcadeGames

            row.addView(rankTv)
            row.addView(avatar)
            row.addView(nameCol)
            row.addView(statCol("OUTPUT", "${entry.totalKj.roundToInt()} kJ", "#38BDF8"))
            row.addView(statCol("MILES", String.format("%.1f", entry.totalMiles), "#A78BFA"))
            row.addView(statCol("SESSIONS", totalSessions.toString(), "#10B981"))
            row.addView(statCol("ARCADE", arcadeDisplay, "#FACC15"))
            row.addView(statCol("PEAK W", "${entry.peakWatts.roundToInt()}W", "#FB923C"))
            standingsContainer.addView(row)
        }

        // Crowns
        crownsContainer.removeAllViews()
        val crowns = RideSessionManager.db.getWorkoutCrowns()
        if (crowns.isEmpty()) {
            crownsContainer.addView(UiKit.makeLabel(context, "Complete any Workout or GPX Climb to claim the first Family Crown!", 13.5f, UiKit.TEXT_MUTED))
        } else {
            for (c in crowns) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 6, 0, 6)
                }
                r.addView(UiKit.makeLabel(context, c.title, 14f, "#FFFFFF", bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                r.addView(UiKit.makeLabel(context, "${c.riderName} • ${c.totalKj.roundToInt()} kJ", 14f, c.riderColor, bold = true))
                crownsContainer.addView(r)
            }
        }

        // Arcade Champions (respects This Week vs All Time!)
        arcadeContainer.removeAllViews()
        val scores = RideSessionManager.db.getTopArcadeScores(gameName = null, limit = 8, sinceMs = since)
        if (scores.isEmpty()) {
            arcadeContainer.addView(UiKit.makeLabel(context, "Jump into the Arcade tab to set the first family high score!", 13.5f, UiKit.TEXT_MUTED))
        } else {
            scores.forEachIndexed { i, s ->
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 6, 0, 6)
                }
                r.addView(UiKit.makeLabel(context, "#${i + 1} ${s.riderName} (${s.gameName.substringBefore(" ")})", 14f, s.riderColor, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                r.addView(UiKit.makeLabel(context, "${s.score} pts", 15f, "#FACC15", bold = true))
                arcadeContainer.addView(r)
            }
        }
    }

    private fun showEditWeeklyGoalDialog() {
        val curGoal = RideSessionManager.getFamilyWeeklyGoalKj()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(28, 24, 28, 20)
        }
        root.addView(UiKit.makeLabel(context, "FAMILY WEEKLY OUTPUT GOAL", 19f, "#FFFFFF", bold = true))
        root.addView(UiKit.makeLabel(context, "Everyone's rides and Arcade sessions add together toward this weekly household target.", 13.5f, UiKit.TEXT_MUTED).apply { setPadding(0, 6, 0, 16) })

        var dlg: AlertDialog? = null
        val presets = listOf(500, 1000, 1500, 2500, 5000)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 16 }
        }
        presets.forEachIndexed { idx, kj ->
            val selected = kj == curGoal
            row.addView(UiKit.makeButton(
                context,
                "$kj kJ",
                if (selected) "#059669" else "#1E293B",
                if (selected) "#10B981" else "#475569",
                "#FFFFFF",
                14f,
                16,
                12
            ) {
                RideSessionManager.setFamilyWeeklyGoalKj(kj)
                dlg?.dismiss()
                refresh()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = 8
                }
            })
        }
        root.addView(row)
        val footer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        footer.addView(UiKit.makeButton(context, "Close", "#1E293B", "#334155") { dlg?.dismiss() })
        root.addView(footer)
        dlg = AlertDialog.Builder(context).setView(root).create()
        dlg.show()
    }

    private fun startOfWeekMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun startOfMonthMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }
}
