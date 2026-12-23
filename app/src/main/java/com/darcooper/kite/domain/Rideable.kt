package com.darcooper.kite.domain

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import kotlin.math.abs
import kotlin.math.roundToInt

/** The wind you can ride, and what it rests on. */
data class RideRange(val lowKn: Double, val highKn: Double, val learned: Boolean)

/**
 * The wind you can ride. Once a kite has a fitted range (enough sessions across enough wind to
 * draw a line through) it is the span of the kites' ranges, except that a limit no session has
 * felt yet stays where Settings puts it, if that is further out. Until then it is the range from
 * Settings, stretched to take in any wind a session has shown to work: one good session at
 * 18 kn says the kite works at 18 kn, not that it works at 18 kn only.
 *
 * With [spotId] it is the range at that spot: a kite with enough sessions there counts by those
 * alone, because flat water and chop ask for different wind.
 */
fun rideRange(kites: List<Kite>, sessions: List<Session>, settings: Settings, spotId: String? = null): RideRange {
    val ranges = kites.map { learnRange(it.id, sessions, spotId = spotId) }.filter { it.lowKn != null && it.highKn != null }
    val fromSettings = RideRange(settings.minKn.toDouble(), settings.maxKn.toDouble(), false)
    if (ranges.isEmpty()) return fromSettings
    val low = ranges.minOf { it.lowKn!! }
    val high = ranges.maxOf { it.highKn!! }
    val learned = ranges.any { it.method == KiteRange.Method.FIT }
    return RideRange(
        if (learned && ranges.any { it.lowFelt }) low else minOf(fromSettings.lowKn, low),
        if (learned && ranges.any { it.highFelt }) high else maxOf(fromSettings.highKn, high), learned,
    )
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

/**
 * How good one hour of daylight is, 0 to 100. Zero means do not go: wind outside the range, from a
 * direction that does not work at the spot (off its own list, [dirMask], or with no list blowing out
 * to sea), or a thunderstorm. Inside the range the score peaks in the middle and loses
 * points for gusty wind, for rain (most for showers) and for wind just off the land. With neither a list nor a beach
 * direction the wind direction cannot be judged and is not penalised.
 */
fun hourScore(
    speedKn: Double?, gustKn: Double?, dirDeg: Double?, seaBearing: Int?,
    weatherCode: Int?, range: RideRange, dirMask: Int? = null,
): Int {
    if (speedKn == null) return 0
    if (isThunder(weatherCode)) return 0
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
        // Enough to keep the best hour below a green light.
        if (slightlyOffshore(dirDeg, seaBearing, dirMask)) score -= 35
    }
    score -= rainPenalty(weatherCode)
    return score.roundToInt().coerceIn(1, 100)
}

