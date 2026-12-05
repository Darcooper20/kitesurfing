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
