package com.cyclestudio.app.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import com.cyclestudio.app.ble.HrState
import com.cyclestudio.app.service.RideSessionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

object BleHrDialog {

    fun show(context: Context, scope: LifecycleCoroutineScope) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(34, 30, 34, 24)
        }

        val title = TextView(context).apply {
            text = "BLUETOOTH HEART RATE MONITOR"
            textSize = 22f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val subtitle = UiKit.makeLabel(
            context,
            "Supports Polar, Wahoo, Garmin, Coospo, Scosche, and Apple Watch (via HeartCast).\nTip: Do NOT pair your iPhone in System Bluetooth Settings — start HeartCast on Watch + iPhone and tap Scan below.",
            13f
        )
        val statusTv = UiKit.makeLabel(context, "Ready to scan", 15f, "#F43F5E", bold = true).apply {
            setPadding(0, 14, 0, 12)
        }

        val deviceList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply {
            addView(deviceList)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 240)
        }

        var dialog: AlertDialog? = null
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 16 }
        }
        val scanBtn = UiKit.makeButton(context, "Scan HR Monitors", "#0EA5E9", "#38BDF8") {
            RideSessionManager.hrManager.startScan(includeAllNamed = false)
        }
        val scanAllBtn = UiKit.makeButton(context, "Scan All BLE", "#1E293B", "#475569", "#7DD3FC") {
            RideSessionManager.hrManager.startScan(includeAllNamed = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }
        val disconnectBtn = UiKit.makeButton(context, "Disconnect", "#3B1318", "#EF4444", "#FCA5A5") {
            RideSessionManager.hrManager.disconnect()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }
        val closeBtn = UiKit.makeButton(context, "Close", "#1E293B", "#334155") {
            RideSessionManager.hrManager.stopScan()
            dialog?.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = 10 }
        }

        footer.addView(scanBtn)
        footer.addView(scanAllBtn)
        footer.addView(disconnectBtn)
        footer.addView(closeBtn)

        root.addView(title)
        root.addView(subtitle)
        root.addView(statusTv)
        root.addView(scroll)
        root.addView(footer)

        var collectJob: Job? = null
        dialog = AlertDialog.Builder(context)
            .setView(root)
            .setOnDismissListener {
                RideSessionManager.hrManager.stopScan()
                collectJob?.cancel()
            }
            .create()

        collectJob = scope.launch {
            RideSessionManager.hrManager.state.collect { st: HrState ->
                statusTv.text = if (st.isConnected && st.bpm > 0) {
                    "♥ ${st.bpm} BPM  •  ${st.statusText}"
                } else {
                    st.statusText
                }
                scanBtn.text = if (st.isScanning) "Scanning..." else "Scan Again"
                deviceList.removeAllViews()
                if (st.discovered.isEmpty()) {
                    deviceList.addView(UiKit.makeLabel(context, "No BLE HR monitors discovered yet.", 14f, UiKit.TEXT_DIM))
                } else {
                    for (dev in st.discovered) {
                        val row = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(18, 14, 18, 14)
                            background = UiKit.cardDrawable(UiKit.BG_CARD, UiKit.BORDER_SUBTLE, 14f)
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
                            setOnClickListener { RideSessionManager.hrManager.connect(dev.device) }
                        }
                        val hrTag = if (dev.hasHrUuid) "  •  HR" else ""
                        row.addView(UiKit.makeLabel(context, "${dev.name}$hrTag  (${dev.rssi} dBm)", 15.5f, "#FFFFFF", bold = true).apply {
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        row.addView(UiKit.makeLabel(context, "CONNECT", 13f, "#38BDF8", bold = true))
                        deviceList.addView(row)
                    }
                }
            }
        }

        dialog.show()
        RideSessionManager.hrManager.startScan()
    }
}
