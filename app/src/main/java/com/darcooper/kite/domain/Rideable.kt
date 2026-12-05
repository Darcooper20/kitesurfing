package com.darcooper.kite.domain

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Settings
import kotlin.math.abs
import kotlin.math.roundToInt

/** The wind you can ride, and what it rests on. */
data class RideRange(val lowKn: Double, val highKn: Double, val learned: Boolean)

/**
 * The span covered by the kites with a learned range, or the range from settings when no
 * kite has one yet.
 */
fun rideRange(kites: List<Kite>, sessions: List<Session>, settings: Settings): RideRange {
    val ranges = kites.map { learnRange(it.id, sessions) }.filter { it.lowKn != null && it.highKn != null }
    if (ranges.isEmpty()) return RideRange(settings.minKn.toDouble(), settings.maxKn.toDouble(), false)
    return RideRange(ranges.minOf { it.lowKn!! }, ranges.maxOf { it.highKn!! }, true)
}

fun isThunder(code: Int?): Boolean = code != null && code >= 95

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
 * How good one hour is, 0 to 100. Zero means do not go: wind outside the range, blowing out
 * to sea, dark, or a thunderstorm. Inside the range the score peaks in the middle and loses
 * points for gusty wind. With no beach direction set the wind direction cannot be judged and
 * is not penalised.
 */
fun hourScore(
    speedKn: Double?, gustKn: Double?, dirDeg: Double?, seaBearing: Int?,
    isDay: Int?, weatherCode: Int?, range: RideRange,
): Int {
    if (speedKn == null) return 0
    if (isDay == 0 || isThunder(weatherCode)) return 0
    if (speedKn < range.lowKn || speedKn > range.highKn) return 0
    if (dirDeg != null && seaBearing != null && shoreRating(dirDeg, seaBearing).caution) return 0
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
    return score.roundToInt().coerceIn(1, 100)
}

/** A run of consecutive rideable hours. Indexes are into the hourly series. */
data class RideWindow(val start: Int, val end: Int, val avgKn: Double, val avgDir: Double?, val score: Int) {
    val hours: Int get() = end - start + 1
}

fun rideWindows(
    speedKn: List<Double?>, gustKn: List<Double?>, dirDeg: List<Double?>, isDay: List<Int?>, weatherCode: List<Int?>,
    seaBearing: Int?, range: RideRange, from: Int, until: Int = speedKn.size, minHours: Int = 2,
): List<RideWindow> {
    val out = ArrayList<RideWindow>()
    var i = from.coerceAtLeast(0)
    val last = minOf(until, speedKn.size)
    while (i < last) {
        var j = i
        val scores = ArrayList<Int>()
        while (j < last) {
            val s = hourScore(speedKn[j], gustKn.getOrNull(j), dirDeg.getOrNull(j), seaBearing, isDay.getOrNull(j), weatherCode.getOrNull(j), range)
            if (s == 0) break
            scores += s
            j++
        }
        if (scores.size >= minHours) {
            val dirs = (i until j).mapNotNull { dirDeg.getOrNull(it) }
            out += RideWindow(i, j - 1, (i until j).mapNotNull { speedKn[it] }.average(), meanDirection(dirs), scores.average().roundToInt())
        }
        i = if (j == i) i + 1 else j
    }
    return out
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

fun knTo(kn: Double, unit: String): Double = when (unit) {
    "km/h" -> kn * 1.852
    "m/s" -> kn * 0.514444
    "mph" -> kn * 1.150779
    else -> kn
}

fun celsiusTo(c: Double, unit: String): Double = if (unit == "F") c * 9 / 5 + 32 else c

val SPEED_UNITS = listOf("kn", "km/h", "m/s", "mph")
