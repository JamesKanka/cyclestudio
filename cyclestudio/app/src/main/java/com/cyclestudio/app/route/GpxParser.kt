package com.cyclestudio.app.route

import com.cyclestudio.app.data.GpxPoint
import com.cyclestudio.app.data.GpxRoute
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object GpxParser {

    fun loadCustomRoutes(dir: File): List<GpxRoute> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("gpx", true) }
            ?.sortedBy { it.name.lowercase() }
            ?.mapNotNull { file ->
                runCatching { parseGpx(file.readText(), file.nameWithoutExtension) }.getOrNull()
            } ?: emptyList()
    }

    fun parseGpx(xml: String, fallbackName: String = "Imported GPX"): GpxRoute {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var name = fallbackName
        var currentTag: String? = null
        var inTrkPt = false
        var lat = 0.0
        var lon = 0.0
        var ele = 0.0

        val rawPoints = mutableListOf<Triple<Double, Double, Double>>() // lat, lon, ele

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.lowercase()
                    currentTag = tag
                    if (tag == "trkpt" || tag == "rtept") {
                        inTrkPt = true
                        lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                        lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                        ele = 0.0
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        if (inTrkPt && currentTag == "ele") {
                            ele = text.toDoubleOrNull() ?: ele
                        } else if (!inTrkPt && currentTag == "name" && name == fallbackName) {
                            name = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name.lowercase()
                    if (tag == "trkpt" || tag == "rtept") {
                        rawPoints.add(Triple(lat, lon, ele))
                        inTrkPt = false
                    }
                    currentTag = null
                }
            }
            eventType = parser.next()
        }

        if (rawPoints.size < 2) {
            return builtInRoutes.first()
        }

        // Convert lat/lon/ele to cumulative distance & smoothed gradient
        val dists = FloatArray(rawPoints.size)
        val eles = FloatArray(rawPoints.size)
        eles[0] = rawPoints[0].third.toFloat()
        var totalDist = 0.0
        for (i in 1 until rawPoints.size) {
            val d = haversineMeters(rawPoints[i - 1].first, rawPoints[i - 1].second, rawPoints[i].first, rawPoints[i].second)
            totalDist += d
            dists[i] = totalDist.toFloat()
            eles[i] = rawPoints[i].third.toFloat()
        }

        // Resample to ~200 evenly spaced points for smooth rendering & stable gradient
        val sampleCount = 200.coerceAtMost(rawPoints.size).coerceAtLeast(40)
        val maxDist = dists.last().coerceAtLeast(100f)
        val sampled = mutableListOf<GpxPoint>()
        var rawIdx = 0
        val sampledEles = FloatArray(sampleCount)
        val sampledDists = FloatArray(sampleCount)

        for (s in 0 until sampleCount) {
            val targetD = maxDist * (s.toFloat() / (sampleCount - 1).toFloat())
            while (rawIdx < rawPoints.size - 2 && dists[rawIdx + 1] < targetD) rawIdx++
            val span = (dists[rawIdx + 1] - dists[rawIdx]).coerceAtLeast(0.01f)
            val t = ((targetD - dists[rawIdx]) / span).coerceIn(0f, 1f)
            sampledDists[s] = targetD
            sampledEles[s] = eles[rawIdx] + (eles[rawIdx + 1] - eles[rawIdx]) * t
        }

        for (s in 0 until sampleCount) {
            val prev = (s - 1).coerceAtLeast(0)
            val next = (s + 1).coerceAtMost(sampleCount - 1)
            val dd = (sampledDists[next] - sampledDists[prev]).coerceAtLeast(1f)
            val de = sampledEles[next] - sampledEles[prev]
            val grade = ((de / dd) * 100f).coerceIn(-15f, 22f)
            sampled.add(GpxPoint(sampledDists[s], sampledEles[s], grade))
        }

        val id = "gpx_" + name.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        return GpxRoute(
            id = id,
            name = name,
            region = "Imported GPX",
            description = "Custom imported GPX route.",
            points = sampled,
            isCustomImport = true
        )
    }

    /**
     * Physics solver: given rider output in Watts, rider weight (kg), and road grade (%),
     * computes realistic cycling speed in meters/sec using gravity + rolling + aero drag.
     */
    fun solveSpeedMps(watts: Float, riderWeightKg: Float, gradePercent: Float): Float {
        if (watts < 1f) return 0f
        val massKg = riderWeightKg.coerceIn(40f, 180f) + 9.0 // rider + bike
        val g = 9.8067
        val crr = 0.0045
        val cda = 0.36
        val rho = 1.225
        val grade = (gradePercent / 100.0).coerceIn(-0.12, 0.22)

        // Binary search v in [0.2 .. 22 m/s] where P(v) = v * (F_grav + F_roll + F_aero)
        var lo = 0.2
        var hi = 22.0
        for (i in 0 until 18) {
            val v = (lo + hi) * 0.5
            val fGravRoll = massKg * g * (grade + crr)
            val fAero = 0.5 * rho * cda * v * v
            val pRequired = v * (fGravRoll + fAero).coerceAtLeast(2.0)
            if (pRequired < watts) lo = v else hi = v
        }
        return ((lo + hi) * 0.5).toFloat()
    }

    /** Maps road gradient (%) to a natural Peloton resistance knob recommendation (25..78). */
    fun recommendedPelotonResistance(gradePercent: Float): Int {
        return (36f + gradePercent * 3.1f).roundToInt().coerceIn(22, 80)
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    private fun buildProfileRoute(
        id: String,
        name: String,
        region: String,
        description: String,
        totalKm: Float,
        startEleM: Float,
        gradeSegments: List<Pair<Float, Float>> // fraction of route (0..1) to grade %
    ): GpxRoute {
        val steps = 160
        val totalM = totalKm * 1000f
        val stepM = totalM / (steps - 1)
        val points = mutableListOf<GpxPoint>()
        var ele = startEleM
        for (i in 0 until steps) {
            val frac = i.toFloat() / (steps - 1)
            val grade = gradeSegments.firstOrNull { frac <= it.first }?.second ?: gradeSegments.last().second
            if (i > 0) {
                ele += stepM * (grade / 100f)
            }
            points.add(GpxPoint(i * stepM, ele, grade))
        }
        return GpxRoute(id, name, region, description, points)
    }

    val builtInRoutes: List<GpxRoute> = listOf(
        buildProfileRoute(
            id = "route_alpe_dhuez",
            name = "Alpe d'Huez (21 Hairpins)",
            region = "French Alps",
            description = "Iconic 13.8 km Tour de France climb averaging 8.1% with steep lower ramps.",
            totalKm = 13.8f,
            startEleM = 740f,
            gradeSegments = listOf(
                0.12f to 10.2f,
                0.28f to 8.4f,
                0.45f to 9.1f,
                0.62f to 7.8f,
                0.78f to 9.4f,
                0.92f to 6.8f,
                1.00f to 5.2f
            )
        ),
        buildProfileRoute(
            id = "route_sa_calobra",
            name = "Sa Calobra",
            region = "Mallorca, Spain",
            description = "9.5 km sea-to-summit masterpiece through twisting limestone switchbacks.",
            totalKm = 9.5f,
            startEleM = 15f,
            gradeSegments = listOf(
                0.15f to 6.0f,
                0.35f to 7.2f,
                0.55f to 7.8f,
                0.75f to 6.5f,
                0.90f to 8.9f,
                1.00f to 9.8f
            )
        ),
        buildProfileRoute(
            id = "route_hawk_hill",
            name = "Hawk Hill (Golden Gate)",
            region = "Marin Headlands, CA",
            description = "Punchy 3.5 km climb overlooking San Francisco with a steep final pitch.",
            totalKm = 3.5f,
            startEleM = 75f,
            gradeSegments = listOf(
                0.25f to 6.2f,
                0.55f to 7.4f,
                0.78f to 5.8f,
                1.00f to 10.5f
            )
        ),
        buildProfileRoute(
            id = "route_central_park",
            name = "Central Park Full Loop",
            region = "New York City, NY",
            description = "Fast 9.8 km rolling park loop featuring Harlem Hill and Cat Hill.",
            totalKm = 9.8f,
            startEleM = 25f,
            gradeSegments = listOf(
                0.15f to 1.5f,
                0.28f to 4.2f,
                0.42f to -2.0f,
                0.58f to 0.8f,
                0.70f to 5.8f,
                0.82f to -3.2f,
                0.92f to 2.8f,
                1.00f to 0.5f
            )
        ),
        buildProfileRoute(
            id = "route_tuscany_rollers",
            name = "Strade Bianche Rollers",
            region = "Tuscany, Italy",
            description = "12 km of rhythmic Italian hills—great for cadence & tempo intervals.",
            totalKm = 12.0f,
            startEleM = 220f,
            gradeSegments = listOf(
                0.14f to 4.5f,
                0.26f to -2.5f,
                0.40f to 6.2f,
                0.52f to -3.0f,
                0.68f to 5.0f,
                0.80f to -1.8f,
                0.92f to 7.8f,
                1.00f to -1.0f
            )
        ),
        buildProfileRoute(
            id = "route_mont_ventoux",
            name = "Mont Ventoux (Chalet Reynard)",
            region = "Provence, France",
            description = "The Giant of Provence: 15.6 km through the forest to the lunar summit.",
            totalKm = 15.6f,
            startEleM = 620f,
            gradeSegments = listOf(
                0.18f to 8.8f,
                0.40f to 9.6f,
                0.60f to 8.4f,
                0.75f to 6.9f,
                0.90f to 8.2f,
                1.00f to 10.4f
            )
        )
    )
}
