package com.darcooper.kite.domain

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The sun's height at which its upper edge touches the horizon, allowing for the bending of light in the air. */
private const val SUNSET_ALTITUDE_DEG = -0.833

/** Noon on 1 January 2000 UTC, the date the formulas count days from, as epoch seconds. */
private const val J2000_SEC = 946_728_000L

/**
 * The sun's height above the horizon in degrees at [epochSec], seen from [lat], [lon]. Uses the
 * short formulas of the Astronomical Almanac, good to a small fraction of a degree in this
 * century, which is far more than telling day from night needs.
 */
fun sunAltitudeDeg(lat: Double, lon: Double, epochSec: Long): Double {
    val n = (epochSec - J2000_SEC) / 86_400.0
    val meanLon = 280.460 + 0.9856474 * n
    val anomaly = Math.toRadians(357.528 + 0.9856003 * n)
    val eclLon = Math.toRadians(meanLon + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
    val tilt = Math.toRadians(23.439 - 0.0000004 * n)
    val rightAscension = atan2(cos(tilt) * sin(eclLon), cos(eclLon))
    val declination = asin(sin(tilt) * sin(eclLon))
    // Greenwich sidereal time in degrees, then the sun's hour angle at this longitude.
    val sidereal = 280.46061837 + 360.98564736629 * n
    val hourAngle = Math.toRadians(sidereal + lon) - rightAscension
    val phi = Math.toRadians(lat)
    return Math.toDegrees(asin(sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)))
}

fun sunIsUp(lat: Double, lon: Double, epochSec: Long): Boolean = sunAltitudeDeg(lat, lon, epochSec) > SUNSET_ALTITUDE_DEG

/** Minutes, to the nearest one, that are light of the hour from [startSec] on. */
fun lightMinutes(lat: Double, lon: Double, startSec: Long): Int {
    val endSec = startSec + 3600
    val lightFirst = sunIsUp(lat, lon, startSec)
    if (sunIsUp(lat, lon, endSec) == lightFirst) return if (lightFirst) 60 else 0
    // It rises or sets in between: close in on the second.
    var lo = startSec
    var hi = endSec
    while (hi - lo > 1) {
        val mid = (lo + hi) / 2
        if (sunIsUp(lat, lon, mid) == lightFirst) lo = mid else hi = mid
    }
    return ((if (lightFirst) hi - startSec else endSec - hi) / 60.0).roundToInt()
}

/** Seconds until sunset at a place: zero when the sun is already down, a whole day where it does not set. */
fun daylightLeftSec(lat: Double, lon: Double, nowSec: Long): Long {
    fun up(t: Long) = sunIsUp(lat, lon, t)
    if (!up(nowSec)) return 0
    val step = 300L
    var t = nowSec
    while (t - nowSec < 86_400L && up(t + step)) t += step
    if (t - nowSec >= 86_400L) return 86_400L
    // The sun sets between t and t + step: close in on the second.
    var lo = t
    var hi = t + step
    while (hi - lo > 1) {
        val mid = (lo + hi) / 2
        if (up(mid)) lo = mid else hi = mid
    }
    return hi - nowSec
}