/** A run of consecutive rideable hours. Indexes are into the hourly series. */
data class RideWindow(
    val start: Int, val end: Int, val avgKn: Double, val avgDir: Double?, val score: Int,
    /** Hours of the window with rain or drizzle forecast, and how many of those are showers. */
    val wetHours: Int = 0, val showerHours: Int = 0,
    /** Hours from the end of the window to a thunderstorm forecast after it, and from one before it to its start, when within [STORM_NEAR_H]. */
    val stormAfterH: Int? = null, val stormBeforeH: Int? = null,
    /** The strongest hour. */
    val peakKn: Double = avgKn,
    /** Minutes of the last hour that are light: 60 unless the sun sets in it. */
    val endMin: Int = 60,
    /** Hours of the window with wind just off the land. */
    val offHours: Int = 0,
    /** Minutes into the first hour from which it is light: 0 unless the sun rises in it. */
    val startMin: Int = 0,
) {
    /** "13:00 to 17:00" on the spot's own clock. */
    fun clock(times: List<String>): String = "${clockOf(times[start], startMin)} to ${endClock(times)}"
    fun endClock(times: List<String>): String = clockOf(times[end], endMin)

    /** "19 kn SW", or "19 kn SW, up to 26 kn" when the strongest hour is well above the average. */
    fun windText(unit: String): String =
        "${kn(avgKn, unit)} $unit" + (avgDir?.let { " " + compass(it) } ?: "") + (if (peakKn - avgKn >= WORTH_SAYING_KN) ", up to ${kn(peakKn, unit)} $unit" else "")

    /** "thunderstorm 1 h before", "thunderstorm 2 h after" or both. A storm forecast an hour or two out can easily arrive early. */
    val stormNote: String? get() = listOfNotNull(stormBeforeH?.let { "$it h before" }, stormAfterH?.let { "$it h after" })
        .takeIf { it.isNotEmpty() }?.let { "thunderstorm " + it.joinToString(" and ") }

    /** "slightly offshore", or "slightly offshore 2 of 4 h", when wind just off the land is part of the window. */
    val offNote: String? get() = if (offHours == 0) null else "slightly offshore" + if (offHours == hours) "" else " $offHours of $hours h"

    /** What to know about the window besides the wind. */
    val notes: List<String> get() = listOfNotNull(offNote, rainNote, stormNote)

    val hours: Int get() = end - start + 1

    /** "showers 2 of 4 h", "rain 1 of 3 h", or null for a dry window. */
    val rainNote: String? get() = when {
        wetHours == 0 -> null
        showerHours > 0 -> "showers $wetHours of $hours h"
        else -> "rain $wetHours of $hours h"
    }
}

/** A difference in wind smaller than this is not worth a word. */
private const val WORTH_SAYING_KN = 3.0

/** Hours to be off the water before a forecast thunderstorm: it can easily come that much sooner. A judgement call. */
const val STORM_CLEAR_H = 2

/** Hours to stay off it after one: the advice is to wait half an hour after the last thunder, and a storm can come later than forecast. A judgement call too. */
const val STORM_GONE_H = 1

/** An hour counts as light when this many minutes of it are. */
const val MIN_LIGHT_MIN = 30

/** How far ahead a spot's page looks for rideable windows, and the map gives a green light. */
const val AHEAD_H = 120

/** When hour [i] of [b] begins, in epoch seconds. */
private fun startSec(b: Brief, i: Int): Long = hourEpochs(b.times.subList(i, i + 1), b.utcOffsetSec)[0]!!

private fun minutesGone(b: Brief, i: Int, nowMs: Long): Int = Math.floorDiv(nowMs / 1000 - startSec(b, i), 60L).toInt()

/** The part of an hour that is light, in minutes from its start. */
private data class Light(val from: Int, val to: Int) { val min: Int get() = to - from }

/** The light of hour [i]. The forecast only says whether it is light as an hour starts, so for those the sun rises or sets in it is worked out. */
private fun lightOf(spot: Spot, b: Brief, i: Int): Light {
    val day = b.isDay.getOrNull(i) != 0
    val next = b.isDay.getOrNull(i + 1)
    return when {
        day && next != 0 -> Light(0, 60)
        day -> Light(0, lightMinutes(spot.lat, spot.lon, startSec(b, i)))
        next == 1 -> Light(60 - lightMinutes(spot.lat, spot.lon, startSec(b, i)), 60)
        else -> Light(0, 0)
    }
}

private fun lightMin(spot: Spot, b: Brief, i: Int): Int = lightOf(spot, b, i).min

/** The same for the hour [nowMs] is in or a later one, but if the sun sets in it only what is left. */
private fun lightLeftMin(spot: Spot, b: Brief, i: Int, nowMs: Long): Int =
    lightOf(spot, b, i).let { if (it.to == 60) it.min else (it.to - minutesGone(b, i, nowMs).coerceAtLeast(0)).coerceAtLeast(0) }

/** How long the hours [start] to [end] last, in whole hours: only what is light of them and, when the first is the one [nowMs] is in, what is left of it. */
private fun lasting(spot: Spot, b: Brief, start: Int, end: Int, nowMs: Long?): Int {
    val first = if (nowMs == null || indexForEpoch(b.times, b.utcOffsetSec, nowMs) != start) lightMin(spot, b, start)
        else minOf(lightLeftMin(spot, b, start, nowMs), 60 - minutesGone(b, start, nowMs))
    return ((first + (start + 1..end).sumOf { lightMin(spot, b, it) }) / 60.0).roundToInt()
}

