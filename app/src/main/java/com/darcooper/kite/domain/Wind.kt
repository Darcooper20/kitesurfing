package com.darcooper.kite.domain

import kotlin.math.abs
import kotlin.math.roundToInt

private val COMPASS = listOf(
    "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
    "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
)

fun compass(deg: Double): String = COMPASS[(((deg % 360 + 360) % 360) / 22.5).roundToInt() % 16]

fun compassToDeg(name: String): Int? = COMPASS.indexOf(name).takeIf { it >= 0 }?.let { (it * 22.5).roundToInt() }

val compassNames: List<String> get() = COMPASS

/** Arrow showing where the wind is blowing TO, given the direction it comes FROM. */
fun windArrow(fromDeg: Double): String {
    val arrows = listOf("↓", "↙", "←", "↖", "↑", "↗", "→", "↘")
    return arrows[(((fromDeg % 360 + 360) % 360) / 45).roundToInt() % 8]
}

/** Smallest angle between two bearings, 0..180. */
fun angleBetween(a: Double, b: Double): Double {
    val d = abs(a - b) % 360
    return if (d > 180) 360 - d else d
}

enum class ShoreRating(val label: String, val caution: Boolean) {
    ONSHORE("Onshore", false),
    CROSS_ONSHORE("Cross-onshore", false),
    CROSS_SHORE("Cross-shore", false),
    CROSS_OFFSHORE("Cross-offshore", true),
    OFFSHORE("Offshore", true),
}

/**
 * Rates wind direction against the beach.
 * [windFromDeg] is the direction the wind comes from; [seaBearing] is the bearing from the
 * beach out to sea. Wind coming from the sea bearing is dead onshore.
 */
fun shoreRating(windFromDeg: Double, seaBearing: Int): ShoreRating {
    val a = angleBetween(windFromDeg, seaBearing.toDouble())
    return when {
        a <= 30 -> ShoreRating.ONSHORE
        a <= 65 -> ShoreRating.CROSS_ONSHORE
        a <= 100 -> ShoreRating.CROSS_SHORE
        a <= 130 -> ShoreRating.CROSS_OFFSHORE
        else -> ShoreRating.OFFSHORE
    }
}

private val WIND_STOPS: List<Pair<Double, Long>> = listOf(
    0.0 to 0xFFDCE6EC, 6.0 to 0xFFB5E2F5, 10.0 to 0xFF7FD3E0, 13.0 to 0xFF6DD49A,
    16.0 to 0xFF9BDD5A, 19.0 to 0xFFE6E04A, 23.0 to 0xFFF6B33C, 27.0 to 0xFFF2793A,
    32.0 to 0xFFE8453C, 38.0 to 0xFFC23C9B, 45.0 to 0xFF8E3CC8,
)

/** Smooth colour scale for a wind speed in knots, as ARGB. Null (no data) is neutral grey. */
fun windColor(kn: Double?): Long {
    if (kn == null) return 0xFF5A6B77
    if (kn <= WIND_STOPS.first().first) return WIND_STOPS.first().second
    if (kn >= WIND_STOPS.last().first) return WIND_STOPS.last().second
    val hi = WIND_STOPS.indexOfFirst { it.first >= kn }
    val (k0, c0) = WIND_STOPS[hi - 1]
    val (k1, c1) = WIND_STOPS[hi]
    val t = (kn - k0) / (k1 - k0)
    fun ch(shift: Int): Long {
        val a = (c0 shr shift) and 0xFF
        val b = (c1 shr shift) and 0xFF
        return Math.round(a + (b - a) * t)
    }
    return (0xFFL shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Great-circle distance in kilometres. */
fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dp = p2 - p1
    val dl = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
    return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
}

/** How much the models disagree on wind speed right now. */
enum class Agreement(val label: String) { GOOD("Models agree"), FAIR("Some disagreement"), POOR("Models disagree") }

fun agreement(speedsKn: List<Double>): Agreement? {
    if (speedsKn.size < 2) return null
    val spread = speedsKn.max() - speedsKn.min()
    return when {
        spread <= 4 -> Agreement.GOOD
        spread <= 8 -> Agreement.FAIR
        else -> Agreement.POOR
    }
}
