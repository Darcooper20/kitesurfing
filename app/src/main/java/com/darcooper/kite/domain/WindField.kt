package com.darcooper.kite.domain

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A regular lat/lon grid snapped to multiples of [stepDeg], so that panning the map reuses
 * nodes already fetched. Node (ix, iy) sits at lon = (i0 + ix) * step, lat = (j0 + iy) * step,
 * with iy increasing northwards.
 */
data class GridSpec(val stepDeg: Double, val i0: Int, val j0: Int, val nx: Int, val ny: Int) {
    val west get() = i0 * stepDeg
    val south get() = j0 * stepDeg
    val east get() = (i0 + nx - 1) * stepDeg
    val north get() = (j0 + ny - 1) * stepDeg
    fun lon(ix: Int) = (i0 + ix) * stepDeg
    fun lat(iy: Int) = (j0 + iy) * stepDeg
    fun key(ix: Int, iy: Int) = NodeKey(stepDeg, i0 + ix, j0 + iy)
}

data class NodeKey(val stepDeg: Double, val i: Int, val j: Int)

/** Grid steps to choose from. Finer than 0.125 degrees adds nothing: the models are coarser. */
private val STEPS = listOf(0.125, 0.25, 0.5, 1.0, 2.0, 4.0, 8.0)
private const val MAX_NODES = 42

/** Picks the finest grid that covers the box in a modest number of nodes. Null across the date line. */
fun gridFor(south: Double, west: Double, north: Double, east: Double): GridSpec? {
    if (east <= west || north <= south) return null
    for (step in STEPS) {
        val i0 = floor(west / step).toInt()
        val j0 = floor(south.coerceAtLeast(-85.0) / step).toInt()
        val nx = ceil(east / step).toInt() - i0 + 1
        val ny = ceil(north.coerceAtMost(85.0) / step).toInt() - j0 + 1
        if (nx >= 2 && ny >= 2 && nx * ny <= MAX_NODES) return GridSpec(step, i0, j0, nx, ny)
    }
    return null
}

/** Hourly wind at one grid node. [startHour] is hours since the Unix epoch for index 0. */
class NodeSeries(
    val startHour: Long, val speedKn: List<Double?>, val dirDeg: List<Double?>, val fetchedAtMs: Long,
    val gustKn: List<Double?> = emptyList(), val rainMm: List<Double?> = emptyList(),
) {
    fun speedAt(epochHour: Long): Double? = speedKn.getOrNull((epochHour - startHour).toInt())
    fun gustAt(epochHour: Long): Double? = gustKn.getOrNull((epochHour - startHour).toInt())
    fun rainAt(epochHour: Long): Double? = rainMm.getOrNull((epochHour - startHour).toInt())

    /** Eastward and northward components of where the air is moving to, in knots. */
    fun uv(epochHour: Long): Pair<Double, Double>? {
        val k = (epochHour - startHour).toInt()
        val s = speedKn.getOrNull(k) ?: return null
        val d = dirDeg.getOrNull(k) ?: return null
        val r = Math.toRadians(d)
        return -s * sin(r) to -s * cos(r)
    }
}

/** Wind components on a [GridSpec] for one hour, row-major from the south-west node. */
class WindField(val grid: GridSpec, val u: DoubleArray, val v: DoubleArray) {
    /** Bilinear sample as (u, v) in knots, or null outside the grid. */
    fun sample(lat: Double, lon: Double): Pair<Double, Double>? {
        val fx = (lon - grid.west) / grid.stepDeg
        val fy = (lat - grid.south) / grid.stepDeg
        if (fx < 0 || fy < 0 || fx > grid.nx - 1 || fy > grid.ny - 1) return null
        val x0 = fx.toInt().coerceAtMost(grid.nx - 2)
        val y0 = fy.toInt().coerceAtMost(grid.ny - 2)
        val tx = fx - x0
        val ty = fy - y0
        fun at(a: DoubleArray, x: Int, y: Int) = a[y * grid.nx + x]
        fun mix(a: DoubleArray) =
            (at(a, x0, y0) * (1 - tx) + at(a, x0 + 1, y0) * tx) * (1 - ty) +
                (at(a, x0, y0 + 1) * (1 - tx) + at(a, x0 + 1, y0 + 1) * tx) * ty
        return mix(u) to mix(v)
    }