/** The first hour of [b] worth looking at: the one [nowMs] is in, or the next when too little light is left of it. -1 when [b] does not cover now. */
fun firstHour(spot: Spot, b: Brief, nowMs: Long): Int {
    val i = indexForEpoch(b.times, b.utcOffsetSec, nowMs)
    return if (i >= 0 && lightLeftMin(spot, b, i, nowMs) < MIN_LIGHT_MIN) i + 1 else i
}

/** The hour of the thunderstorm that rules out hour [i]: the first from [i] on, up to [STORM_CLEAR_H] hours later, or one up to [STORM_GONE_H] before. */
private fun stormNear(b: Brief, i: Int): Int? = ((i..i + STORM_CLEAR_H) + (i - STORM_GONE_H until i)).firstOrNull { isThunder(b.weatherCode.getOrNull(it)) }

/** What to say of [stormNear] for hour [i], which is [now] or a later one: "Thunderstorm forecast around 16:00." */
private fun stormWords(i: Int, storm: Int, now: Boolean, clock: (Int) -> String): String =
    "Thunderstorm forecast " + (if (storm == i && now) "now" else "around ${clock(storm)}") + if (storm < i) ", and it may come late." else "."

private fun tideTooLow(spot: Spot, b: Brief, i: Int): Boolean = spot.minTideM != null && b.seaLevelM.getOrNull(i)?.let { it < spot.minTideM } == true

/** Whether the tide could not be checked for [w]: the spot has a limit, and the sea level is not known for all of its hours. */
fun tideUnknown(spot: Spot, b: Brief, w: RideWindow): Boolean = spot.minTideM != null && (w.start..w.end).any { b.seaLevelM.getOrNull(it) == null }

/** [hourScore] of hour [i], and zero too when a thunderstorm is close, most of it is dark, or the tide is known to be too low for the spot. */
private fun scoreAt(spot: Spot, b: Brief, range: RideRange, i: Int): Int =
    if (stormNear(b, i) != null || lightMin(spot, b, i) < MIN_LIGHT_MIN || tideTooLow(spot, b, i)) 0
    else hourScore(b.speedKn.getOrNull(i), b.gustKn.getOrNull(i), b.dirDeg.getOrNull(i), spot.seaBearing, b.weatherCode.getOrNull(i), range, spot.dirMask)

/**
 * Runs of rideable hours at [spot], [minHours] long or longer, that start from hour [from] on and
 * before hour [until] of the outlook [b]. Each is given in full, even where it runs on past [until].
 * With [nowMs] only what is left of an hour that has begun counts, to the nearest whole hour in all.
 */
fun rideWindows(spot: Spot, b: Brief, range: RideRange, from: Int, until: Int = b.speedKn.size, minHours: Int = 2, nowMs: Long? = null): List<RideWindow> {
    val out = ArrayList<RideWindow>()
    var i = from.coerceAtLeast(0)
    val last = minOf(until, b.speedKn.size)
    while (i < last) {
        var j = i
        val scores = ArrayList<Int>()
        while (j < b.speedKn.size) {
            val s = scoreAt(spot, b, range, j)
            if (s == 0) break
            scores += s
            j++
        }
        if (j > i && lasting(spot, b, i, j - 1, nowMs) >= minHours) {
            val dirs = (i until j).mapNotNull { b.dirDeg.getOrNull(it) }
            val winds = (i until j).mapNotNull { b.speedKn[it] }
            out += RideWindow(i, j - 1, winds.average(), meanDirection(dirs), scores.average().roundToInt(),
                wetHours = (i until j).count { isWet(b.weatherCode.getOrNull(it)) }, showerHours = (i until j).count { isShowers(b.weatherCode.getOrNull(it)) },
                stormAfterH = stormAfter(b, j - 1)?.let { it - j }, stormBeforeH = stormBefore(b, i)?.let { i - it }, peakKn = winds.max(), endMin = lightOf(spot, b, j - 1).to,
                offHours = (i until j).count { slightlyOffshore(b.dirDeg.getOrNull(it), spot.seaBearing, spot.dirMask) }, startMin = lightOf(spot, b, i).from)
        }
        i = if (j == i) i + 1 else j
    }
    return out
}

