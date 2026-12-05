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

/** Colour bucket for a wind speed in knots, as ARGB. */
fun windColor(kn: Double?): Long = when {
    kn == null -> 0xFFEEEEEE
    kn < 8 -> 0xFFE3F2FD
    kn < 12 -> 0xFFB3E5FC
    kn < 16 -> 0xFFA5D6A7
    kn < 20 -> 0xFF66BB6A
    kn < 25 -> 0xFFFFEE58
    kn < 30 -> 0xFFFFA726
    kn < 35 -> 0xFFEF5350
    else -> 0xFFAB47BC
}
