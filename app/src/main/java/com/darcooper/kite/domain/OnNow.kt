package com.darcooper.kite.domain

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A station further from the spot than this does not speak for it. */
const val ON_NOW_MAX_KM = 40.0

/** A reading older than this says nothing about now. Airports report every 30 to 60 minutes. */
const val ON_NOW_MAX_AGE_SEC = 75 * 60L

/** Daylight that has to be left, and water above the spot's tide limit: time to get there, rig and still ride. */
const val ON_NOW_MIN_LIGHT_SEC = 90 * 60L

/** A forecast thunderstorm counts like the sunset: the same time is needed, before you have to be off the water. */
const val ON_NOW_STORM_SEC = STORM_CLEAR_H * 3600L + ON_NOW_MIN_LIGHT_SEC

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
    /** How far the spot's clock is from Greenwich, when a forecast said so. */
    val utcOffsetSec: Int? = null,
    /** There is no forecast for now, so a thunderstorm could be coming. */
    val stormUnchecked: Boolean = false,
    /** When the first thunderstorm still to come is forecast, if it cuts the day short, and when the water falls below the spot's tide limit, if that is before the sunset. */
    val stormSec: Long? = null, val lowTideSec: Long? = null,
    /** When a thunderstorm of the last [STORM_CLEAR_H] hours was forecast for: it may come late. */
    val stormGoneSec: Long? = null,
) {
    /** When to be off the water for that thunderstorm. */
    val offSec: Long? get() = stormSec?.minus(STORM_CLEAR_H * 3600L)

    /** When it is over: at sunset, or before that for a thunderstorm or the tide. */
    fun overSec(nowSec: Long): Long = listOfNotNull(nowSec + lightLeftSec, offSec, lowTideSec).min()
}

/** How a check for one spot ended: [OFF] means a station was read and its wind does not suit, [NO_READING] that there is none to go by, [FAILED] that they could not be read. */
enum class NowKind { ON, OFF, NO_READING, FAILED, DARK, SKIPPED }

/** The outcome of a check for one spot: [on] when it is on, and always a [line] that says what was found. */
data class NowVerdict(val spot: Spot, val on: OnNow?, val line: String, val kind: NowKind) {
    /** The finding without "on now:" or "not on:" before it. */
    val finding: String get() = line.substringAfter(": ")
}

private fun speedWords(kn: Double, unit: String) = knTo(kn, unit).roundToInt().toString()

/** "Pound Creek (Bureau of Meteorology station, 35 km away) read 19 kn SW, gusts 26" and then [whenRead], such as ", 12 min ago". */
private fun readingWords(o: Observation, readKn: Double, unit: String, whenRead: String): String {
    val km = if (o.distanceKm < 10) String.format(Locale.ENGLISH, "%.1f", o.distanceKm) else o.distanceKm.roundToInt().toString()
    return "${o.stationName} (${stationKind(o.stationId)}, $km km away) read ${speedWords(readKn, unit)} $unit" +
        (o.dirDeg?.let { " " + compass(it) } ?: "") + (o.gustKn?.let { ", gusts ${speedWords(it, unit)}" } ?: "") + whenRead
}

