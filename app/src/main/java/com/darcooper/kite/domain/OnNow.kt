package com.darcooper.kite.domain

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A station further from the spot than this does not speak for it. */
const val ON_NOW_MAX_KM = 40.0

/** A reading older than this says nothing about now. Airports report every 30 to 60 minutes. */
const val ON_NOW_MAX_AGE_SEC = 75 * 60L

/** Daylight that has to be left: time to get there, rig and still ride. */
const val ON_NOW_MIN_LIGHT_SEC = 90 * 60L

/** A thunderstorm forecast for this hour or within this many hours rules an alert out. */
const val ON_NOW_STORM_H = 2

/** Hours of forecast looked at when deciding whether the stations are worth asking. */
const val ON_NOW_LOOK_AHEAD_H = 3

/** The stations are not asked while the forecast stays under this share of the lowest rideable wind. */
const val ON_NOW_FORECAST_SHARE = 0.5

/**
 * A spot where a station nearby reads rideable wind right now. [estKn] is the wind expected at
 * the beach: the station's reading plus [offsetKn], the steady difference your own sessions
 * there showed against that station, when there is one.
 */
data class OnNow(
    val spot: Spot, val station: Observation, val estKn: Double, val offsetKn: Double?, val lightLeftSec: Long,
    /** The spot has a tide limit and the sea level for now is not known. */
    val tideUnchecked: Boolean = false,
)

/** How a check for one spot ended: [OFF] means a station was read and its wind does not suit. */
enum class NowKind { ON, OFF, NO_READING, DARK, SKIPPED }

/** The outcome of a check for one spot: [on] when it is on, and always a [line] that says what was found. */
data class NowVerdict(val spot: Spot, val on: OnNow?, val line: String, val kind: NowKind) {
    /** The finding without "on now:" or "not on:" before it. */
    val finding: String get() = line.substringAfter(": ")
}

private fun speedWords(kn: Double, unit: String) = knTo(kn, unit).roundToInt().toString()

/** "Pound Creek (Bureau of Meteorology station, 35 km away) read 19 kn SW, gusts 26, 12 min ago". */
private fun readingWords(o: Observation, readKn: Double, unit: String, nowSec: Long): String {
    val km = if (o.distanceKm < 10) String.format(Locale.ENGLISH, "%.1f", o.distanceKm) else o.distanceKm.roundToInt().toString()
    val ageMin = (nowSec - o.epochSec).coerceAtLeast(0) / 60
    return "${o.stationName} (${stationKind(o.stationId)}, $km km away) read ${speedWords(readKn, unit)} $unit" +
        (o.dirDeg?.let { " " + compass(it) } ?: "") + (o.gustKn?.let { ", gusts ${speedWords(it, unit)}" } ?: "") +
        ", " + (if (ageMin < 1) "just now" else "$ageMin min ago")
}

/**
 * Whether it is on now at [spot], judged from the latest [stations] readings, with the finding
 * in words. All of these must hold for it to be on: enough daylight is left; a station within
 * [ON_NOW_MAX_KM] has a reading no older than [ON_NOW_MAX_AGE_SEC]; that reading, corrected by
 * what your sessions taught, is inside [range]; the wind direction works at the spot (a reading
 * without a direction is not trusted where direction matters); and, when a forecast [brief] is
 * given, no thunderstorm is forecast now or soon and the water is not below the spot's tide limit.
 *
 * The station used is the nearest one your sessions here were checked against, or else simply
 * the nearest. A nearer station that disagrees is not overruled by one further away.
 */
