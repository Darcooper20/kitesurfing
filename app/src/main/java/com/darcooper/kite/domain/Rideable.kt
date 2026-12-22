package com.darcooper.kite.domain

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Settings
import kotlin.math.abs
import kotlin.math.roundToInt

/** The wind you can ride, and what it rests on. */
data class RideRange(val lowKn: Double, val highKn: Double, val learned: Boolean)

/**
 * The wind you can ride. Once a kite has a fitted range (enough sessions across enough wind to
 * draw a line through) it is the span of the kites' ranges. Until then it is the range from
 * Settings, stretched to take in any wind a session has shown to work: one good session at
 * 18 kn says the kite works at 18 kn, not that it works at 18 kn only.
 */
fun rideRange(kites: List<Kite>, sessions: List<Session>, settings: Settings): RideRange {
    val ranges = kites.map { learnRange(it.id, sessions) }.filter { it.lowKn != null && it.highKn != null }
    val fromSettings = RideRange(settings.minKn.toDouble(), settings.maxKn.toDouble(), false)
    if (ranges.isEmpty()) return fromSettings
    val low = ranges.minOf { it.lowKn!! }
    val high = ranges.maxOf { it.highKn!! }
    if (ranges.none { it.method == KiteRange.Method.FIT }) return RideRange(minOf(fromSettings.lowKn, low), maxOf(fromSettings.highKn, high), false)
    return RideRange(low, high, true)
}

fun isThunder(code: Int?): Boolean = code != null && code >= 95

/** Showers: short bursts that often arrive with a squall, so stronger gusts and a wind shift. */
fun isShowers(code: Int?): Boolean = code != null && code in 80..82

/** Any rain or drizzle short of a thunderstorm. */
fun isWet(code: Int?): Boolean = code != null && (code in 51..67 || code in 80..82)

/** Points an hour loses for rain: showers most, because of the squalls they bring. */
fun rainPenalty(code: Int?): Int = when {
    isShowers(code) -> 15
    code != null && code in 61..67 -> 10
    code != null && code in 51..57 -> 5
    else -> 0
}

/** Short text for the WMO weather codes that matter on the water, or null. */
fun weatherWarning(code: Int?): String? = when {
    code == null -> null
    code >= 95 -> "Thunderstorm"
    code in 80..82 || code in 61..67 -> "Rain"
    code in 51..57 -> "Drizzle"
    code in 71..77 || code in 85..86 -> "Snow"
    code in 45..48 -> "Fog"
    else -> null
}

/**
 * How good one hour is, 0 to 100. Zero means do not go: wind outside the range, from a direction
 * that does not work at the spot (off its own list, [dirMask], or with no list blowing out to
 * sea), dark, or a thunderstorm. Inside the range the score peaks in the middle and loses
 * points for gusty wind and for rain (most for showers). With neither a list nor a beach
 * direction the wind direction cannot be judged and is not penalised.
 */
fun hourScore(
    speedKn: Double?, gustKn: Double?, dirDeg: Double?, seaBearing: Int?,
    isDay: Int?, weatherCode: Int?, range: RideRange, dirMask: Int? = null,
): Int {
    if (speedKn == null) return 0
    if (isDay == 0 || isThunder(weatherCode)) return 0
    if (speedKn < range.lowKn || speedKn > range.highKn) return 0
    if (directionWorks(dirDeg, seaBearing, dirMask) == false) return 0
    val mid = (range.lowKn + range.highKn) / 2
    val half = ((range.highKn - range.lowKn) / 2).coerceAtLeast(1.0)
    var score = 100 - 40 * abs(speedKn - mid) / half
    if (gustKn != null && speedKn > 0) {
        val factor = gustKn / speedKn
        if (factor > 1.3) score -= ((factor - 1.3) * 100).coerceAtMost(30.0)
    }
    if (dirDeg != null && seaBearing != null) {
        // Cross-shore and cross-onshore are the easy directions; dead onshore is workable.
        if (shoreRating(dirDeg, seaBearing) == ShoreRating.ONSHORE) score -= 10
    }
    score -= rainPenalty(weatherCode)
    return score.roundToInt().coerceIn(1, 100)
}