/**
 * Whether it is on now at [spot], judged from the latest [stations] readings, with the finding
 * in words. All of these must hold for it to be on: enough daylight is left; a station within
 * [ON_NOW_MAX_KM] has a reading no older than [ON_NOW_MAX_AGE_SEC]; that reading, corrected by
 * what your sessions taught, is inside [range]; the wind direction works at the spot (a reading
 * without a direction is not trusted where direction matters); and, when a forecast [brief] is
 * given, no thunderstorm is forecast now, in the next [ON_NOW_STORM_SEC] or for the last hour, and the water stays above the spot's tide limit
 * for the next [ON_NOW_MIN_LIGHT_SEC]. What comes later in the day is said, and so is what could not be looked up because
 * there is no forecast.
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
    val ageMin = (nowSec - station.epochSec).coerceAtLeast(0) / 60
    val reading = readingWords(station, read, unit, if (ageMin < 1) ", just now" else ", $ageMin min ago") +
        (if (offset != null) ", about ${speedWords(est, unit)} $unit at the beach going by your sessions" else "")
    if (est < range.lowKn || est > range.highKn) {
        return no("not on: $reading, outside your ${speedWords(range.lowKn, unit)} to ${speedWords(range.highKn, unit)} $unit")
    }
    when (directionWorks(station.dirDeg, spot.seaBearing, spot.dirMask)) {
        false -> return no("not on: $reading, a direction that does not work here")
        null -> if (spot.directionKnown) return no("not on: $reading, with no wind direction given")
        true -> Unit
    }
    val hour = brief?.let { indexForEpoch(it.times, it.utcOffsetSec, nowSec * 1000) } ?: -1
    // The hours in which a thunderstorm would cut the day short, by the seconds until they begin.
    val ahead = if (brief == null || hour < 0) emptyList()
        else hourEpochs(brief.times.drop(hour), brief.utcOffsetSec).mapIndexedNotNull { n, at -> at?.let { hour + n to it - nowSec } }.takeWhile { it.second < light + STORM_CLEAR_H * 3600L }
    fun soon(sec: Long) = (sec / 3600.0).roundToInt().let { if (it < 1) "within the hour" else "in about $it h" }
    val stormIn = ahead.firstOrNull { isThunder(brief?.weatherCode?.getOrNull(it.first)) }?.second
    if (stormIn != null && stormIn < ON_NOW_STORM_SEC) return no("not on: $reading, but a thunderstorm is forecast " + if (stormIn <= 0) "now" else soon(stormIn))
    val goneH = if (ahead.isEmpty()) null else (1..STORM_CLEAR_H).firstOrNull { isThunder(brief?.weatherCode?.getOrNull(hour - it)) }
    if (goneH != null && goneH <= STORM_GONE_H) return no("not on: $reading, but a thunderstorm was forecast for the last hour")
    fun level(n: Int) = brief?.seaLevelM?.getOrNull(n)
    val limit = spot.minTideM
    val lowIn = if (limit == null) null else ahead.firstOrNull { (n, sec) -> sec < light && level(n)?.let { it < limit } == true }?.second
    if (lowIn != null && lowIn < ON_NOW_MIN_LIGHT_SEC) return no("not on: $reading, but the water " + if (lowIn <= 0) "is below the spot's tide limit" else "falls below the spot's tide limit ${soon(lowIn)}")
    val stormUnchecked = ahead.isEmpty() || ahead.any { (n, sec) -> sec < ON_NOW_STORM_SEC && brief?.weatherCode?.getOrNull(n) == null }
    val tideUnchecked = limit != null && (ahead.isEmpty() || ahead.any { (n, sec) -> sec < ON_NOW_MIN_LIGHT_SEC && level(n) == null })
    val tide = if (tideUnchecked) ", tide not checked" else if (lowIn != null) ", below the spot's tide limit ${soon(lowIn)}" else ""
    val late = if (goneH == null) "" else ", thunderstorm forecast $goneH h ago"
    val storm = if (stormUnchecked) ", thunderstorms not checked" else if (stormIn != null) ", thunderstorm forecast ${soon(stormIn)}" else ""
    val direction = if (!spot.directionKnown) ", beach direction not set" else if (slightlyOffshore(station.dirDeg, spot.seaBearing, spot.dirMask)) ", slightly offshore" else ""
    val on = OnNow(spot, station, est, offset, light, tideUnchecked, brief?.utcOffsetSec, stormUnchecked, stormSec = stormIn?.plus(nowSec), lowTideSec = lowIn?.plus(nowSec),
        stormGoneSec = goneH?.let { nowSec + ahead.first().second - it * 3600 })
    return NowVerdict(spot, on, "on now: $reading$tide$direction$late$storm", NowKind.ON)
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
 * What to remember of the alert [on], sent at [nowSec], so that it is not sent again: for the rest
 * of the day, or only until a thunderstorm or the tide ends it. After that it can be on once more.
 */
fun onNowSent(on: OnNow, nowSec: Long): String =
    onNowKey(on.spot, nowSec) + on.overSec(nowSec).let { if (it < nowSec + on.lightLeftSec) "/$it" else "" }

/** Whether an alert for [spot] still stands, by what was remembered of those [sent]. */
fun announced(spot: Spot, nowSec: Long, sent: Set<String>): Boolean {
    val key = onNowKey(spot, nowSec)
    return key in sent || sent.any { s -> s.startsWith("$key/") && s.substringAfterLast('/').toLong() > nowSec }
}

/** Whether a thunderstorm or the tide has ended an alert for [spot] today, when none stands any more. */
fun announcedBefore(spot: Spot, nowSec: Long, sent: Set<String>): Boolean = sent.any { it.startsWith(onNowKey(spot, nowSec) + "/") }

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

/**
 * The title and the text of the alert, with speeds in the display [unit]. It can be read hours
 * after it came, so it tells times by the clock: the spot's own, marked "there" when the
 * [phone]'s is another.
 */
fun onNowWords(o: OnNow, unit: String, nowSec: Long, phone: ZoneId = ZoneId.systemDefault()): Pair<String, String> {
    fun clock(sec: Long): String {
        val zone = spotZone(o.utcOffsetSec, sec * 1000, phone)
        return Instant.ofEpochSecond(sec).atZone(zone).format(CLOCK_FMT) + (if (zone == phone) "" else " there")
    }
    val parts = ArrayList<String>()
    parts += readingWords(o.station, o.estKn - (o.offsetKn ?: 0.0), unit, " at " + clock(o.station.epochSec)) + "."
    o.offsetKn?.let { parts += "Your sessions here ran ${speedWords(abs(it), unit)} $unit ${if (it > 0) "above" else "below"} this station." }
    if (o.stormGoneSec != null) parts += "A thunderstorm was forecast around ${clock(o.stormGoneSec)}. It may come late."
    if (o.stormSec != null) parts += "A thunderstorm is forecast around ${clock(o.stormSec)}: be off the water by ${clock(o.offSec!!)}."
    parts += if (o.lightLeftSec >= 86_400L) "The sun does not set today." else "The sun sets at ${clock(nowSec + o.lightLeftSec)}."
    if (o.lowTideSec != null) parts += "The tide is under this spot's limit from ${clock(o.lowTideSec)}."
    if (o.stormUnchecked) parts += "No forecast, so thunderstorms were not checked."
    if (o.tideUnchecked) parts += "The tide was not checked."
    if (slightlyOffshore(o.station.dirDeg, o.spot.seaBearing, o.spot.dirMask)) parts += "The wind blows slightly off the land."
    if (!o.spot.directionKnown) parts += "Beach direction not set: check it does not blow out to sea."
    parts += "A station reading, not the beach: check before you go."
    val dir = o.station.dirDeg?.let { " " + compass(it) } ?: ""
    return "${o.spot.name}: on now, about ${speedWords(o.estKn, unit)} $unit$dir" to parts.joinToString(" ")
}
