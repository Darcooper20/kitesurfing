package com.darcooper.kite.domain

import kotlin.math.abs
import kotlin.math.roundToInt

private val COMPASS = listOf(
    "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
    "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
)

fun compass(deg: Double): String = COMPASS[sectorOf(deg)]

fun compassToDeg(name: String): Int? = COMPASS.indexOf(name).takeIf { it >= 0 }?.let { (it * 22.5).roundToInt() }

val compassNames: List<String> get() = COMPASS

/** Smallest angle between two bearings, 0..180. */
fun angleBetween(a: Double, b: Double): Double {
    val d = abs(a - b) % 360
    return if (d > 180) 360 - d else d
}

enum class ShoreRating(val label: String, val caution: Boolean) {
    ONSHORE("Onshore", false),
    CROSS_ONSHORE("Cross-onshore", false),
    CROSS_SHORE("Cross-shore", false),
    /** Just off the land. Beach directions and forecasts are each good to about 10 degrees, so this is no plain no. It scores low and is said. */
    SLIGHTLY_OFFSHORE("Slightly offshore", false),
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
        a <= 115 -> ShoreRating.SLIGHTLY_OFFSHORE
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

// ---- A spot's own list of working directions --------------------------------------------------

/** Every one of the 16 compass sectors, as a mask with one bit each: bit 0 is N, bit 4 is E. */
const val ALL_SECTORS = 0xFFFF

/** Index 0..15 of the 16-point compass sector that [deg] falls in: 0 is N, 4 is E, 8 is S. */
fun sectorOf(deg: Double): Int = (((deg % 360 + 360) % 360) / 22.5).roundToInt() % 16

/** The sector under a touch [dx] to the right of and [dy] below the centre of a compass rose. */
fun sectorAt(dx: Float, dy: Float): Int = sectorOf(Math.toDegrees(kotlin.math.atan2(dx.toDouble(), -dy.toDouble())))

/** A mask of the named compass points ("S", "SSW"). Names that are not compass points are ignored. */
fun maskOf(vararg names: String): Int = names.fold(0) { m, n -> COMPASS.indexOf(n).let { if (it >= 0) m or (1 shl it) else m } }

fun maskHas(mask: Int, deg: Double): Boolean = mask and (1 shl sectorOf(deg)) != 0

/**
 * Whether wind from [dirDeg] suits a spot, or null when that cannot be judged. A spot's own list
 * of working directions ([dirMask]) decides when it has one, even for a direction that blows out
 * to sea: whoever made the list knows the spot. Without a list the beach direction decides, and
 * wind blowing out to sea does not work.
 */
fun directionWorks(dirDeg: Double?, seaBearing: Int?, dirMask: Int?): Boolean? = when {
    dirDeg == null -> null
    dirMask != null && dirMask and ALL_SECTORS != 0 -> maskHas(dirMask, dirDeg)
    seaBearing != null -> !shoreRating(dirDeg, seaBearing).caution
    else -> null
}

/** Whether wind can be judged by its direction at this spot: by its own list of directions, or by the way the beach faces. */
val com.darcooper.kite.data.Spot.directionKnown: Boolean get() = seaBearing != null || (dirMask ?: 0) and ALL_SECTORS != 0

/** The directions in [mask] in words, clockwise from north, neighbours joined: "NE, S to WSW". */
fun maskText(mask: Int): String {
    if (mask and ALL_SECTORS == ALL_SECTORS) return "any direction"
    return sectorRuns(mask).joinToString(", ") { (start, n) ->
        if (n == 1) COMPASS[start] else COMPASS[start] + " to " + COMPASS[(start + n - 1) % 16]
    }
}

/** Whether wind from [dirDeg] comes just off the land at a spot whose own list does not settle it. */
fun slightlyOffshore(dirDeg: Double?, seaBearing: Int?, dirMask: Int?): Boolean =
    dirDeg != null && seaBearing != null && (dirMask ?: 0) and ALL_SECTORS == 0 && shoreRating(dirDeg, seaBearing) == ShoreRating.SLIGHTLY_OFFSHORE

/** The directions that do not blow out to sea from a beach facing [seaBearing], not even slightly: a starting point for a spot's list. */
fun maskFromBeach(seaBearing: Int): Int =
    (0..15).fold(0) { m, i -> if (shoreRating(i * 22.5, seaBearing) > ShoreRating.CROSS_SHORE) m else m or (1 shl i) }

/** How many sessions were logged at the spot in each sector, for sessions that recorded a direction. */
fun riddenSectors(sessions: List<com.darcooper.kite.data.Session>, spotId: String): Map<Int, Int> =
    sessions.filter { it.spotId == spotId }.mapNotNull { it.dirDeg }.groupingBy { sectorOf(it.toDouble()) }.eachCount()

/** Runs of neighbouring sectors in [mask] as (first sector, how many), clockwise from north. The full circle is one run. */
fun sectorRuns(mask: Int): List<Pair<Int, Int>> {
    val m = mask and ALL_SECTORS
    if (m == 0) return emptyList()
    if (m == ALL_SECTORS) return listOf(0 to 16)
    fun has(i: Int) = m and (1 shl Math.floorMod(i, 16)) != 0
    return (0..15).filter { has(it) && !has(it - 1) }.map { start ->
        var n = 1
        while (has(start + n)) n++
        start to n
    }
}

/** The ridden sectors in words, clockwise from north: "S once, SW twice, W 3 times". */
fun riddenText(ridden: Map<Int, Int>): String = ridden.toSortedMap().entries.joinToString(", ") { (i, n) ->
    COMPASS[Math.floorMod(i, 16)] + " " + when (n) { 1 -> "once"; 2 -> "twice"; else -> "$n times" }
}

/** The few words shown beside a spot's wind about its direction, and whether they are a warning. */
data class DirNote(val text: String, val caution: Boolean)

/**
 * What to say about wind from [dirDeg] at a spot, or null when nothing is known. A direction left
 * off the spot's list is a warning. One on the list is not, even when it blows out to sea, but
 * it still says so.
 */
fun dirNote(dirDeg: Double?, seaBearing: Int?, dirMask: Int?): DirNote? {
    if (dirDeg == null) return null
    val shore = seaBearing?.let { shoreRating(dirDeg, it) }
    val listed = dirMask?.takeIf { it and ALL_SECTORS != 0 }?.let { maskHas(it, dirDeg) }
    return when (listed) {
        null -> shore?.let { DirNote(it.label, it.caution) }
        false -> DirNote(if (shore != null) "${shore.label}, not a working direction" else "Not a working direction", true)
        true -> when {
            shore == null -> DirNote("Working direction", false)
            shore.caution -> DirNote("${shore.label}, marked as working", false)
            else -> DirNote(shore.label, false)
        }
    }
}