const val STORM_NEAR_H = 3

/** The first hour with a thunderstorm forecast up to [STORM_NEAR_H] hours after hour [end] is over. */
private fun stormAfter(b: Brief, end: Int): Int? = (end + 1..end + 1 + STORM_NEAR_H).firstOrNull { isThunder(b.weatherCode.getOrNull(it)) }

/** The last one up to [STORM_NEAR_H] hours before hour [start]. */
private fun stormBefore(b: Brief, start: Int): Int? = (start - 1 downTo start - STORM_NEAR_H).firstOrNull { isThunder(b.weatherCode.getOrNull(it)) }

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
 * Why the hour [nowMs] is in is not rideable, in a few words, or null when it is. The same rules
 * as [rideWindows]; an unknown sea level does not rule an hour out.
 */
fun whyNotNow(spot: Spot, b: Brief, nowMs: Long, range: RideRange, unit: String): String? {
    val i = indexForEpoch(b.times, b.utcOffsetSec, nowMs)
    val dark = if (i < 0) null else tooDark(spot, b, i, nowMs) { clockOf(b.times[i], it) }
    if (dark == DARK) return dark
    stormNear(b, i)?.let { return stormWords(i, it, now = true) { n -> clockOf(b.times[n]) } }
    if (dark != null) return dark
    val speedKn = b.speedKn.getOrNull(i)
    val dirDeg = b.dirDeg.getOrNull(i)
    if (speedKn == null) return "No forecast for this hour."
    val yours = "your ${kn(range.lowKn, unit)} to ${kn(range.highKn, unit)} $unit"
    if (speedKn < range.lowKn) return "Now ${kn(speedKn, unit)} $unit, under $yours."
    if (speedKn > range.highKn) return "Now ${kn(speedKn, unit)} $unit, over $yours."
    val now = "Now ${kn(speedKn, unit)} $unit" + (dirDeg?.let { " " + compass(it) } ?: "")
    if (directionWorks(dirDeg, spot.seaBearing, spot.dirMask) == false) {
        return now + if (spot.dirMask != null && spot.dirMask and ALL_SECTORS != 0) ", not a direction that works here." else ", but it blows out to sea."
    }
    if (tideTooLow(spot, b, i)) return "$now, but the tide is under this spot's limit."
    return null
}

/** A forecast older than this says so, and is not good enough for a green light on the map. */
const val OLD_FORECAST_MS = 2 * 3_600_000L

/** Wind out to sea is a warning from this share of the lowest rideable wind on. Below it the hour is only a no. */
private const val OFFSHORE_SHARE = 0.6

/** One hour at a spot, as the map colours it. [MAYBE] is wind in your range that is marginal, does not last, or was not checked in full. */
enum class HourCall { GO, MAYBE, NO, OFFSHORE }

private const val DARK = "It is dark."

/**
 * What is wrong with the light of hour [i], or null when enough of it is light. Before sunset only
 * what is left from [atMs] on counts. When that moment is [now], nothing counts before the sun is up.
 * [clock] tells the time so many minutes into the hour.
 */
private fun tooDark(spot: Spot, b: Brief, i: Int, atMs: Long, now: Boolean = true, clock: (Int) -> String): String? {
    val light = lightOf(spot, b, i)
    val left = lightLeftMin(spot, b, i, atMs)
    val gone = if (now) minutesGone(b, i, atMs) else -1
    return when {
        left == 0 -> DARK
        light.from > 0 && (left < MIN_LIGHT_MIN || gone in 0 until light.from) -> "The sun ${if (gone < light.from) "rises" else "only rose"} at ${clock(light.from)}."
        left < MIN_LIGHT_MIN -> "The sun sets at ${clock(light.to)}."
        else -> null
    }
}

