package com.cyclestudio.app.workout

import com.cyclestudio.app.data.Workout
import com.cyclestudio.app.data.WorkoutCue
import com.cyclestudio.app.data.WorkoutSegment
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import kotlin.math.roundToInt

object WorkoutParser {

    fun loadCustomWorkouts(dir: File): List<Workout> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && (it.extension.equals("zwo", true) || it.extension.equals("mrc", true) || it.extension.equals("erg", true)) }
            ?.sortedBy { it.name.lowercase() }
            ?.mapNotNull { file ->
                runCatching {
                    val content = file.readText()
                    when (file.extension.lowercase()) {
                        "zwo" -> parseZwo(content, file.nameWithoutExtension, isCustom = true)
                        "mrc", "erg" -> parseMrc(content, file.nameWithoutExtension, isCustom = true)
                        else -> null
                    }
                }.getOrNull()
            } ?: emptyList()
    }

    fun parseZwo(xml: String, fallbackName: String = "Imported Workout", isCustom: Boolean = true): Workout {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var name = fallbackName
        var author = "Imported .zwo"
        var description = ""
        var category = "Custom"
        val segments = mutableListOf<WorkoutSegment>()

        var currentTag: String? = null
        var inWorkoutBlock = false
        var currentSegmentIndex = -1
        val currentCues = mutableListOf<WorkoutCue>()

        fun flushCues() {
            if (currentSegmentIndex >= 0 && currentSegmentIndex < segments.size && currentCues.isNotEmpty()) {
                val seg = segments[currentSegmentIndex]
                segments[currentSegmentIndex] = seg.copy(cues = currentCues.sortedBy { it.offsetSec })
            }
            currentCues.clear()
        }

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name
                    currentTag = tag
                    when (tag.lowercase()) {
                        "workout" -> inWorkoutBlock = true
                        "tag" -> {
                            val tagName = parser.getAttributeValue(null, "name")
                            if (!tagName.isNullOrBlank() && category == "Custom") category = tagName
                        }
                        "textevent" -> {
                            val off = parser.getAttributeValue(null, "timeoffset")?.toFloatOrNull()?.roundToInt() ?: 0
                            val msg = parser.getAttributeValue(null, "message") ?: ""
                            if (msg.isNotBlank()) currentCues.add(WorkoutCue(off, msg))
                        }
                        "warmup", "cooldown", "ramp" -> if (inWorkoutBlock) {
                            flushCues()
                            val dur = attrInt(parser, "Duration", 180)
                            val pLow = attrFloat(parser, "PowerLow", if (tag.equals("Cooldown", true)) 0.65f else 0.45f)
                            val pHigh = attrFloat(parser, "PowerHigh", if (tag.equals("Cooldown", true)) 0.40f else 0.75f)
                            val cad = attrIntOrNull(parser, "Cadence")
                            segments.add(
                                WorkoutSegment(
                                    durationSec = dur,
                                    startFtpRatio = pLow,
                                    endFtpRatio = pHigh,
                                    targetCadence = cad,
                                    label = tag.replaceFirstChar { it.uppercase() }
                                )
                            )
                            currentSegmentIndex = segments.lastIndex
                        }
                        "steadystate" -> if (inWorkoutBlock) {
                            flushCues()
                            val dur = attrInt(parser, "Duration", 180)
                            val pwr = attrFloat(parser, "Power", 0.75f)
                            val cad = attrIntOrNull(parser, "Cadence")
                            segments.add(
                                WorkoutSegment(
                                    durationSec = dur,
                                    startFtpRatio = pwr,
                                    endFtpRatio = pwr,
                                    targetCadence = cad,
                                    label = "Steady ${(pwr * 100).roundToInt()}%"
                                )
                            )
                            currentSegmentIndex = segments.lastIndex
                        }
                        "freeride" -> if (inWorkoutBlock) {
                            flushCues()
                            val dur = attrInt(parser, "Duration", 180)
                            val cad = attrIntOrNull(parser, "Cadence")
                            segments.add(
                                WorkoutSegment(
                                    durationSec = dur,
                                    startFtpRatio = 0.65f,
                                    endFtpRatio = 0.65f,
                                    targetCadence = cad,
                                    label = "Free Ride"
                                )
                            )
                            currentSegmentIndex = segments.lastIndex
                        }
                        "intervalst" -> if (inWorkoutBlock) {
                            flushCues()
                            val repeat = attrInt(parser, "Repeat", 4).coerceAtLeast(1)
                            val onDur = attrInt(parser, "OnDuration", 60)
                            val offDur = attrInt(parser, "OffDuration", 60)
                            val onPwr = attrFloat(parser, "OnPower", 1.10f)
                            val offPwr = attrFloat(parser, "OffPower", 0.55f)
                            val onCad = attrIntOrNull(parser, "Cadence")
                            val offCad = attrIntOrNull(parser, "CadenceResting")
                            for (i in 1..repeat) {
                                segments.add(
                                    WorkoutSegment(
                                        durationSec = onDur,
                                        startFtpRatio = onPwr,
                                        endFtpRatio = onPwr,
                                        targetCadence = onCad,
                                        label = "Interval $i/$repeat ON"
                                    )
                                )
                                if (offDur > 0) {
                                    segments.add(
                                        WorkoutSegment(
                                            durationSec = offDur,
                                            startFtpRatio = offPwr,
                                            endFtpRatio = offPwr,
                                            targetCadence = offCad,
                                            label = "Recovery $i/$repeat"
                                        )
                                    )
                                }
                            }
                            currentSegmentIndex = segments.lastIndex
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty() && !inWorkoutBlock) {
                        when (currentTag?.lowercase()) {
                            "name" -> name = text
                            "author" -> author = text
                            "description" -> description = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("workout", true)) {
                        flushCues()
                        inWorkoutBlock = false
                    }
                    currentTag = null
                }
            }
            eventType = parser.next()
        }

        val safeSegments = if (segments.isEmpty()) {
            listOf(WorkoutSegment(1200, 0.70f, 0.70f, 85, "Steady Ride"))
        } else {
            segments
        }

        val id = (if (isCustom) "custom_" else "builtin_") + name.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        return Workout(
            id = id,
            name = name,
            category = category,
            author = author,
            description = description,
            segments = safeSegments,
            isCustomImport = isCustom
        )
    }

    fun parseMrc(text: String, fallbackName: String = "Imported MRC", isCustom: Boolean = true): Workout {
        var name = fallbackName
        var description = ""
        var inCourseData = false
        val points = mutableListOf<Pair<Float, Float>>() // minutes to %FTP (0..200)

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.equals("[COURSE DATA]", true) -> inCourseData = true
                line.equals("[END COURSE DATA]", true) -> inCourseData = false
                !inCourseData && line.startsWith("FILE NAME", true) -> {
                    name = line.substringAfter("=", fallbackName).trim().substringBeforeLast(".")
                }
                !inCourseData && line.startsWith("DESCRIPTION", true) -> {
                    description = line.substringAfter("=", "").trim()
                }
                inCourseData -> {
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 2) {
                        val min = parts[0].toFloatOrNull()
                        val pct = parts[1].toFloatOrNull()
                        if (min != null && pct != null) {
                            points.add(min to (pct / 100f))
                        }
                    }
                }
            }
        }

        val segments = mutableListOf<WorkoutSegment>()
        for (i in 0 until points.size - 1) {
            val (t1, p1) = points[i]
            val (t2, p2) = points[i + 1]
            val durSec = ((t2 - t1) * 60f).roundToInt()
            if (durSec > 0) {
                segments.add(
                    WorkoutSegment(
                        durationSec = durSec,
                        startFtpRatio = p1.coerceIn(0.2f, 2.5f),
                        endFtpRatio = p2.coerceIn(0.2f, 2.5f),
                        label = "Block ${segments.size + 1}"
                    )
                )
            }
        }

        val safeSegments = if (segments.isEmpty()) {
            listOf(WorkoutSegment(1200, 0.70f, 0.70f, 85, "Steady Ride"))
        } else {
            segments
        }

        val id = (if (isCustom) "custom_" else "builtin_") + name.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        return Workout(
            id = id,
            name = name,
            category = "Custom",
            author = "Imported .mrc",
            description = description,
            segments = safeSegments,
            isCustomImport = isCustom
        )
    }

    private fun attrInt(p: XmlPullParser, name: String, default: Int): Int {
        return p.getAttributeValue(null, name)?.toFloatOrNull()?.roundToInt() ?: default
    }

    private fun attrIntOrNull(p: XmlPullParser, name: String): Int? {
        return p.getAttributeValue(null, name)?.toFloatOrNull()?.roundToInt()
    }

    private fun attrFloat(p: XmlPullParser, name: String, default: Float): Float {
        return p.getAttributeValue(null, name)?.toFloatOrNull() ?: default
    }
}