/** A run of consecutive rideable hours. Indexes are into the hourly series. */
data class RideWindow(
    val start: Int, val end: Int, val avgKn: Double, val avgDir: Double?, val score: Int,
    /** Hours of the window with rain or drizzle forecast, and how many of those are showers. */
    val wetHours: Int = 0, val showerHours: Int = 0,
    /** Hours between the window and the nearest forecast thunderstorm, when one is within [STORM_NEAR_H]. Negative: before it starts. */
    val stormOffsetH: Int? = null,
) {
    /** "thunderstorm 1 h after" or "thunderstorm 2 h before". A storm forecast an hour or two out can easily arrive early. */
    val stormNote: String? get() = stormOffsetH?.let { "thunderstorm ${kotlin.math.abs(it)} h ${if (it < 0) "before" else "after"}" }

    val hours: Int get() = end - start + 1

    /** "showers 2 of 4 h", "rain 1 of 3 h", or null for a dry window. */
    val rainNote: String? get() = when {
        wetHours == 0 -> null
        showerHours > 0 -> "showers $wetHours of $hours h"
        else -> "rain $wetHours of $hours h"
    }
}

fun rideWindows(
    speedKn: List<Double?>, gustKn: List<Double?>, dirDeg: List<Double?>, isDay: List<Int?>, weatherCode: List<Int?>,
    seaBearing: Int?, range: RideRange, from: Int, until: Int = speedKn.size, minHours: Int = 2,
    /** With both set, hours whose sea level is known and below [minLevelM] are not rideable. */
    levelM: List<Double?> = emptyList(), minLevelM: Double? = null,
    dirMask: Int? = null,
): List<RideWindow> {
    val out = ArrayList<RideWindow>()
    var i = from.coerceAtLeast(0)
    val last = minOf(until, speedKn.size)
    while (i < last) {
        var j = i
        val scores = ArrayList<Int>()
        while (j < last) {
            val s = hourScore(speedKn[j], gustKn.getOrNull(j), dirDeg.getOrNull(j), seaBearing, isDay.getOrNull(j), weatherCode.getOrNull(j), range, dirMask)
            val lvl = levelM.getOrNull(j)
            if (s == 0 || (minLevelM != null && lvl != null && lvl < minLevelM)) break
            scores += s
            j++
        }
        if (scores.size >= minHours) {
            val dirs = (i until j).mapNotNull { dirDeg.getOrNull(it) }
            out += RideWindow(i, j - 1, (i until j).mapNotNull { speedKn[it] }.average(), meanDirection(dirs), scores.average().roundToInt(),
                wetHours = (i until j).count { isWet(weatherCode.getOrNull(it)) }, showerHours = (i until j).count { isShowers(weatherCode.getOrNull(it)) },
                stormOffsetH = stormNear(weatherCode, i, j - 1))
        }
        i = if (j == i) i + 1 else j
    }
    return out
}

const val STORM_NEAR_H = 3

/** Hours from the window [start]..[end] to the nearest thunderstorm hour within [STORM_NEAR_H], or null. */
fun stormNear(weatherCode: List<Int?>, start: Int, end: Int): Int? {
    for (d in 1..STORM_NEAR_H) {
        if (isThunder(weatherCode.getOrNull(end + d))) return d
        if (isThunder(weatherCode.getOrNull(start - d))) return -d
    }
    return null
}

/** Circular mean of compass directions, or null for none. */
fun meanDirection(dirs: List<Double>): Double? {
    if (dirs.isEmpty()) return null
    val e = dirs.sumOf { kotlin.math.sin(Math.toRadians(it)) }
    val n = dirs.sumOf { kotlin.math.cos(Math.toRadians(it)) }
    return (Math.toDegrees(kotlin.math.atan2(e, n)) + 360) % 360
}

/**
 * Rank value for a spot: the window's score less a penalty for the drive, 1 point per 5 km
 * up to 30. A long window earns up to 10 extra. This weighting is a judgement call.
 */
fun goScore(window: RideWindow, distanceKm: Double?): Int {
    val travel = ((distanceKm ?: 0.0) / 5).coerceAtMost(30.0)
    val length = ((window.hours - 2) * 2.5).coerceIn(0.0, 10.0)
    return (window.score - travel + length).roundToInt().coerceIn(0, 100)
}

