package com.darcooper.kite.domain

import com.darcooper.kite.data.Session
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** One wind reading at a moment: a station report or one forecast hour. */
data class WindSample(val epochSec: Long, val kn: Double, val gustKn: Double?, val dirDeg: Double?)

/** Wind over a timed session: the average, the range it moved in and the strongest gust. */
data class WindowWind(val kn: Double, val gustKn: Double?, val dirDeg: Double?, val samples: Int, val minKn: Double, val maxKn: Double)

/**
 * Wind across a session from the readings that fall inside it. Stations report every 30 to 60
 * minutes and forecasts are hourly, so readings up to [padSec] either side count too; without
 * that a short session would catch none. Null when there is no reading at all.
 */
fun windowWind(samples: List<WindSample>, startMs: Long, endMs: Long, padSec: Long = 1800): WindowWind? {
    val a = startMs / 1000 - padSec
    val b = endMs / 1000 + padSec
    val inside = samples.filter { it.epochSec in a..b }
    if (inside.isEmpty()) return null
    val gusts = inside.mapNotNull { it.gustKn }
    return WindowWind(
        kn = inside.map { it.kn }.average(),
        gustKn = gusts.maxOrNull(),
        dirDeg = meanDirection(inside.mapNotNull { it.dirDeg }),
        samples = inside.size,
        minKn = inside.minOf { it.kn },
        maxKn = inside.maxOf { it.kn },
    )
}

/** Where a session's wind figure came from when it was taken from the forecast. */
fun forecastDetail(w: WindowWind): String = "Forecast average over ${w.samples} h" + spread(w)

/** The same when it came from a station that is [away] from the spot. */
fun stationDetail(w: WindowWind, station: String, away: String): String =
    (if (w.samples == 1) "1 reading" else "${w.samples} readings") + " at $station, $away from the spot" + spread(w)

/** How far the wind moved, when there is more than one reading to tell by. */
private fun spread(w: WindowWind): String {
    val low = w.minKn.roundToInt()
    val high = w.maxKn.roundToInt()
    return if (w.samples == 1) "" else if (low == high) " ($low kn throughout)" else " ($low to $high kn)"
}

/** Begins the note that a figure from a source was moved to what the user's own readings at the spot had shown. */
const val ADJUSTED = "Adjusted"

/**
 * A session logged when the app still went by the forecast over the land beside a spot, given the
 * one over the water, [sea], for the same hours. Where that was also the session's own wind
 * figure it follows, unless your readings had moved it to what the beach gets.
 */
fun overWater(s: Session, sea: WindowWind): Session {
    val read = s.copy(modelKn = sea.kn, modelOverWater = true)
    if (s.windSource != "model" || ADJUSTED in s.windDetail) return read
    return read.copy(
        windKn = sea.kn.roundToInt().coerceAtLeast(1).toDouble(), gustKn = sea.gustKn?.roundToInt()?.toDouble(), dirDeg = sea.dirDeg?.roundToInt() ?: s.dirDeg,
        windDetail = "${forecastDetail(sea)}, read again over the water. Over land it was ${s.windKn.roundToInt()} kn.",
    )
}

/** Hourly forecast values as samples, so a forecast and a station can be averaged the same way. */
fun forecastSamples(
    times: List<String>, utcOffsetSec: Int, speedKn: List<Double?>, gustKn: List<Double?>, dirDeg: List<Double?>,
): List<WindSample> = times.indices.mapNotNull { i ->
    val kn = speedKn.getOrNull(i) ?: return@mapNotNull null
    val t = runCatching { LocalDateTime.parse(times[i]).toEpochSecond(ZoneOffset.ofTotalSeconds(utcOffsetSec)) }.getOrNull() ?: return@mapNotNull null
    WindSample(t, kn, gustKn.getOrNull(i), dirDeg.getOrNull(i))
}

/** "45 min", "2 h 05". */
fun fmtDuration(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(0)
    return if (min < 60) "$min min" else "%d h %02d".format(min / 60, min % 60)
}
