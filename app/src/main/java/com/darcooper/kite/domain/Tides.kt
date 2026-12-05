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
