package com.cyclestudio.app.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Shared dark-mode Quick Display & Audio popover used in BOTH CycleStudio's top header
 * and the SmartTube Top Chrome Bar for effortless mid-ride Volume, Mute, and Brightness control.
 */
object QuickControlsPanel {

    fun showDialog(context: Context, onStartScreensaver: (() -> Unit)? = null) {
        var dlg: AlertDialog? = null
        val panel = buildView(context, onStartScreensaver = onStartScreensaver) { dlg?.dismiss() }
        dlg = AlertDialog.Builder(context).setView(panel).create()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
    }

    fun buildView(context: Context, onStartScreensaver: (() -> Unit)? = null, onClose: () -> Unit): LinearLayout {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        var curVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        var savedPreMuteVol = if (curVol > 0) curVol else (maxVol * 0.45f).roundToInt().coerceAtLeast(1)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardDrawable("#F20B1018", "#334155", 22f, 2)
            setPadding(24, 20, 24, 20)
            elevation = 20f
        }

        // Header row
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
        }
        header.addView(UiKit.makeIconView(context, AppIcon.VOLUME, 22, "#38BDF8").apply {
            layoutParams = LinearLayout.LayoutParams(22, 22).apply { rightMargin = 10 }
        })
        header.addView(UiKit.makeLabel(context, "AUDIO & DISPLAY", 16f, "#FFFFFF", bold = true).apply {
            letterSpacing = 0.06f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(context).apply {
            text = "Done"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(16, 7, 16, 7)
            background = UiKit.pillDrawable("#1E293B", "#475569")
            setOnClickListener { onClose() }
        })
        root.addView(header)

        // ==================== VOLUME SECTION ====================
        val volTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
        }
        volTop.addView(UiKit.makeLabel(context, "VOLUME", 12.5f, UiKit.TEXT_MUTED, bold = true).apply {
            letterSpacing = 0.08f
        })
        val volPctTv = UiKit.makeLabel(context, "${(curVol * 100f / maxVol).roundToInt()}%", 14f, "#38BDF8", bold = true).apply {
            setPadding(10, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        volTop.addView(volPctTv)

        val muteBtn = TextView(context).apply {
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(14, 6, 14, 6)
        }
        volTop.addView(muteBtn)
        root.addView(volTop)

        val volSeek = SeekBar(context).apply {
            max = maxVol
            progress = curVol
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun syncVolUi(v: Int) {
            curVol = v.coerceIn(0, maxVol)
            volPctTv.text = if (curVol == 0) "Muted" else "${(curVol * 100f / maxVol).roundToInt()}%"
            volPctTv.setTextColor(Color.parseColor(if (curVol == 0) "#FCA5A5" else "#38BDF8"))
            if (curVol == 0) {
                muteBtn.text = "Unmute"
                muteBtn.setTextColor(Color.parseColor("#FCA5A5"))
                muteBtn.background = UiKit.pillDrawable("#3B1318", "#EF4444")
            } else {
                savedPreMuteVol = curVol
                muteBtn.text = "Mute"
                muteBtn.setTextColor(Color.parseColor("#CBD5E1"))
                muteBtn.background = UiKit.pillDrawable("#1E293B", "#475569")
            }
        }

        fun applyVol(v: Int) {
            val clamped = v.coerceIn(0, maxVol)
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0) }
            volSeek.progress = clamped
            syncVolUi(clamped)
        }

        muteBtn.setOnClickListener {
            if (curVol == 0) applyVol(savedPreMuteVol.coerceAtLeast(1)) else applyVol(0)
        }

        volSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0) }
                    syncVolUi(progress)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        syncVolUi(curVol)

        val volRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 18 }
        }
        volRow.addView(makeStepBtn(context, "−") { applyVol(curVol - maxOf(1, maxVol / 10)) })
        volRow.addView(volSeek)
        volRow.addView(makeStepBtn(context, "+") { applyVol(curVol + maxOf(1, maxVol / 10)) })
        root.addView(volRow)

        // Divider
        root.addView(View(context).apply {
            setBackgroundColor(Color.parseColor("#1E293B"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply { bottomMargin = 16 }
        })

        // ==================== BRIGHTNESS SECTION ====================
        val curBright = readSystemBrightness(context)
        val brightTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
        }
        brightTop.addView(UiKit.makeLabel(context, "SCREEN BRIGHTNESS", 12.5f, UiKit.TEXT_MUTED, bold = true).apply {
            letterSpacing = 0.08f
        })
        val brightPctTv = UiKit.makeLabel(context, "${(curBright * 100f / 255f).roundToInt()}%", 14f, "#FACC15", bold = true).apply {
            setPadding(10, 0, 0, 0)
        }
        brightTop.addView(brightPctTv)
        root.addView(brightTop)

        val brightSeek = SeekBar(context).apply {
            max = 255
            progress = curBright
            progressTintList = ColorStateList.valueOf(Color.parseColor("#FACC15"))
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }

        fun applyBright(value255: Int) {
            val clamped = value255.coerceIn(12, 255)
            brightSeek.progress = clamped
            brightPctTv.text = "${(clamped * 100f / 255f).roundToInt()}%"
            if (!writeSystemBrightness(context, clamped)) {
                Toast.makeText(context, "Allow 'Modify system settings' for brightness control", Toast.LENGTH_SHORT).show()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
        }

        brightSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val clamped = progress.coerceIn(12, 255)
                    brightPctTv.text = "${(clamped * 100f / 255f).roundToInt()}%"
                    writeSystemBrightness(context, clamped)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        root.addView(brightSeek)

        // 1-tap Brightness Presets
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val presets = listOf(
            "Night 15%" to 38,
            "Dim 40%" to 102,
            "Normal 75%" to 191,
            "Max 100%" to 255
        )
        presets.forEachIndexed { idx, (label, val255) ->
            presetRow.addView(TextView(context).apply {
                text = label
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(12, 10, 12, 10)
                background = UiKit.pillDrawable("#1E293B", "#475569")
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = 8
                }
                setOnClickListener { applyBright(val255) }
            })
        }
        root.addView(presetRow)

        if (onStartScreensaver != null) {
            root.addView(TextView(context).apply {
                text = "Start Ambient Screensaver Now"
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor("#7DD3FC"))
                gravity = Gravity.CENTER
                setPadding(16, 11, 16, 11)
                background = UiKit.pillDrawable("#0C2538", "#38BDF8")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 14 }
                setOnClickListener {
                    onClose()
                    onStartScreensaver()
                }
            })
        }

        return root
    }

    private fun makeStepBtn(context: Context, symbol: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = symbol
            textSize = 18f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = UiKit.pillDrawable("#1E293B", "#475569")
            layoutParams = LinearLayout.LayoutParams(44, 44).apply {
                leftMargin = 4
                rightMargin = 4
            }
            setOnClickListener { onClick() }
        }
    }

    private fun readSystemBrightness(context: Context): Int {
        return runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 191)
        }.getOrDefault(191).coerceIn(12, 255)
    }

    private fun writeSystemBrightness(context: Context, value255: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(context)) {
            return false
        }
        return runCatching {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                value255.coerceIn(12, 255)
            )
            true
        }.getOrDefault(false)
    }
}
