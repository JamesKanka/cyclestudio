package com.cyclestudio.app.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Crisp, unified monochrome stroke icon system (Lucide/SF-Symbols style).
 * Replaces inconsistent platform emojis with clean geometric vector strokes.
 */
enum class AppIcon {
    RIDE,
    WORKOUTS,
    ROUTES,
    ARCADE,
    VIDEO,
    MUSIC,
    FAMILY,
    APPS,
    HISTORY,
    CAMERA,
    HEART,
    PLAY,
    PAUSE,
    SKIP_NEXT,
    SKIP_PREV,
    VOLUME,
    SEARCH,
    EXPAND,
    BLUETOOTH,
    SYNC,
    BACK,
    HOME,
    CHEVRON_UP,
    CHEVRON_DOWN
}

class VectorIconDrawable(
    private val icon: AppIcon,
    colorInt: Int,
    private val sizePx: Int = 44
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorInt
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = sizePx * 0.085f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorInt
        style = Paint.Style.FILL
    }

    fun setTintColor(colorInt: Int) {
        paint.color = colorInt
        fillPaint.color = colorInt
        invalidateSelf()
    }

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = if (b.width() > 0) b.width().toFloat() else sizePx.toFloat()
        val h = if (b.height() > 0) b.height().toFloat() else sizePx.toFloat()
        val s = minOf(w, h)
        val ox = b.left + (w - s) / 2f
        val oy = b.top + (h - s) / 2f
        paint.strokeWidth = (s * 0.085f).coerceAtLeast(2f)

        canvas.save()
        canvas.translate(ox, oy)
        val u = s / 24f // 24x24 Lucide coordinate grid

        when (icon) {
            AppIcon.RIDE -> {
                // Speedometer gauge + needle
                canvas.drawArc(RectF(3 * u, 4 * u, 21 * u, 22 * u), 150f, 240f, false, paint)
                canvas.drawLine(12 * u, 13 * u, 16.5f * u, 8.5f * u, paint)
                canvas.drawCircle(12 * u, 13 * u, 1.5f * u, fillPaint)
            }
            AppIcon.WORKOUTS -> {
                // Structured power zone bars
                canvas.drawRoundRect(RectF(3 * u, 13 * u, 7 * u, 20 * u), u, u, paint)
                canvas.drawRoundRect(RectF(10 * u, 8 * u, 14 * u, 20 * u), u, u, paint)
                canvas.drawRoundRect(RectF(17 * u, 4 * u, 21 * u, 20 * u), u, u, paint)
            }
            AppIcon.ROUTES -> {
                // Mountain peaks
                val p = Path().apply {
                    moveTo(2.5f * u, 19 * u)
                    lineTo(9.5f * u, 6.5f * u)
                    lineTo(14 * u, 14 * u)
                    lineTo(16.8f * u, 10 * u)
                    lineTo(21.5f * u, 19 * u)
                    close()
                }
                canvas.drawPath(p, paint)
            }
            AppIcon.ARCADE -> {
                // Clean gamepad outline + D-pad + buttons
                canvas.drawRoundRect(RectF(2.5f * u, 7 * u, 21.5f * u, 17.5f * u), 4.5f * u, 4.5f * u, paint)
                canvas.drawLine(7.5f * u, 10.5f * u, 7.5f * u, 14 * u, paint)
                canvas.drawLine(5.8f * u, 12.25f * u, 9.2f * u, 12.25f * u, paint)
                canvas.drawCircle(15.5f * u, 11.2f * u, 1.1f * u, fillPaint)
                canvas.drawCircle(18 * u, 13.3f * u, 1.1f * u, fillPaint)
            }
            AppIcon.VIDEO -> {
                // Rounded screen + crisp play triangle
                canvas.drawRoundRect(RectF(2.5f * u, 5 * u, 21.5f * u, 19 * u), 3 * u, 3 * u, paint)
                val tri = Path().apply {
                    moveTo(10 * u, 9 * u)
                    lineTo(16 * u, 12 * u)
                    lineTo(10 * u, 15 * u)
                    close()
                }
                canvas.drawPath(tri, fillPaint)
            }
            AppIcon.MUSIC -> {
                // Beamed eighth notes
                canvas.drawCircle(7 * u, 18 * u, 2.4f * u, paint)
                canvas.drawCircle(17 * u, 16 * u, 2.4f * u, paint)
                canvas.drawLine(9.4f * u, 18 * u, 9.4f * u, 6 * u, paint)
                canvas.drawLine(19.4f * u, 16 * u, 19.4f * u, 4.5f * u, paint)
                canvas.drawLine(9.4f * u, 6 * u, 19.4f * u, 4.5f * u, paint)
            }
            AppIcon.FAMILY -> {
                // Trophy cup
                val cup = Path().apply {
                    moveTo(7 * u, 4 * u)
                    lineTo(17 * u, 4 * u)
                    lineTo(16 * u, 11 * u)
                    quadTo(12 * u, 15.5f * u, 8 * u, 11 * u)
                    close()
                }
                canvas.drawPath(cup, paint)
                canvas.drawArc(RectF(3.5f * u, 5 * u, 7.5f * u, 10.5f * u), 90f, 180f, false, paint)
                canvas.drawArc(RectF(16.5f * u, 5 * u, 20.5f * u, 10.5f * u), -90f, 180f, false, paint)
                canvas.drawLine(12 * u, 13.5f * u, 12 * u, 19 * u, paint)
                canvas.drawLine(8 * u, 19.5f * u, 16 * u, 19.5f * u, paint)
            }
            AppIcon.APPS -> {
                // 2x2 rounded grid
                canvas.drawRoundRect(RectF(3.5f * u, 3.5f * u, 10.5f * u, 10.5f * u), 2 * u, 2 * u, paint)
                canvas.drawRoundRect(RectF(13.5f * u, 3.5f * u, 20.5f * u, 10.5f * u), 2 * u, 2 * u, paint)
                canvas.drawRoundRect(RectF(3.5f * u, 13.5f * u, 10.5f * u, 20.5f * u), 2 * u, 2 * u, paint)
                canvas.drawRoundRect(RectF(13.5f * u, 13.5f * u, 20.5f * u, 20.5f * u), 2 * u, 2 * u, paint)
            }
            AppIcon.HISTORY -> {
                // Activity trendline
                val p = Path().apply {
                    moveTo(3 * u, 16 * u)
                    lineTo(8 * u, 11 * u)
                    lineTo(12.5f * u, 14.5f * u)
                    lineTo(20.5f * u, 6.5f * u)
                }
                canvas.drawPath(p, paint)
                canvas.drawLine(15.5f * u, 6.5f * u, 20.5f * u, 6.5f * u, paint)
                canvas.drawLine(20.5f * u, 6.5f * u, 20.5f * u, 11.5f * u, paint)
            }
            AppIcon.CAMERA -> {
                val body = Path().apply {
                    moveTo(3 * u, 8 * u)
                    lineTo(7 * u, 8 * u)
                    lineTo(9 * u, 5.5f * u)
                    lineTo(15 * u, 5.5f * u)
                    lineTo(17 * u, 8 * u)
                    lineTo(21 * u, 8 * u)
                    lineTo(21 * u, 19 * u)
                    lineTo(3 * u, 19 * u)
                    close()
                }
                canvas.drawPath(body, paint)
                canvas.drawCircle(12 * u, 13.5f * u, 3.2f * u, paint)
            }
            AppIcon.HEART -> {
                val p = Path().apply {
                    moveTo(12 * u, 20 * u)
                    cubicTo(4 * u, 14.5f * u, 3 * u, 8.5f * u, 6.5f * u, 5.8f * u)
                    cubicTo(9 * u, 4 * u, 11.2f * u, 5.5f * u, 12 * u, 7.5f * u)
                    cubicTo(12.8f * u, 5.5f * u, 15 * u, 4 * u, 17.5f * u, 5.8f * u)
                    cubicTo(21 * u, 8.5f * u, 20 * u, 14.5f * u, 12 * u, 20 * u)
                    close()
                }
                canvas.drawPath(p, paint)
            }
            AppIcon.PLAY -> {
                val tri = Path().apply {
                    moveTo(7 * u, 5 * u)
                    lineTo(19 * u, 12 * u)
                    lineTo(7 * u, 19 * u)
                    close()
                }
                canvas.drawPath(tri, fillPaint)
            }
            AppIcon.PAUSE -> {
                canvas.drawRoundRect(RectF(6 * u, 5 * u, 10 * u, 19 * u), u, u, fillPaint)
                canvas.drawRoundRect(RectF(14 * u, 5 * u, 18 * u, 19 * u), u, u, fillPaint)
            }
            AppIcon.SKIP_NEXT -> {
                val tri = Path().apply {
                    moveTo(5 * u, 6 * u)
                    lineTo(14.5f * u, 12 * u)
                    lineTo(5 * u, 18 * u)
                    close()
                }
                canvas.drawPath(tri, fillPaint)
                canvas.drawLine(18 * u, 6 * u, 18 * u, 18 * u, paint)
            }
            AppIcon.SKIP_PREV -> {
                val tri = Path().apply {
                    moveTo(19 * u, 6 * u)
                    lineTo(9.5f * u, 12 * u)
                    lineTo(19 * u, 18 * u)
                    close()
                }
                canvas.drawPath(tri, fillPaint)
                canvas.drawLine(6 * u, 6 * u, 6 * u, 18 * u, paint)
            }
            AppIcon.VOLUME -> {
                val spk = Path().apply {
                    moveTo(4 * u, 9.5f * u)
                    lineTo(8.5f * u, 9.5f * u)
                    lineTo(13.5f * u, 5.5f * u)
                    lineTo(13.5f * u, 18.5f * u)
                    lineTo(8.5f * u, 14.5f * u)
                    lineTo(4 * u, 14.5f * u)
                    close()
                }
                canvas.drawPath(spk, paint)
                canvas.drawArc(RectF(14.5f * u, 8.5f * u, 18.5f * u, 15.5f * u), -55f, 110f, false, paint)
            }
            AppIcon.SEARCH -> {
                canvas.drawCircle(10.5f * u, 10.5f * u, 6.2f * u, paint)
                canvas.drawLine(15.2f * u, 15.2f * u, 20.5f * u, 20.5f * u, paint)
            }
            AppIcon.EXPAND -> {
                canvas.drawLine(4 * u, 9 * u, 4 * u, 4 * u, paint)
                canvas.drawLine(4 * u, 4 * u, 9 * u, 4 * u, paint)
                canvas.drawLine(20 * u, 15 * u, 20 * u, 20 * u, paint)
                canvas.drawLine(20 * u, 20 * u, 15 * u, 20 * u, paint)
            }
            AppIcon.BLUETOOTH -> {
                val p = Path().apply {
                    moveTo(7 * u, 7 * u)
                    lineTo(17 * u, 17 * u)
                    lineTo(12 * u, 21 * u)
                    lineTo(12 * u, 3 * u)
                    lineTo(17 * u, 7 * u)
                    lineTo(7 * u, 17 * u)
                }
                canvas.drawPath(p, paint)
            }
            AppIcon.SYNC -> {
                canvas.drawArc(RectF(4 * u, 4 * u, 20 * u, 20 * u), 20f, 140f, false, paint)
                canvas.drawArc(RectF(4 * u, 4 * u, 20 * u, 20 * u), 200f, 140f, false, paint)
            }
            AppIcon.BACK -> {
                // Crisp left arrow
                canvas.drawLine(19 * u, 12 * u, 5 * u, 12 * u, paint)
                val p = Path().apply {
                    moveTo(11.5f * u, 5.5f * u)
                    lineTo(5 * u, 12 * u)
                    lineTo(11.5f * u, 18.5f * u)
                }
                canvas.drawPath(p, paint)
            }
            AppIcon.HOME -> {
                val roof = Path().apply {
                    moveTo(3.5f * u, 11 * u)
                    lineTo(12 * u, 3.5f * u)
                    lineTo(20.5f * u, 11 * u)
                }
                canvas.drawPath(roof, paint)
                val body = Path().apply {
                    moveTo(6 * u, 9.5f * u)
                    lineTo(6 * u, 20 * u)
                    lineTo(18 * u, 20 * u)
                    lineTo(18 * u, 9.5f * u)
                }
                canvas.drawPath(body, paint)
            }
            AppIcon.CHEVRON_UP -> {
                val p = Path().apply {
                    moveTo(6 * u, 15 * u)
                    lineTo(12 * u, 9 * u)
                    lineTo(18 * u, 15 * u)
                }
                canvas.drawPath(p, paint)
            }
            AppIcon.CHEVRON_DOWN -> {
                val p = Path().apply {
                    moveTo(6 * u, 9 * u)
                    lineTo(12 * u, 15 * u)
                    lineTo(18 * u, 9 * u)
                }
                canvas.drawPath(p, paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
