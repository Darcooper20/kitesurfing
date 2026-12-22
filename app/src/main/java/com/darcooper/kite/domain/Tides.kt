package com.darcooper.kite.domain

data class TideEvent(val index: Double, val heightM: Double, val high: Boolean)

/**
 * Finds high and low water in an evenly spaced (hourly) sea level series.
 * A turning point is refined with a parabola through its three samples, so [TideEvent.index]
 * is fractional: 3.5 means half way between samples 3 and 4.
 */
fun tideEvents(levels: List<Double?>): List<TideEvent> {
    val out = ArrayList<TideEvent>()
    var i = 1
    while (i < levels.size - 1) {
        val a = levels[i - 1]
        val b = levels[i]
        // Walk over a flat top or bottom so it yields one event, not several.
        var j = i
        while (j < levels.size - 1 && levels[j + 1] != null && levels[j + 1] == b) j++
        val c = levels.getOrNull(j + 1)
        if (a != null && b != null && c != null) {
            val high = b > a && b > c
            val low = b < a && b < c
            if (high || low) {
                if (j == i) {
                    val denom = a - 2 * b + c
                    val shift = if (denom == 0.0) 0.0 else 0.5 * (a - c) / denom
                    out += TideEvent(i + shift, b - 0.25 * (a - c) * shift, high)
                } else {
                    out += TideEvent((i + j) / 2.0, b, high)
                }
            }
        }
        i = j + 1
    }
    return out
}

/**
 * Water level at [epochMs] from a table of highs and lows, by a half-cosine between the two
 * neighbouring turning points. This is the usual way to fill in a tide table; it is close for
 * regular tides and rougher where the tide is mixed or distorted by shallow water.
 */
fun tideLevelAt(points: List<com.darcooper.kite.data.TidePoint>, epochMs: Long): Double? {
    val after = points.indexOfFirst { it.epochMs >= epochMs }
    if (after <= 0) return null
    val a = points[after - 1]
    val b = points[after]
    val t = (epochMs - a.epochMs).toDouble() / (b.epochMs - a.epochMs)
    return a.heightM + (b.heightM - a.heightM) * (1 - kotlin.math.cos(Math.PI * t)) / 2
}

/**
 * The lowest level between [startMs] and [endMs] from hourly [levels] (epoch seconds to metres, in order), read off the
 * line between two hours at either end. Null when an hour in or around that time is missing.
 */
fun lowestLevel(levels: List<Pair<Long, Double>>, startMs: Long, endMs: Long): Double? {
    val from = startMs / 1000.0
    val to = endMs / 1000.0
    val near = levels.filter { it.first > from - 3600 && it.first < to + 3600 }
    if (near.isEmpty() || near.first().first > from || near.last().first < to || near.zipWithNext().any { (a, b) -> b.first - a.first > 3600 }) return null
    fun at(sec: Double): Double {
        val a = near.last { it.first <= sec }
        val b = near.first { it.first >= sec }
        return if (a.first == b.first) a.second else a.second + (b.second - a.second) * (sec - a.first) / (b.first - a.first)
    }
    return (listOf(at(from), at(to)) + near.filter { it.first > from && it.first < to }.map { it.second }).min()
}

/** The sea levels [sessions] sessions at a spot were ridden at, each at its lowest. */
data class RiddenTide(val lowM: Double, val highM: Double, val sessions: Int) {
    /** The lowest level as a tide limit: a whole tenth, rounded down so that the level that was ridden passes. */
    val limitM: Double get() = kotlin.math.floor(lowM * 10 + 1e-6) / 10
}

fun riddenTide(sessions: List<com.darcooper.kite.data.Session>, spotId: String): RiddenTide? {
    val at = sessions.filter { it.spotId == spotId }.mapNotNull { it.seaLevelM }
    return if (at.isEmpty()) null else RiddenTide(at.min(), at.max(), at.size)
}

fun riddenTideText(r: RiddenTide): String =
    if (r.sessions == 1) "Ridden here with the sea at %+.1f m (1 session).".format(r.lowM)
    else "Ridden here with the sea at %+.1f to %+.1f m (%d sessions, the lowest level of each).".format(r.lowM, r.highM, r.sessions)

/** How far either side of mean sea level a tide limit can be set, in metres: as far as the tide goes at the spot, and at least 1.5. */
fun tideReachM(levels: List<Double?>, limit: Double?): Double =
    kotlin.math.ceil(maxOf(1.5, (levels.filterNotNull() + listOfNotNull(limit)).maxOfOrNull { kotlin.math.abs(it) } ?: 0.0) * 2) / 2
