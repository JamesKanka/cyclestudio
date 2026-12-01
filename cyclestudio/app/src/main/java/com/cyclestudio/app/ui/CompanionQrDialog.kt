package com.cyclestudio.app.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.cyclestudio.app.server.CompanionWebServer
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/**
 * Generates crisp offline QR codes for the local Wi-Fi Companion Portal
 * and shows a clean Phone Companion modal with click-to-reveal address.
 */
object CompanionQrDialog {

    fun generateQrBitmap(content: String, sizePx: Int = 380): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        val fg = Color.parseColor("#0A0D12")
        val bg = Color.WHITE
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) fg else bg
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    fun show(
        context: Context,
        title: String = "PHONE COMPANION PORTAL",
        subtitle: String = "Scan with your phone camera (on home Wi-Fi) to send YouTube links to Favorites, upload workouts, set up Strava, or download rides & photos."
    ) {
        val url = CompanionWebServer.getUrl()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor(UiKit.BG_ROOT))
            setPadding(36, 30, 36, 26)
        }

        root.addView(UiKit.makeLabel(context, title, 21f, "#FFFFFF", bold = true).apply {
            gravity = Gravity.CENTER
        })
        root.addView(UiKit.makeLabel(context, subtitle, 14f, UiKit.TEXT_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 20)
        })

        val qrFrame = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = UiKit.cardDrawable("#FFFFFF", "#38BDF8", 22f, 3)
            setPadding(18, 18, 18, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 18 }
        }
        val qrImg = ImageView(context).apply {
            setImageBitmap(generateQrBitmap(url, 340))
            layoutParams = LinearLayout.LayoutParams(340, 340)
        }
        qrFrame.addView(qrImg)
        root.addView(qrFrame)

        // Click-to-reveal address box (hidden by default so screen stays clean!)
        val addrTv = TextView(context).apply {
            text = url
            textSize = 18f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#6EE7B7"))
            gravity = Gravity.CENTER
            setPadding(22, 10, 22, 10)
            background = UiKit.cardDrawable("#0B291E", "#10B981", 12f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
        }
        root.addView(addrTv)

        var dialog: AlertDialog? = null
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        lateinit var revealBtn: Button
        revealBtn = UiKit.makeButton(context, "Show Address", "#1E293B", "#475569", "#7DD3FC", 13.5f, 18, 10) {
            val showing = addrTv.visibility == View.VISIBLE
            addrTv.visibility = if (showing) View.GONE else View.VISIBLE
            revealBtn.text = if (showing) "Show Address" else "Hide Address"
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 12 }
        }
        val closeBtn = UiKit.makeButton(context, "Done", "#0EA5E9", "#38BDF8", "#FFFFFF", 14f, 24, 10) {
            dialog?.dismiss()
        }
        btnRow.addView(revealBtn)
        btnRow.addView(closeBtn)
        root.addView(btnRow)

        dialog = AlertDialog.Builder(context).setView(root).create()
        dialog.show()
    }
}
