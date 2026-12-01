package com.cyclestudio.app.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cyclestudio.app.data.CycleDatabase
import com.cyclestudio.app.data.RiderProfile
import com.cyclestudio.app.server.CompanionWebServer
import com.cyclestudio.app.service.RideSessionManager
import kotlin.math.roundToInt

object ProfileDialogs {

    fun showRiderSwitcher(context: Context, onChanged: () -> Unit) {
        val riders = RideSessionManager.riders.value
        val active = RideSessionManager.activeRider.value

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(36, 30, 36, 26)
        }

        val title = TextView(context).apply {
            text = "MANAGE RIDER PROFILES"
            textSize = 24f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            letterSpacing = 0.06f
        }
        val subtitle = UiKit.makeLabel(
            context,
            "Each rider gets independent FTP, Power Zones, Ride History, PRs, and Cloud Sync (Intervals.icu / Strava).",
            14f
        )
        root.addView(title)
        root.addView(subtitle)

        var dialog: AlertDialog? = null

        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 18; bottomMargin = 18 }
        }

        for (rider in riders) {
            val stats = RideSessionManager.db.getStatsForUser(rider.id)
            val isSelected = rider.id == active.id
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 14, 22, 14)
                background = UiKit.cardDrawable(
                    fillHex = if (isSelected) "#142438" else UiKit.BG_CARD,
                    strokeHex = if (isSelected) "#38BDF8" else UiKit.BORDER_SUBTLE,
                    radius = 16f
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
                setOnClickListener {
                    RideSessionManager.selectRider(rider.id)
                    dialog?.dismiss()
                    onChanged()
                }
            }

            val avatar = UiKit.makeAvatarView(context, rider, 56, 18f).apply {
                layoutParams = LinearLayout.LayoutParams(56, 56).apply { rightMargin = 18 }
            }

            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val syncTag = if (rider.hasCloudSync) "  •  AUTO-SYNC ON" else ""
            val nameTv = TextView(context).apply {
                text = rider.name + (if (isSelected) "  •  ACTIVE" else "") + syncTag
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
            }
            val metaTv = UiKit.makeLabel(
                context,
                "FTP ${rider.ftpWatts}W  •  ${rider.weightLbs} lbs  •  Max HR ${rider.maxHr}  •  ${stats.totalRides} rides (${stats.totalKj.roundToInt()} kJ)",
                13.5f,
                UiKit.TEXT_MUTED
            )
            info.addView(nameTv)
            info.addView(metaTv)

            val photoBtn = UiKit.makeButton(context, "Photo", "#0C2538", "#38BDF8", "#7DD3FC", 13f, 16, 10) {
                com.cyclestudio.app.camera.CameraCaptureDialog.show(
                    context = context,
                    title = "${rider.name}'s Profile Photo",
                    subtitle = "Smile! Saved locally for the Welcome Screen & Family Leaderboard"
                ) { bmp ->
                    val savedPath = com.cyclestudio.app.camera.PhotoCardGenerator.saveAvatarPhoto(bmp, rider.id, RideSessionManager.photosDir())
                    RideSessionManager.updateRiderPhoto(rider.id, savedPath)
                    dialog?.dismiss()
                    onChanged()
                    showRiderSwitcher(context, onChanged)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 10 }
            }

            val editBtn = UiKit.makeButton(context, "Edit", "#1E293B", "#475569", padH = 20, padV = 10) {
                dialog?.dismiss()
                showEditRiderDialog(context, rider) {
                    onChanged()
                    showRiderSwitcher(context, onChanged)
                }
            }

            row.addView(avatar)
            row.addView(info)
            row.addView(photoBtn)
            row.addView(editBtn)
            listContainer.addView(row)
        }

        val scroll = ScrollView(context).apply {
            addView(listContainer)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 420)
        }
        root.addView(scroll)

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val addBtn = UiKit.makeButton(context, "+ Add New Rider", "#0EA5E9", "#38BDF8", padH = 24, padV = 12) {
            dialog?.dismiss()
            showEditRiderDialog(context, null) { onChanged() }
        }
        val closeBtn = UiKit.makeButton(context, "Close", "#1E293B", "#334155", padH = 22, padV = 12) {
            dialog?.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        }
        footer.addView(addBtn)
        footer.addView(closeBtn)
        root.addView(footer)

        dialog = AlertDialog.Builder(context).setView(root).create()
        dialog.show()
    }

    fun showEditRiderDialog(context: Context, existing: RiderProfile?, onSaved: () -> Unit) {
        val isNew = existing == null
        var selectedColor = existing?.avatarColor ?: CycleDatabase.AVATAR_COLORS[RideSessionManager.riders.value.size % CycleDatabase.AVATAR_COLORS.size]

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(34, 28, 34, 24)
        }

        outer.addView(TextView(context).apply {
            text = if (isNew) "ADD NEW RIDER" else "EDIT RIDER PROFILE"
            textSize = 22f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 }
        })

        val form = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun makeField(label: String, initial: String, inputType: Int, hintText: String = ""): EditText {
            form.addView(UiKit.makeLabel(context, label, 12.5f, UiKit.TEXT_MUTED, bold = true))
            val et = EditText(context).apply {
                setText(initial)
                hint = hintText
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor(UiKit.TEXT_DIM))
                this.inputType = inputType
                setPadding(18, 12, 18, 12)
                background = UiKit.cardDrawable(UiKit.BG_CARD, "#334155", 12f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 4; bottomMargin = 12
                }
            }
            form.addView(et)
            return et
        }

        val nameInput = makeField("RIDER NAME", existing?.name ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val ftpInput = makeField("FTP (WATTS) — sets your 7 Power Zones", (existing?.ftpWatts ?: 150).toString(), InputType.TYPE_CLASS_NUMBER)
        val weightInput = makeField("WEIGHT (LBS) — used for W/kg & GPX climbing speed", (existing?.weightLbs ?: 150).toString(), InputType.TYPE_CLASS_NUMBER)
        val maxHrInput = makeField("MAX HEART RATE (BPM) — sets your 5 HR Zones", (existing?.maxHr ?: 185).toString(), InputType.TYPE_CLASS_NUMBER)

        form.addView(UiKit.makeLabel(context, "AVATAR COLOR", 12.5f, UiKit.TEXT_MUTED, bold = true))
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 6; bottomMargin = 16
            }
        }
        val colorDots = mutableListOf<Pair<String, View>>()
        fun refreshColorSelection() {
            for ((hex, view) in colorDots) {
                view.background = UiKit.cardDrawable(
                    fillHex = hex,
                    strokeHex = if (hex == selectedColor) "#FFFFFF" else hex,
                    radius = 999f,
                    strokeWidth = if (hex == selectedColor) 6 else 2
                )
            }
        }
        for (hex in CycleDatabase.AVATAR_COLORS) {
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(48, 48).apply { rightMargin = 12 }
                setOnClickListener { selectedColor = hex; refreshColorSelection() }
            }
            colorDots.add(hex to dot)
            colorRow.addView(dot)
        }
        refreshColorSelection()
        form.addView(colorRow)

        form.addView(UiKit.makeLabel(
            context,
            "AUTO-SYNC (OPTIONAL — tap Phone QR in sidebar to paste from your phone or laptop)",
            12.5f,
            "#38BDF8",
            bold = true
        ).apply { setPadding(0, 6, 0, 8) })

        val intervalsIdInput = makeField("INTERVALS.ICU ATHLETE ID (e.g. i12345)", existing?.intervalsAthleteId ?: "", InputType.TYPE_CLASS_TEXT, "Optional")
        val intervalsKeyInput = makeField("INTERVALS.ICU API KEY", existing?.intervalsApiKey ?: "", InputType.TYPE_CLASS_TEXT, "Optional")
        val stravaTokenInput = makeField("STRAVA ACCESS TOKEN", existing?.stravaToken ?: "", InputType.TYPE_CLASS_TEXT, "Optional")

        val scroll = ScrollView(context).apply {
            addView(form)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 420)
        }
        outer.addView(scroll)

        var dialog: AlertDialog? = null
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 14 }
        }

        if (!isNew && RideSessionManager.riders.value.size > 1) {
            actions.addView(UiKit.makeButton(context, "Delete Rider", "#3B1318", "#EF4444", "#FCA5A5", padH = 18, padV = 11) {
                RideSessionManager.deleteRider(existing!!.id)
                dialog?.dismiss()
                onSaved()
            })
            actions.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        }

        actions.addView(UiKit.makeButton(context, "Cancel", "#1E293B", "#334155", padH = 20, padV = 11) { dialog?.dismiss() })
        actions.addView(UiKit.makeButton(context, if (isNew) "Create Rider" else "Save Changes", "#0EA5E9", "#38BDF8", padH = 24, padV = 11) {
            val name = nameInput.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(context, "Please enter a rider name", Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            val ftp = ftpInput.text.toString().toIntOrNull()?.coerceIn(50, 500) ?: 150
            val lbs = weightInput.text.toString().toFloatOrNull()?.coerceIn(55f, 400f) ?: 150f
            val kg = lbs / 2.20462f
            val maxHr = maxHrInput.text.toString().toIntOrNull()?.coerceIn(120, 220) ?: 185
            val intId = intervalsIdInput.text.toString().trim()
            val intKey = intervalsKeyInput.text.toString().trim()
            val strava = stravaTokenInput.text.toString().trim()

            if (isNew) {
                RideSessionManager.addRider(name, selectedColor, ftp, kg, maxHr, intId, intKey, strava)
            } else {
                RideSessionManager.updateRider(
                    existing!!.copy(
                        name = name,
                        avatarColor = selectedColor,
                        ftpWatts = ftp,
                        weightKg = kg,
                        maxHr = maxHr,
                        intervalsAthleteId = intId,
                        intervalsApiKey = intKey,
                        stravaToken = strava
                    )
                )
            }
            dialog?.dismiss()
            onSaved()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 12 }
        })
        outer.addView(actions)

        dialog = AlertDialog.Builder(context).setView(outer).create()
        dialog.show()
    }
}