/**
 * What the map says of one hour at a spot. [call] is null without a wind to judge. [note] is what to
 * know besides that wind, a [warning] when it rules the hour out. A kite may be named only where
 * nothing known speaks against going: one that stands [peakKn], the strongest wind of a short session.
 */
data class MapHour(val call: HourCall?, val note: String? = null, val warning: Boolean = false, val peakKn: Double? = null)

/**
 * What the map says of [spot] at [atMs], now or a later hour: the wind [w] shown there, set against
 * the spot's own outlook [b] by the rules of [rideWindows], so that the map and the spot's page
 * agree. A go needs [minHours] rideable hours in a row: from now on, or for a later hour around it.
 * It also needs thunderstorms, the tide where the spot has a limit, and the beach direction to be
 * known, none of those in the [STORM_CLEAR_H] hours before, the outlook to be a recent one, and the
 * hour to be no further ahead than the page looks.
 * Times are the spot's own, marked where the [phone] has others.
 */
fun mapHour(
    spot: Spot, w: NowWind?, b: Brief?, range: RideRange, atMs: Long, nowMs: Long, minHours: Int,
    phone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
): MapHour {
    val i = b?.let { indexForEpoch(it.times, it.utcOffsetSec, atMs) } ?: -1
    val there = if (b == null || spotZone(offsetAt(b.zone, b.utcOffsetSec, b.fetchedAtMs, atMs), atMs, phone) == phone) "" else " there"
    fun clock(n: Int, plusMin: Int = 0) = clockOf(b!!.shown[n], plusMin) + there
    // Said whatever the wind, even when it did not load.
    val out = if (b == null || i < 0) null else stormNear(b, i)
        ?.let { stormWords(i, it, atMs <= nowMs) { n -> clock(n) } + " Stay off the water." }
        ?: "The tide is under this spot's limit.".takeIf { tideTooLow(spot, b, i) }
    val speedKn = w?.speedKn ?: return MapHour(null, out, out != null)
    // Red for wind that blows out to sea, unless the spot's own list says that direction works here.
    val offshore = w.dirDeg != null && spot.seaBearing != null && shoreRating(w.dirDeg, spot.seaBearing).caution && directionWorks(w.dirDeg, spot.seaBearing, spot.dirMask) != true
    if (offshore && speedKn >= range.lowKn * OFFSHORE_SHARE) return MapHour(HourCall.OFFSHORE, out, out != null)
    // Without the spot's own forecast there is only the sun to go by.
    val sunMin = if (i >= 0) 60 else (daylightLeftSec(spot.lat, spot.lon, atMs / 1000) / 60).toInt()
    val dark = when {
        // Where clocks are half an hour off, a later moment is in the middle of an hour, which can be the one that has begun.
        b != null && i >= 0 -> tooDark(spot, b, i, atMs, now = atMs <= nowMs) { clock(i, it) }
        sunMin == 0 -> DARK
        sunMin < MIN_LIGHT_MIN -> "Less than half an hour of daylight left."
        else -> null
    }
    val score = if (dark != null) 0 else hourScore(speedKn, w.gustKn, w.dirDeg, spot.seaBearing, b?.weatherCode?.getOrNull(i), range, spot.dirMask)
    if (out != null || score == 0) return MapHour(HourCall.NO, out ?: dark, out != null)
    if (b == null || i < 0) {
        val dusk = atMs <= nowMs && (sunMin / 60.0).roundToInt() < minHours
        return MapHour(HourCall.MAYBE, (if (dusk) "Less than $minHours h of daylight left. " else "") + notChecked(true, spot.minTideM != null), peakKn = speedKn.takeIf { !dusk })
    }
    // The run of rideable hours this one belongs to. What has gone by does not count.
    var end = i
    while (scoreAt(spot, b, range, end + 1) > 0) end++
    var start = i
    if (atMs > nowMs) {
        val first = firstHour(spot, b, nowMs).coerceAtLeast(0)
        while (start > first && scoreAt(spot, b, range, start - 1) > 0) start--
    }
    val short = lasting(spot, b, start, end, nowMs) < minHours
    // Of a session begun now, half an hour or more past the hour, as much falls into one hour more.
    val needed = i..minOf(end, i + minHours - if (atMs <= nowMs && minutesGone(b, i, nowMs) >= 30) 0 else 1)
    val unchecked = notChecked((i..needed.last + STORM_CLEAR_H).any { b.weatherCode.getOrNull(it) == null }, spot.minTideM != null && needed.any { b.seaLevelM.getOrNull(it) == null })
    val ageMs = nowMs - b.fetchedAtMs
    val old = if (ageMs <= OLD_FORECAST_MS) null else "By a forecast loaded " + (if (ageMs < 48 * 3_600_000L) "${ageMs / 3_600_000} h" else "${ageMs / 86_400_000} days") + " ago."
    // Counted in hours of the outlook, as the page does.
    val far = "${AHEAD_H / 24} days or more ahead, so only a hint.".takeIf { i - indexForEpoch(b.times, b.utcOffsetSec, nowMs) >= AHEAD_H }
    val gone = stormBefore(b, start)
    val coming = stormAfter(b, end)
    val up = if (atMs > nowMs) lightOf(spot, b, i).from else 0
    val until = "Rideable ${if (short) "only " else ""}${if (up > 0) "from ${clock(i, up)} " else ""}until ${clock(end, lightOf(spot, b, end).to)}" +
        (if (gone == null) "" else ", after a thunderstorm around ${clock(gone)}") +
        (if (coming == null) "" else if (gone == null) ", before a thunderstorm around ${clock(coming)}" else " and before one around ${clock(coming)}") + "."
    // One that should be over may come late.
    val lately = (i - STORM_CLEAR_H until i).any { isThunder(b.weatherCode.getOrNull(it)) }
    val sure = !short && !lately && unchecked == null && old == null && far == null && spot.directionKnown && w.dirDeg != null
    val peak = maxOf(speedKn, needed.drop(1).maxOfOrNull { b.speedKn[it]!! } ?: 0.0)
    return MapHour(if (score >= GO_SCORE && sure) HourCall.GO else HourCall.MAYBE, listOfNotNull(until, unchecked, old, far).joinToString(" "), peakKn = peak.takeIf { !short })
}

