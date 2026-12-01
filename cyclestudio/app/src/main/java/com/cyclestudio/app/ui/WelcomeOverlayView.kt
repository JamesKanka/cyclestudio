package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.cyclestudio.app.service.RideSessionManager
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Full-screen Netflix-style "Who's Riding?" profile picker showing all 5 family members
 * side-by-side on launch or screen wake so everyone starts under their own profile.
 */
class WelcomeOverlayView(
    context: Context,
    private val onRiderSelected: () -> Unit,
    private val onManageProfiles: () -> Unit
) : LinearLayout(context) {

    private val cardsRow: LinearLayout
    private val familyGoalLabelTv: TextView
    private val familyGoalBar: LinearLayout

    init {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor("#F50A0D12"))
        setPadding(48, 44, 48, 40)
        isClickable = true
        isFocusable = true

        val brand = TextView(context).apply {
            text = "CYCLESTUDIO"
            textSize = 20f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            letterSpacing = 0.22f
            gravity = Gravity.CENTER
        }
        val title = TextView(context).apply {
            text = "WHO'S RIDING TODAY?"
            textSize = 44f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            letterSpacing = 0.05f
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10; bottomMargin = 8
            }
        }
        val sub = UiKit.makeLabel(context, "Tap your profile to load your Power Zones, History, Ghost PRs, and Arcade scores.", 17f, UiKit.TEXT_MUTED).apply {
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 38 }
        }

        cardsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 26
            }
        }

        // Combined Household Weekly Goal Bar right on the Welcome Screen
        val familyGoalWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 18f)
            setPadding(24, 14, 24, 14)
            layoutParams = LayoutParams(920, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 24 }
        }
        familyGoalLabelTv = UiKit.makeLabel(context, "FAMILY WEEKLY GOAL", 13.5f, "#6EE7B7", bold = true).apply {
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
        }
        familyGoalBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.pillDrawable("#080B10", "#334155")
            setPadding(3, 3, 3, 3)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 18).apply { topMargin = 8 }
        }
        familyGoalWrap.addView(familyGoalLabelTv)
        familyGoalWrap.addView(familyGoalBar)

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        footer.addView(UiKit.makeButton(context, "Manage / Edit Profiles", "#1E293B", "#334155", padH = 26, padV = 14) {
            onManageProfiles()
        })

        addView(brand)
        addView(title)
        addView(sub)
        addView(cardsRow)
        addView(familyGoalWrap)
        addView(footer)
    }

    fun refresh() {
        cardsRow.removeAllViews()
        val riders = RideSessionManager.riders.value
        val activeId = RideSessionManager.activeRider.value.id
        val weekStart = startOfWeekMs()

        for (rider in riders) {
            val weekStats = RideSessionManager.db.getStatsForUser(rider.id, sinceMs = weekStart)
            val allStats = RideSessionManager.db.getStatsForUser(rider.id)
            val isLast = rider.id == activeId

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(20, 30, 20, 26)
                background = UiKit.cardDrawable(
                    fillHex = if (isLast) "#142235" else UiKit.BG_CARD,
                    strokeHex = if (isLast) rider.avatarColor else UiKit.BORDER_SUBTLE,
                    radius = 26f,
                    strokeWidth = if (isLast) 4 else 2
                )
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = 12; rightMargin = 12
                }
                setOnClickListener {
                    RideSessionManager.selectRider(rider.id)
                    this@WelcomeOverlayView.visibility = View.GONE
                    onRiderSelected()
                }
            }

            val avatar = UiKit.makeAvatarView(context, rider, 120, 44f).apply {
                layoutParams = LayoutParams(120, 120).apply { bottomMargin = 18 }
            }

            val nameTv = TextView(context).apply {
                text = rider.name
                textSize = 26f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }

            val ftpTv = UiKit.makeLabel(context, "FTP ${rider.ftpWatts} W", 14f, rider.avatarColor, bold = true).apply {
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 6 }
            }

            val statLine = UiKit.makeLabel(
                context,
                "${weekStats.totalKj.roundToInt()} kJ this wk  •  ${allStats.currentStreakDays}d streak",
                13f,
                UiKit.TEXT_MUTED
            ).apply {
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 8 }
            }

            // 3-Ride Weekly Goal Progress Dots
            val weekRides = weekStats.totalRides
            val dotsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 10 }
            }
            for (d in 1..3) {
                val filled = weekRides >= d
                dotsRow.addView(View(context).apply {
                    background = if (filled) {
                        UiKit.circleDrawable(rider.avatarColor)
                    } else {
                        UiKit.pillDrawable("#0A0D12", "#334155")
                    }
                    layoutParams = LayoutParams(13, 13).apply {
                        leftMargin = 4
                        rightMargin = 4
                    }
                })
            }
            dotsRow.addView(UiKit.makeLabel(context, " $weekRides/3", 12f, if (weekRides >= 3) "#6EE7B7" else UiKit.TEXT_DIM, bold = true).apply {
                setPadding(4, 0, 0, 0)
            })

            card.addView(avatar)
            card.addView(nameTv)
            card.addView(ftpTv)
            card.addView(statLine)
            card.addView(dotsRow)
            cardsRow.addView(card)
        }

        // Update Combined Family Weekly Goal bar at bottom of Welcome Screen
        val board = RideSessionManager.db.getFamilyLeaderboard(sinceMs = weekStart)
        val combinedKj = board.sumOf { it.totalKj.toDouble() }.toFloat()
        val goalKj = RideSessionManager.getFamilyWeeklyGoalKj().toFloat()
        val pct = ((combinedKj / goalKj) * 100f).roundToInt()
        familyGoalLabelTv.text = "FAMILY WEEKLY GOAL: ${combinedKj.roundToInt()} / ${goalKj.roundToInt()} kJ  ($pct%)"
        familyGoalBar.removeAllViews()
        val denom = maxOf(goalKj, combinedKj).coerceAtLeast(1f)
        val contributors = board.filter { it.totalKj > 0.5f }
        if (contributors.isEmpty()) {
            familyGoalBar.addView(View(context).apply {
                background = UiKit.pillDrawable("#1E293B", "#334155")
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 0.02f)
            })
            familyGoalBar.addView(View(context).apply {
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 0.98f)
            })
        } else {
            var filledW = 0f
            for (c in contributors) {
                val w = (c.totalKj / denom).coerceAtLeast(0.015f)
                filledW += w
                familyGoalBar.addView(View(context).apply {
                    background = UiKit.pillDrawable(c.rider.avatarColor, c.rider.avatarColor)
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, w).apply { rightMargin = 2 }
                })
            }
            val rem = (1f - filledW).coerceAtLeast(0f)
            if (rem > 0.005f) {
                familyGoalBar.addView(View(context).apply {
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, rem)
                })
            }
        }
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
}
