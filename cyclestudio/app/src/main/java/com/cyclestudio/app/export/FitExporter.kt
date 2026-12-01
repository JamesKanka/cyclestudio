package com.cyclestudio.app.export

import com.cyclestudio.app.data.RideRecord
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * Pure-Kotlin ANT+ FIT binary file encoder.
 * Writes spec-compliant .fit activity files accepted by Strava, Intervals.icu, and Garmin Connect:
 * - File ID (mesg 0)
 * - Event start/stop (mesg 21)
 * - 1 Hz Record messages with timestamp, distance, speed, power, cadence, heart_rate (mesg 20)
 * - Lap (mesg 19), Session (mesg 18), Activity (mesg 34)
 */
object FitExporter {
    private const val FIT_EPOCH_UNIX_SEC = 631065600L

    private val CRC_TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
    )

    fun exportToFile(ride: RideRecord, riderName: String, outDir: File): File {
        outDir.mkdirs()
        val safeRider = riderName.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        val safeTitle = ride.title.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(28)
        val outFile = File(outDir, "${safeRider}_${ride.id}_${safeTitle}.fit")
        outFile.writeBytes(encode(ride))
        return outFile
    }

    fun encode(ride: RideRecord): ByteArray {
        val data = ByteArrayOutputStream()
        val startFitTs = ((ride.startedAt / 1000L) - FIT_EPOCH_UNIX_SEC).coerceAtLeast(1L)
        val endFitTs = startFitTs + ride.durationSec.coerceAtLeast(1)

        // Local 0: file_id (global 0)
        writeDef(data, local = 0, global = 0, fields = listOf(
            Triple(0, 1, 0x00), // type: 4 = activity
            Triple(1, 2, 0x84), // manufacturer: 255 = development
            Triple(2, 2, 0x84), // product
            Triple(3, 4, 0x8C), // serial_number
            Triple(4, 4, 0x86)  // time_created
        ))
        writeDataHeader(data, 0)
        writeU8(data, 4)
        writeU16(data, 255)
        writeU16(data, 2001)
        writeU32(data, 12345678L)
        writeU32(data, startFitTs)

        // Local 1: event (global 21)
        writeDef(data, local = 1, global = 21, fields = listOf(
            Triple(253, 4, 0x86),
            Triple(0, 1, 0x00),
            Triple(1, 1, 0x00),
            Triple(4, 1, 0x02)
        ))
        writeDataHeader(data, 1)
        writeU32(data, startFitTs)
        writeU8(data, 0)
        writeU8(data, 0)
        writeU8(data, 0)

        // Local 2: record (global 20) — includes heart_rate (field 3)
        writeDef(data, local = 2, global = 20, fields = listOf(
            Triple(253, 4, 0x86), // timestamp
            Triple(5, 4, 0x86),   // distance (cm)
            Triple(6, 2, 0x84),   // speed (mm/s)
            Triple(7, 2, 0x84),   // power (watts)
            Triple(4, 1, 0x02),   // cadence (rpm)
            Triple(3, 1, 0x02)    // heart_rate (bpm, 255 = invalid/absent)
        ))

        val samples = if (ride.samples.isNotEmpty()) {
            ride.samples
        } else {
            listOf(
                com.cyclestudio.app.data.TelemetrySample(0, ride.avgWatts, ride.avgCadence, ride.avgResistance, 15f, 0f, ride.avgHr),
                com.cyclestudio.app.data.TelemetrySample(ride.durationSec.coerceAtLeast(1), ride.avgWatts, ride.avgCadence, ride.avgResistance, 15f, ride.distanceMiles, ride.avgHr)
            )
        }

        for (s in samples) {
            writeDataHeader(data, 2)
            writeU32(data, startFitTs + s.elapsedSec)
            val distMetersX100 = (s.distanceMiles * 1609.344 * 100.0).toLong().coerceAtLeast(0L)
            val speedMpsX1000 = (s.speedMph * 0.44704 * 1000.0).roundToInt().coerceIn(0, 65534)
            val powerW = s.watts.roundToInt().coerceIn(0, 65534)
            val cadenceRpm = s.cadence.coerceIn(0, 254)
            val hr = if (s.heartRateBpm in 30..240) s.heartRateBpm else 255
            writeU32(data, distMetersX100)
            writeU16(data, speedMpsX1000)
            writeU16(data, powerW)
            writeU8(data, cadenceRpm)
            writeU8(data, hr)
        }

        // Timer Stop
        writeDataHeader(data, 1)
        writeU32(data, endFitTs)
        writeU8(data, 0)
        writeU8(data, 4)
        writeU8(data, 0)

        val totalTimeX1000 = ride.durationSec.coerceAtLeast(1).toLong() * 1000L
        val totalDistX100 = (ride.distanceMiles * 1609.344 * 100.0).toLong().coerceAtLeast(0L)
        val avgSpeedMpsX1000 = if (ride.durationSec > 0) {
            ((ride.distanceMiles * 1609.344 / ride.durationSec) * 1000.0).roundToInt().coerceIn(0, 65534)
        } else 0
        val avgHrByte = if (ride.avgHr in 30..240) ride.avgHr else 255
        val maxHrByte = if (ride.maxHr in 30..240) ride.maxHr else 255

        // Local 3: lap (global 19)
        writeDef(data, local = 3, global = 19, fields = listOf(
            Triple(253, 4, 0x86),
            Triple(2, 4, 0x86),
            Triple(7, 4, 0x86),
            Triple(8, 4, 0x86),
            Triple(9, 4, 0x86),
            Triple(11, 2, 0x84),
            Triple(13, 2, 0x84),
            Triple(15, 1, 0x02), // avg_heart_rate
            Triple(16, 1, 0x02), // max_heart_rate
            Triple(19, 2, 0x84),
            Triple(20, 2, 0x84),
            Triple(17, 1, 0x02),
            Triple(25, 1, 0x00)
        ))
        writeDataHeader(data, 3)
        writeU32(data, endFitTs)
        writeU32(data, startFitTs)
        writeU32(data, totalTimeX1000)
        writeU32(data, totalTimeX1000)
        writeU32(data, totalDistX100)
        writeU16(data, ride.calories.coerceIn(0, 65534))
        writeU16(data, avgSpeedMpsX1000)
        writeU8(data, avgHrByte)
        writeU8(data, maxHrByte)
        writeU16(data, ride.avgWatts.roundToInt().coerceIn(0, 65534))
        writeU16(data, ride.maxWatts.roundToInt().coerceIn(0, 65534))
        writeU8(data, ride.avgCadence.coerceIn(0, 254))
        writeU8(data, 2)

        // Local 4: session (global 18)
        writeDef(data, local = 4, global = 18, fields = listOf(
            Triple(253, 4, 0x86),
            Triple(2, 4, 0x86),
            Triple(5, 1, 0x00),
            Triple(6, 1, 0x00),
            Triple(7, 4, 0x86),
            Triple(8, 4, 0x86),
            Triple(9, 4, 0x86),
            Triple(11, 2, 0x84),
            Triple(14, 2, 0x84),
            Triple(16, 1, 0x02), // avg_heart_rate
            Triple(17, 1, 0x02), // max_heart_rate
            Triple(20, 2, 0x84),
            Triple(21, 2, 0x84),
            Triple(18, 1, 0x02),
            Triple(26, 2, 0x84)
        ))
        writeDataHeader(data, 4)
        writeU32(data, endFitTs)
        writeU32(data, startFitTs)
        writeU8(data, 2)
        writeU8(data, 6)
        writeU32(data, totalTimeX1000)
        writeU32(data, totalTimeX1000)
        writeU32(data, totalDistX100)
        writeU16(data, ride.calories.coerceIn(0, 65534))
        writeU16(data, avgSpeedMpsX1000)
        writeU8(data, avgHrByte)
        writeU8(data, maxHrByte)
        writeU16(data, ride.avgWatts.roundToInt().coerceIn(0, 65534))
        writeU16(data, ride.maxWatts.roundToInt().coerceIn(0, 65534))
        writeU8(data, ride.avgCadence.coerceIn(0, 254))
        writeU16(data, 1)

        // Local 5: activity (global 34)
        writeDef(data, local = 5, global = 34, fields = listOf(
            Triple(253, 4, 0x86),
            Triple(0, 4, 0x86),
            Triple(1, 2, 0x84),
            Triple(2, 1, 0x00),
            Triple(3, 1, 0x00),
            Triple(4, 1, 0x00)
        ))
        writeDataHeader(data, 5)
        writeU32(data, endFitTs)
        writeU32(data, totalTimeX1000)
        writeU16(data, 1)
        writeU8(data, 0)
        writeU8(data, 26)
        writeU8(data, 1)

        val payload = data.toByteArray()

        val header = ByteArrayOutputStream(14)
        header.write(14)
        header.write(0x20)
        writeU16(header, 2140)
        writeU32(header, payload.size.toLong())
        header.write(".FIT".toByteArray(Charsets.US_ASCII))
        writeU16(header, crc16(header.toByteArray()))

        val headerBytes = header.toByteArray()
        val fileCrc = crc16(payload, initial = crc16(headerBytes))

        val full = ByteArrayOutputStream(headerBytes.size + payload.size + 2)
        full.write(headerBytes)
        full.write(payload)
        writeU16(full, fileCrc)
        return full.toByteArray()
    }

    private fun writeDef(out: ByteArrayOutputStream, local: Int, global: Int, fields: List<Triple<Int, Int, Int>>) {
        out.write(0x40 or (local and 0x0F))
        out.write(0)
        out.write(0)
        writeU16(out, global)
        out.write(fields.size)
        for ((fieldNum, size, baseType) in fields) {
            out.write(fieldNum)
            out.write(size)
            out.write(baseType)
        }
    }

    private fun writeDataHeader(out: ByteArrayOutputStream, local: Int) { out.write(local and 0x0F) }
    private fun writeU8(out: ByteArrayOutputStream, v: Int) { out.write(v and 0xFF) }
    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
    private fun writeU32(out: ByteArrayOutputStream, v: Long) {
        out.write((v and 0xFF).toInt())
        out.write(((v ushr 8) and 0xFF).toInt())
        out.write(((v ushr 16) and 0xFF).toInt())
        out.write(((v ushr 24) and 0xFF).toInt())
    }

    private fun crc16(bytes: ByteArray, initial: Int = 0): Int {
        var crc = initial
        for (b in bytes) {
            val ub = b.toInt() and 0xFF
            var tmp = CRC_TABLE[crc and 0x0F]
            crc = (crc ushr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[ub and 0x0F]
            tmp = CRC_TABLE[crc and 0x0F]
            crc = (crc ushr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[(ub ushr 4) and 0x0F]
        }
        return crc and 0xFFFF
    }
}
