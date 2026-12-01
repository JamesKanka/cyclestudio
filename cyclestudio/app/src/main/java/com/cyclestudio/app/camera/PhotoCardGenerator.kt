package com.cyclestudio.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.cyclestudio.app.data.RideRecord
import com.cyclestudio.app.data.RiderProfile
import com.cyclestudio.app.ui.UiKit
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Generates local high-res JPEG photos & branded Before/After Sweat Check stats cards
 * plus Arcade Victory Mugshots. Everything is saved strictly locally on the bike.
 */
object PhotoCardGenerator {

    fun saveAvatarPhoto(raw: Bitmap, userId: Long, photosDir: File): String {
        photosDir.mkdirs()
        val size = min(raw.width, raw.height)
        val x = (raw.width - size) / 2
        val y = (raw.height - size) / 2
        val square = Bitmap.createBitmap(raw, x, y, size, size)
        val scaled = Bitmap.createScaledBitmap(square, 320, 320, true)
        if (square != raw) square.recycle()

        val outFile = File(photosDir, "avatar_u${userId}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        scaled.recycle()
        return outFile.absolutePath
    }

    fun saveRawRidePhoto(raw: Bitmap, prefix: String, photosDir: File): String {
        photosDir.mkdirs()
        val outFile = File(photosDir, "${prefix}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { raw.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return outFile.absolutePath
    }

    /**
     * Builds a 1280x720 branded Workout Card:
     *  - Side-by-side BEFORE | AFTER collage if both photos exist
     *  - Single full-bleed Post-Ride Polaroid if only one photo exists
     */
    fun generateWorkoutCard(
        beforePath: String,
        afterPath: String,
        ride: RideRecord,
        rider: RiderProfile,
        photosDir: File
    ): String {
        photosDir.mkdirs()
        val beforeBmp = beforePath.takeIf { it.isNotBlank() && File(it).exists() }?.let { BitmapFactory.decodeFile(it) }
        val afterBmp = afterPath.takeIf { it.isNotBlank() && File(it).exists() }?.let { BitmapFactory.decodeFile(it) }

        val w = 1280
        val h = 720
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#0A0D12"))

        val photoBottom = 560f
        if (beforeBmp != null && afterBmp != null) {
            drawCenterCrop(canvas, beforeBmp, RectF(0f, 0f, 637f, photoBottom))
            drawCenterCrop(canvas, afterBmp, RectF(643f, 0f, 1280f, photoBottom))
            drawTagPill(canvas, "BEFORE", 24f, 24f, "#0F172A", "#38BDF8")
            drawTagPill(canvas, "AFTER", 667f, 24f, "#0B291E", "#10B981")
        } else {
            val single = afterBmp ?: beforeBmp
            if (single != null) {
                drawCenterCrop(canvas, single, RectF(0f, 0f, w.toFloat(), photoBottom))
                drawTagPill(canvas, if (afterBmp != null) "POST-RIDE" else "PRE-RIDE", 24f, 24f, "#0B291E", "#10B981")
            }
        }
        beforeBmp?.recycle()
        afterBmp?.recycle()

        // Gradient scrim above bottom stats bar
        val scrim = Paint().apply {
            shader = LinearGradient(0f, 440f, 0f, photoBottom, Color.TRANSPARENT, Color.parseColor("#EE0A0D12"), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 440f, w.toFloat(), photoBottom, scrim)

        // Bottom dark glass stats bar
        val barBg = Paint().apply { color = Color.parseColor("#0E131B") }
        canvas.drawRect(0f, photoBottom, w.toFloat(), h.toFloat(), barBg)
        val divider = Paint().apply { color = Color.parseColor(rider.avatarColor); strokeWidth = 4f }
        canvas.drawLine(0f, photoBottom, w.toFloat(), photoBottom, divider)

        // Rider & Workout Title
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 21f
        }
        val df = SimpleDateFormat("MMM d, yyyy", Locale.US)
        canvas.drawText("${rider.name.uppercase()}  •  ${ride.title}", 36f, 616f, titlePaint)
        canvas.drawText("CYCLESTUDIO  •  ${df.format(Date(ride.startedAt))}  •  ${ride.mode.label}", 36f, 650f, subPaint)

        // Stat columns on right half
        val stats = listOf(
            Triple("TIME", UiKit.formatDuration(ride.durationSec), "#FFFFFF"),
            Triple("OUTPUT", "${ride.totalKj.roundToInt()} kJ", "#38BDF8"),
            Triple("AVG W", "${ride.avgWatts.roundToInt()} W", "#22C55E"),
            Triple("MILES", String.format("%.1f mi", ride.distanceMiles), "#A78BFA"),
            Triple("KCAL", "${ride.calories}", "#FB923C")
        )
        val labelP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val valP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 30f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        var sx = 720f
        for ((lbl, v, hex) in stats) {
            canvas.drawText(lbl, sx, 608f, labelP)
            valP.color = Color.parseColor(hex)
            canvas.drawText(v, sx, 648f, valP)
            sx += 120f
        }

        val safeRider = rider.name.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        val outFile = File(photosDir, "card_${safeRider}_ride_${ride.id}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        out.recycle()
        return outFile.absolutePath
    }

    fun generateArcadeVictoryCard(
        raw: Bitmap,
        riderName: String,
        riderColor: String,
        gameName: String,
        score: Int,
        photosDir: File
    ): String {
        photosDir.mkdirs()
        val w = 800
        val h = 450
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawCenterCrop(canvas, raw, RectF(0f, 0f, w.toFloat(), h.toFloat()))

        val scrim = Paint().apply {
            shader = LinearGradient(0f, 270f, 0f, h.toFloat(), Color.TRANSPARENT, Color.parseColor("#EE0A0D12"), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 270f, w.toFloat(), h.toFloat(), scrim)

        drawTagPill(canvas, "NEW #1 FAMILY RECORD!", 22f, 22f, "#2A2210", "#FACC15")

        val nameP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        val scoreP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FACC15")
            textSize = 40f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(riderColor)
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        canvas.drawText(riderName.uppercase(), 28f, 392f, nameP)
        canvas.drawText(gameName.uppercase(), 28f, 424f, subP)
        canvas.drawText("$score PTS", w - 28f, 412f, scoreP)

        val safe = riderName.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        val outFile = File(photosDir, "victory_${safe}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        out.recycle()
        return outFile.absolutePath
    }

    private fun drawCenterCrop(canvas: Canvas, src: Bitmap, dst: RectF) {
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        val dstRatio = dst.width() / dst.height()
        val srcRect = if (srcRatio > dstRatio) {
            val cropW = (src.height * dstRatio).roundToInt()
            val left = (src.width - cropW) / 2
            Rect(left, 0, left + cropW, src.height)
        } else {
            val cropH = (src.width / dstRatio).roundToInt()
            val top = (src.height - cropH) / 2
            Rect(0, top, src.width, top + cropH)
        }
        canvas.drawBitmap(src, srcRect, dst, Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun drawTagPill(canvas: Canvas, text: String, x: Float, y: Float, fillHex: String, strokeHex: String) {
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        val tw = tp.measureText(text)
        val rect = RectF(x, y, x + tw + 36f, y + 44f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(fillHex); style = Paint.Style.FILL }
        val br = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(strokeHex); style = Paint.Style.STROKE; strokeWidth = 3f }
        canvas.drawRoundRect(rect, 99f, 99f, bg)
        canvas.drawRoundRect(rect, 99f, 99f, br)
        canvas.drawText(text, x + 18f, y + 30f, tp)
    }
}