    fun speed(lat: Double, lon: Double): Double? = sample(lat, lon)?.let { (a, b) -> sqrt(a * a + b * b) }
}

/** Builds the field for [epochHour], or null while any node is still missing. */
fun buildField(grid: GridSpec, nodes: Map<NodeKey, NodeSeries>, epochHour: Long): WindField? {
    val u = DoubleArray(grid.nx * grid.ny)
    val v = DoubleArray(grid.nx * grid.ny)
    for (iy in 0 until grid.ny) for (ix in 0 until grid.nx) {
        val (a, b) = nodes[grid.key(ix, iy)]?.uv(epochHour) ?: return null
        u[iy * grid.nx + ix] = a
        v[iy * grid.nx + ix] = b
    }
    return WindField(grid, u, v)
}

/** One quantity (gusts, rain, wave height) on a [GridSpec] for one hour. NaN marks a node with no value. */
class ScalarField(val grid: GridSpec, val values: DoubleArray) {
    /** Bilinear sample, or null outside the grid or next to a node with no value (such as land for waves). */
    fun sample(lat: Double, lon: Double): Double? {
        val fx = (lon - grid.west) / grid.stepDeg
        val fy = (lat - grid.south) / grid.stepDeg
        if (fx < 0 || fy < 0 || fx > grid.nx - 1 || fy > grid.ny - 1) return null
        val x0 = fx.toInt().coerceAtMost(grid.nx - 2)
        val y0 = fy.toInt().coerceAtMost(grid.ny - 2)
        val tx = fx - x0
        val ty = fy - y0
        fun at(x: Int, y: Int) = values[y * grid.nx + x]
        val a = at(x0, y0); val b = at(x0 + 1, y0); val c = at(x0, y0 + 1); val d = at(x0 + 1, y0 + 1)
        // Next to missing nodes, fall back to the nearest one so coasts are not eaten away.
        if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) {
            val near = at(if (tx < 0.5) x0 else x0 + 1, if (ty < 0.5) y0 else y0 + 1)
            return if (near.isNaN()) null else near
        }
        return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty
    }
}

/** Builds a scalar field from per-node values. Null when no node has a value at all. */
fun <T> buildScalar(grid: GridSpec, nodes: Map<NodeKey, T>, pick: (T) -> Double?): ScalarField? {
    val v = DoubleArray(grid.nx * grid.ny) { Double.NaN }
    var any = false
    for (iy in 0 until grid.ny) for (ix in 0 until grid.nx) {
        val x = nodes[grid.key(ix, iy)]?.let(pick) ?: continue
        v[iy * grid.nx + ix] = x
        any = true
    }
    return if (any) ScalarField(grid, v) else null
}

/** Hourly wave height at one grid node, from the marine model. Null over land. */
class WaveSeries(val startHour: Long, val heightM: List<Double?>, val fetchedAtMs: Long) {
    fun at(epochHour: Long): Double? = heightM.getOrNull((epochHour - startHour).toInt())
}

/** What the map's colour wash shows. Streaks always show the average wind. */
enum class Wash(val label: String, val unit: String) {
    WIND("Wind", "kn"), GUST("Gusts", "kn"), RAIN("Rain", "mm/h"), WAVE("Waves", "m")
}

/** Colour for rain rate in mm per hour, or null for dry. */
fun rainColor(mm: Double): Long? = when {
    mm < 0.1 -> null
    mm < 0.5 -> 0xFF9BD3FF
    mm < 1.5 -> 0xFF4FA3F7
    mm < 4.0 -> 0xFF2F6FE0
    mm < 10.0 -> 0xFF7B3FD0
    else -> 0xFFD03FB0
}

/** Colour for wave height in metres. */
fun waveColor(m: Double): Long = when {
    m < 0.3 -> 0xFFBFE9F5
    m < 0.6 -> 0xFF7FD3E8
    m < 1.0 -> 0xFF4FC3A0
    m < 1.5 -> 0xFFE6E04A
    m < 2.5 -> 0xFFF6A03C
    m < 4.0 -> 0xFFE8453C
    else -> 0xFFB03FC0
}
