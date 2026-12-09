package com.darcooper.kite.domain

import java.time.LocalDateTime
import java.time.ZoneOffset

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
