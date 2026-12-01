package com.cyclestudio.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.cyclestudio.app.data.RiderProfile
import java.io.File

object UiKit {
    const val BG_ROOT = "#080B10"
    const val BG_SIDEBAR = "#0C1018"
    const val BG_CARD = "#111722"
    const val BG_CARD_ALT = "#161F2E"
    const val BORDER_SUBTLE = "#1E293B"
    const val BORDER_ACTIVE = "#38BDF8"
    const val TEXT_MUTED = "#94A3B8"
    const val TEXT_DIM = "#64748B"

    fun makeIconView(context: Context, icon: AppIcon, sizePx: Int = 26, colorHex: String = "#94A3B8"): ImageView {
        return ImageView(context).apply {
            setImageDrawable(VectorIconDrawable(icon, Color.parseColor(colorHex), sizePx))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
    }

    fun cardDrawable(fillHex: String = BG_CARD, strokeHex: String = BORDER_SUBTLE, radius: Float = 20f, strokeWidth: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.parseColor(fillHex))
            setStroke(strokeWidth, Color.parseColor(strokeHex))
        }
    }

    fun pillDrawable(fillHex: String, strokeHex: String = fillHex, strokeWidth: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = 999f
            setColor(Color.parseColor(fillHex))
            setStroke(strokeWidth, Color.parseColor(strokeHex))
        }
    }

    fun circleDrawable(fillHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
        }
    }

    /** Renders either the rider's circular selfie avatar (with colored ring) or colored initials badge. */
    fun makeAvatarView(context: Context, rider: RiderProfile, sizePx: Int, textSizeSp: Float): View {
        val photoFile = rider.photoPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (photoFile != null && photoFile.exists()) {
            val bmp = runCatching { BitmapFactory.decodeFile(photoFile.absolutePath) }.getOrNull()
            if (bmp != null) {
                val circular = makeCircularBitmap(bmp, sizePx, Color.parseColor(rider.avatarColor))
                bmp.recycle()
                return ImageView(context).apply {
                    setImageBitmap(circular)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
                }
            }
        }
        return TextView(context).apply {
            text = rider.initials
            textSize = textSizeSp
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = circleDrawable(rider.avatarColor)
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
    }

    fun makeCircularBitmap(src: Bitmap, sizePx: Int, ringColor: Int): Bitmap {
        val scaled = Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val radius = sizePx / 2f
        val ringW = (sizePx * 0.055f).coerceIn(3f, 7f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(radius, radius, radius - ringW, paint)

        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ringColor
            strokeWidth = ringW
        }
        canvas.drawCircle(radius, radius, radius - ringW / 2f, ring)
        if (scaled != src) scaled.recycle()
        return out
    }

    fun makeButton(
        context: Context,
        label: String,
        fillHex: String = "#1E293B",
        strokeHex: String = "#334155",
        textColorHex: String = "#FFFFFF",
        textSizeSp: Float = 14f,
        padH: Int = 24,
        padV: Int = 12,
        onClick: () -> Unit
    ): Button {
        return Button(context).apply {
            text = label
            textSize = textSizeSp
            isAllCaps = false
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor(textColorHex))
            setPadding(padH, padV, padH, padV)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            background = pillDrawable(fillHex, strokeHex)
            setOnClickListener { onClick() }
        }
    }

    fun makeLabel(
        context: Context,
        text: String,
        sizeSp: Float = 14f,
        colorHex: String = TEXT_MUTED,
        bold: Boolean = false
    ): TextView {
        return TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(Color.parseColor(colorHex))
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
    }

    fun makeHeroCard(
        context: Context,
        title: String,
        unit: String,
        accentHex: String,
        valueSizeSp: Float = 84f
    ): Pair<LinearLayout, TextView> {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = cardDrawable(BG_CARD, BORDER_SUBTLE, 22f)
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                leftMargin = 8
                rightMargin = 8
            }
        }
        val label = TextView(context).apply {
            text = title
            textSize = 16f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor(accentHex))
            letterSpacing = 0.12f
        }
        val value = TextView(context).apply {
            text = "0"
            textSize = valueSizeSp
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(Color.WHITE)
            fontFeatureSettings = "tnum"
            includeFontPadding = false
        }
        val unitTv = TextView(context).apply {
            text = unit
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(TEXT_DIM))
            letterSpacing = 0.08f
        }
        card.addView(label)
        card.addView(value)
        card.addView(unitTv)
        return card to value
    }

    fun formatDuration(sec: Int): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }
}