/** An hour's score from which the map shows it green. */
private const val GO_SCORE = 70

private fun notChecked(storms: Boolean, tide: Boolean): String? = when {
    storms && tide -> "Thunderstorms and tide not checked."
    storms -> "Thunderstorms not checked."
    tide -> "Tide not checked."
    else -> null
}

/** How many hours from [now] on the outlook has wind for, up to [aheadH]. */
fun hoursKnown(b: Brief, now: Int, aheadH: Int): Int = (aheadH downTo 1).firstOrNull { b.speedKn.getOrNull(now + it - 1) != null } ?: 0

/** "the next 5 days", "the next 14 h". */
fun aheadWords(hours: Int): String = "the next " + if (hours < 48) "$hours h" else "${hours / 24} days"

/**
 * The short answer for the top of a spot's page. [windows] are the rideable windows from
 * [firstHour] on, from [rideWindows] with the same inputs, looking [aheadH] hours ahead.
 * [kiteFor] names the kite for a wind and the strongest wind it has to stand.
 */
fun rideAnswer(
    spot: Spot, b: Brief, nowMs: Long, windows: List<RideWindow>, range: RideRange, unit: String, minHours: Int = 2, aheadH: Int = AHEAD_H,
    kiteFor: (windKn: Double, peakKn: Double) -> String?,
): RideAnswer {
    val now = indexForEpoch(b.times, b.utcOffsetSec, nowMs)
    val times = b.times
    val speedKn = b.speedKn
    val last = now + hoursKnown(b, now, aheadH)
    val why = whyNotNow(spot, b, nowMs, range, unit)
    fun goodUntil() = (now until times.size).first { scoreAt(spot, b, range, it + 1) == 0 }.let { "It is good now, but only until ${clockOf(times[it], lightOf(spot, b, it).to)}." }
    val w = windows.firstOrNull()
    if (w == null) {
        if (last <= now) return RideAnswer(RideState.NONE, "No wind forecast to go by", "The last one loaded does not reach today.")
        val best = (firstHour(spot, b, nowMs) until last).filter { lightMin(spot, b, it) >= MIN_LIGHT_MIN && speedKn[it] != null }.maxByOrNull { speedKn[it]!! }
        val detail = when {
            best != null && speedKn[best]!! < range.lowKn ->
                "The strongest daylight hour is ${kn(speedKn[best]!!, unit)} $unit, ${dayLabel(times[best])} at ${clockOf(times[best])}, " +
                    "under your ${kn(range.lowKn, unit)} to ${kn(range.highKn, unit)} $unit."
            why == null -> goodUntil() + " You want at least $minHours h."
            tooDark(spot, b, now, nowMs) { "" } != null -> "There is enough wind at times, but never $minHours good hours in a row."
            else -> why
        }
        return RideAnswer(RideState.NONE, "Nothing rideable in ${aheadWords(last - now)}", detail)
    }
    val notes = w.notes.joinToString("") { ", $it" } + "."
    // A green light on a beach whose direction is unknown could be an offshore wind.
    val unknown = if (spot.directionKnown) "" else " Beach direction not set: check it does not blow out to sea."
    val tide = if (tideUnknown(spot, b, w)) " Tide not checked: no sea level for that time." else ""
    fun take(windKn: Double, peakKn: Double) = kiteFor(windKn, peakKn)?.let { " Take the $it." } ?: ""
    // Before sunrise the first window can begin in this very hour and still be to come.
    if (w.start == now && why == null) {
        val here = speedKn[now]!!
        val rest = (now + 1..w.end).map { speedKn[it]!! }
        val needed = minHours + if (minutesGone(b, now, nowMs) >= 30) 1 else 0
        val wind = if (rest.all { abs(it - here) < WORTH_SAYING_KN }) "About ${w.windText(unit)}" else {
            val (lo, hi) = kn(rest.min(), unit) to kn(rest.max(), unit)
            "Now ${kn(here, unit)} $unit${b.dirDeg.getOrNull(now)?.let { " " + compass(it) } ?: ""}, then ${if (lo == hi) "$lo" else "$lo to $hi"} $unit"
        }
        // The kite for the wind outside, as long as the hours of a short session will not overpower it.
        return RideAnswer(RideState.NOW, "Rideable now, until ${w.endClock(times)}", wind + notes + take(here, (listOf(here) + rest).take(needed).max()) + unknown + tide)
    }
    val today = java.time.LocalDate.parse(times[now].take(10))
    val day = when (times[w.start].take(10)) {
        today.toString() -> "today"
        today.plusDays(1).toString() -> "tomorrow"
        else -> dayLabel(times[w.start])
    }
    return RideAnswer(RideState.LATER, "Not now. Next: $day, ${w.clock(times)}", "${why ?: goodUntil()} Then about ${w.windText(unit)}$notes${take(w.avgKn, w.peakKn)}$unknown$tide")
}

/** Looks 12 hours ahead for a thunderstorm. The line to show, and whether it is for today. */
fun stormAhead(times: List<String>, weatherCode: List<Int?>, now: Int): Pair<String, Boolean>? {
    val at = (now..now + 12).firstOrNull { isThunder(weatherCode.getOrNull(it)) && it in times.indices } ?: return null
    val clock = clockOf(times[at])
    return when {
        at == now -> "Thunderstorm forecast now. Stay off the water." to true
        at - now <= STORM_CLEAR_H -> "Thunderstorm forecast around $clock. Stay off the water." to true
        times[at].take(10) == times[now].take(10) -> "Thunderstorm forecast today around $clock. Be off the water well before." to true
        else -> "Thunderstorm forecast tomorrow around $clock." to false
    }
}