fun onNowVerdict(
    spot: Spot, stations: List<Observation>, range: RideRange, sessions: List<Session>, nowSec: Long,
    brief: Brief? = null, unit: String = "kn",
): NowVerdict {
    fun no(line: String, kind: NowKind = NowKind.OFF) = NowVerdict(spot, null, line, kind)
    val light = daylightLeftSec(spot.lat, spot.lon, nowSec)
    if (light <= 0) return no("not checked: it is dark there", NowKind.DARK)
    if (light < ON_NOW_MIN_LIGHT_SEC) return no("not checked: under ${ON_NOW_MIN_LIGHT_SEC / 60} min of daylight left", NowKind.DARK)
    val fresh = stations
        .filter { it.windKn != null && it.distanceKm <= ON_NOW_MAX_KM && nowSec - it.epochSec <= ON_NOW_MAX_AGE_SEC }
        .sortedBy { it.distanceKm }
    fun learned(o: Observation) = spotOffset(sessions, spot.id, stationRef(o.stationId))?.takeIf { it.usable }?.offsetKn
    val station = fresh.firstOrNull { learned(it) != null } ?: fresh.firstOrNull()
    val read = station?.windKn
        ?: return no("not on: no station within ${ON_NOW_MAX_KM.roundToInt()} km has a reading from the last ${ON_NOW_MAX_AGE_SEC / 60} min", NowKind.NO_READING)
    val offset = learned(station)
    val est = read + (offset ?: 0.0)
    val reading = readingWords(station, read, unit, nowSec) +
        (if (offset != null) ", about ${speedWords(est, unit)} $unit at the beach going by your sessions" else "")
    if (est < range.lowKn || est > range.highKn) {
        return no("not on: $reading, outside your ${speedWords(range.lowKn, unit)} to ${speedWords(range.highKn, unit)} $unit")
    }
    val hasRule = spot.seaBearing != null || (spot.dirMask != null && spot.dirMask and ALL_SECTORS != 0)
    when (directionWorks(station.dirDeg, spot.seaBearing, spot.dirMask)) {
        false -> return no("not on: $reading, a direction that does not work here")
        null -> if (hasRule) return no("not on: $reading, with no wind direction given")
        true -> Unit
    }
    if (brief != null) {
        val i = indexForEpoch(brief.times, brief.utcOffsetSec, nowSec * 1000)
        if (i >= 0) {
            if ((i..i + ON_NOW_STORM_H).any { isThunder(brief.weatherCode.getOrNull(it)) }) {
                return no("not on: $reading, but a thunderstorm is forecast within $ON_NOW_STORM_H h")
            }
            val level = brief.seaLevelM.getOrNull(i)
            if (spot.minTideM != null && level != null && level < spot.minTideM) return no("not on: $reading, but the water is below the spot's tide limit")
        }
    }
    val tide = if (spot.minTideM != null && brief?.seaLevelM?.getOrNull(indexForEpoch(brief.times, brief.utcOffsetSec, nowSec * 1000)) == null) ", tide not checked" else ""
    return NowVerdict(spot, OnNow(spot, station, est, offset, light, tideUnchecked = tide != ""), "on now: $reading$tide", NowKind.ON)
}

/** The alert for [spot], or null when it is not on now. See [onNowVerdict] for the rules. */
fun onNow(spot: Spot, stations: List<Observation>, range: RideRange, sessions: List<Session>, nowSec: Long, brief: Brief? = null): OnNow? =
    onNowVerdict(spot, stations, range, sessions, nowSec, brief).on

/**
 * Names one spot on one day, so a spot is announced once per daylight. The day turns over at
 * the spot's own solar midnight, worked out from its longitude, which always falls in the dark.
 */
fun onNowKey(spot: Spot, nowSec: Long): String =
    "now:${spot.id}@${Math.floorDiv(nowSec + (spot.lon / 15.0 * 3600).toLong(), 86_400L)}"

/**
 * Whether the stations are worth asking, which costs mobile data. They are not while the
 * forecast for this hour and the next [ON_NOW_LOOK_AHEAD_H] stays under half of the lowest
 * rideable wind. The bar is set low on purpose: a station beating the forecast is the case an
 * alert is most useful for. Without a forecast for now the answer is yes.
 */
fun worthChecking(brief: Brief?, range: RideRange, nowSec: Long): Boolean {
    if (brief == null) return true
    val i = indexForEpoch(brief.times, brief.utcOffsetSec, nowSec * 1000)
    if (i < 0) return true
    val ahead = (i..i + ON_NOW_LOOK_AHEAD_H).mapNotNull { brief.speedKn.getOrNull(it) }
    return ahead.isEmpty() || ahead.max() >= range.lowKn * ON_NOW_FORECAST_SHARE
}

/** The title and the text of the alert, with speeds in the display [unit]. */
fun onNowWords(o: OnNow, unit: String, nowSec: Long): Pair<String, String> {
    val parts = ArrayList<String>()
    parts += readingWords(o.station, o.estKn - (o.offsetKn ?: 0.0), unit, nowSec) + "."
    o.offsetKn?.let { parts += "Your sessions here ran ${speedWords(abs(it), unit)} $unit ${if (it > 0) "above" else "below"} this station." }
    val hours = o.lightLeftSec / 3600
    val tens = o.lightLeftSec % 3600 / 600 * 10
    parts += when {
        o.lightLeftSec >= 86_400L -> "The sun does not set today."
        hours >= 3 -> "About $hours h of daylight left."
        tens == 0L -> "$hours h of daylight left."
        else -> "$hours h $tens min of daylight left."
    }
    if (o.tideUnchecked) parts += "The tide was not checked."
    parts += "A station reading, not the beach: check before you go."
    val dir = o.station.dirDeg?.let { " " + compass(it) } ?: ""
    return "${o.spot.name}: on now, about ${speedWords(o.estKn, unit)} $unit$dir" to parts.joinToString(" ")
}