/**
 * A rough wetsuit guide from water temperature. Thresholds follow common surf shop charts;
 * wind chill, session length and your own tolerance move them by a few degrees.
 */
fun wetsuitFor(waterC: Double?): String? = when {
    waterC == null -> null
    waterC >= 24 -> "Boardshorts or a rash vest"
    waterC >= 21 -> "Shorty or 2 mm top"
    waterC >= 18 -> "3/2 mm full suit"
    waterC >= 14 -> "4/3 mm full suit"
    waterC >= 10 -> "5/4 mm suit, boots"
    else -> "6/5 mm suit, boots, gloves, hood"
}

/**
 * Degrees to take off the water temperature before reading the wetsuit chart, because a kiter
 * spends most of the session in the wind. Applies when the air is colder than the water and
 * the wind is at least 15 kn: half the gap, up to 3 degrees. This rule is a judgement call,
 * not a published standard.
 */
fun windChillStep(waterC: Double?, airC: Double?, windKn: Double?): Double =
    if (waterC == null || airC == null || windKn == null || windKn < 15 || airC >= waterC) 0.0
    else ((waterC - airC) / 2).coerceAtMost(3.0)

fun knTo(kn: Double, unit: String): Double = when (unit) {
    "km/h" -> kn * 1.852
    "m/s" -> kn * 0.514444
    "mph" -> kn * 1.150779
    else -> kn
}

fun celsiusTo(c: Double, unit: String): Double = if (unit == "F") c * 9 / 5 + 32 else c

val SPEED_UNITS = listOf("kn", "km/h", "m/s", "mph")

/**
 * Rain totals for [days] days starting at [fromDay] ("2026-12-06"), as (label, millimetres).
 * Labels are Today, Tomorrow, then the weekday. Days with no amounts at all are left out.
 */
fun dailyRain(times: List<String>, rainMm: List<Double?>, fromDay: String, days: Int): List<Pair<String, Double>> {
    val start = runCatching { java.time.LocalDate.parse(fromDay) }.getOrNull() ?: return emptyList()
    return (0 until days).mapNotNull { n ->
        val day = start.plusDays(n.toLong())
        val key = day.toString()
        val v = times.indices.filter { times[it].startsWith(key) }.mapNotNull { rainMm.getOrNull(it) }
        if (v.isEmpty()) return@mapNotNull null
        val label = when (n) { 0 -> "Today"; 1 -> "Tomorrow"; else -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) }
        label to v.sum()
    }
}

enum class RideState { NOW, LATER, NONE }

/** The answer to "can I ride here?": one line, and the reason or the plan under it. */
data class RideAnswer(val state: RideState, val headline: String, val detail: String)

private fun kn(v: Double, unit: String) = knTo(v, unit).roundToInt()

/**
 * Why an hour is not rideable, in a few words, or null when it is. The same rules as
 * [hourScore] and the tide limit; an unknown sea level does not rule an hour out.
 */
fun whyNotNow(
    speedKn: Double?, dirDeg: Double?, seaBearing: Int?, isDay: Int?, weatherCode: Int?, range: RideRange, dirMask: Int?,
    levelM: Double?, minLevelM: Double?, unit: String,
): String? {
    if (isDay == 0) return "It is dark."
    if (isThunder(weatherCode)) return "Thunderstorm forecast now."
    if (speedKn == null) return "No forecast for this hour."
    val yours = "your ${kn(range.lowKn, unit)} to ${kn(range.highKn, unit)} $unit"
    if (speedKn < range.lowKn) return "Now ${kn(speedKn, unit)} $unit, under $yours."
    if (speedKn > range.highKn) return "Now ${kn(speedKn, unit)} $unit, over $yours."
    val now = "Now ${kn(speedKn, unit)} $unit" + (dirDeg?.let { " " + compass(it) } ?: "")
    if (directionWorks(dirDeg, seaBearing, dirMask) == false) {
        return now + if (dirMask != null && dirMask and ALL_SECTORS != 0) ", not a direction that works here." else ", but it blows out to sea."
    }
    if (minLevelM != null && levelM != null && levelM < minLevelM) return "$now, but the tide is under this spot's limit."
    return null
}

/**
 * The short answer for the top of a spot's page. [windows] are the rideable windows from the
 * hour [now] on, from [rideWindows] with the same inputs. [kiteFor] names the kite for a wind.
 */
fun rideAnswer(
    times: List<String>, now: Int, windows: List<RideWindow>, speedKn: List<Double?>, dirDeg: List<Double?>,
    isDay: List<Int?>, weatherCode: List<Int?>, seaBearing: Int?, dirMask: Int?, range: RideRange,
    levelM: List<Double?>, minLevelM: Double?, kiteFor: (Double) -> String?, unit: String, minHours: Int = 2,
): RideAnswer {
    fun clock(i: Int) = "%02d:00".format(i % 24)
    val why = whyNotNow(speedKn.getOrNull(now), dirDeg.getOrNull(now), seaBearing, isDay.getOrNull(now), weatherCode.getOrNull(now), range, dirMask,
        levelM.getOrNull(now), minLevelM, unit)
    val w = windows.firstOrNull()
    if (w == null) {
        val best = (now until speedKn.size).filter { isDay.getOrNull(it) != 0 && speedKn[it] != null }.maxByOrNull { speedKn[it]!! }
        val detail = when {
            best != null && speedKn[best]!! < range.lowKn ->
                "The strongest daylight hour is ${kn(speedKn[best]!!, unit)} $unit, ${dayLabel(times[best])} at ${clock(hourOf(times[best]))}, " +
                    "under your ${kn(range.lowKn, unit)} to ${kn(range.highKn, unit)} $unit."
            why == null || isDay.getOrNull(now) == 0 -> "There is enough wind at times, but never $minHours good hours in a row."
            else -> why
        }
        return RideAnswer(RideState.NONE, "Nothing rideable in the next ${((times.size - now) / 24.0).roundToInt()} days", detail)
    }
    val wind = "${kn(w.avgKn, unit)} $unit" + (w.avgDir?.let { " " + compass(it) } ?: "") +
        listOfNotNull(w.rainNote, w.stormNote).joinToString("") { ", $it" } + "."
    val kite = kiteFor(w.avgKn)?.let { " Take the $it." } ?: ""
    // A green light on a beach whose direction is unknown could be an offshore wind.
    val unknown = if (seaBearing == null && (dirMask == null || dirMask and ALL_SECTORS == 0)) " Beach direction not set: check it does not blow out to sea." else ""
    val until = clock(hourOf(times[w.end]) + 1)
    val tide = if (minLevelM != null && levelM.getOrNull(w.start) == null) " Tide not checked: no sea level for that time." else ""
    if (w.start == now) return RideAnswer(RideState.NOW, "Rideable now, until $until", "About $wind$kite$unknown$tide")
    val today = java.time.LocalDate.parse(times[now].take(10))
    val day = when (times[w.start].take(10)) {
        today.toString() -> "today"
        today.plusDays(1).toString() -> "tomorrow"
        else -> dayLabel(times[w.start])
    }
    return RideAnswer(RideState.LATER, "Not now. Next: $day, ${clock(hourOf(times[w.start]))} to $until",
        "${why ?: "Under $minHours h of it left today."} Then about $wind$kite$unknown$tide")
}

/** Looks 12 hours ahead for a thunderstorm. The line to show, and whether it is for today. */
fun stormAhead(times: List<String>, weatherCode: List<Int?>, now: Int): Pair<String, Boolean>? {
    val at = (now..now + 12).firstOrNull { isThunder(weatherCode.getOrNull(it)) && it in times.indices } ?: return null
    val clock = "%02d:00".format(hourOf(times[at]))
    return when {
        at == now -> "Thunderstorm forecast now. Stay off the water." to true
        at - now <= 2 -> "Thunderstorm forecast around $clock. Stay off the water." to true
        times[at].take(10) == times[now].take(10) -> "Thunderstorm forecast today around $clock. Be off the water well before." to true
        else -> "Thunderstorm forecast tomorrow around $clock." to false
    }
}
