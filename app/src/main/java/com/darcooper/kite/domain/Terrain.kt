package com.darcooper.kite.domain

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/** Web Mercator tile arithmetic. */
object TileMath {
    fun tileX(lon: Double, z: Int): Int = floor(fracX(lon) * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    fun tileY(lat: Double, z: Int): Int = floor(fracY(lat) * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    fun tileLon(x: Int, z: Int): Double = x.toDouble() / (1 shl z) * 360.0 - 180.0
    fun tileLat(y: Int, z: Int): Double = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * y / (1 shl z)))))

    /** Position across the world map, 0 at 180 W to 1 at 180 E. */
    fun fracX(lon: Double): Double = (lon + 180.0) / 360.0

    /** Position down the world map, 0 at the top. */
    fun fracY(lat: Double): Double = (1 - asinh(tan(Math.toRadians(lat))) / PI) / 2

    /** Terrarium encoding: metres = R * 256 + G + B / 256 - 32768, from an ARGB pixel. */
    fun terrariumMetres(argb: Int): Float {
        val r = argb shr 16 and 0xFF
        val g = argb shr 8 and 0xFF
        val b = argb and 0xFF
        return r * 256f + g + b / 256f - 32768f
    }
}

/** Ground heights in metres on a Web Mercator pixel grid, row 0 at the north edge. */
class ElevationGrid(
    val w: Int, val h: Int, val metres: FloatArray,
    val north: Double, val south: Double, val west: Double, val east: Double,
) {
    private val yTop = TileMath.fracY(north)
    private val ySpan = TileMath.fracY(south) - yTop

    /** Ground distance covered by one pixel, at the middle of the grid. */
    val metresPerPx: Double = (east - west) * 111_320.0 * cos(Math.toRadians((north + south) / 2)) / w

    fun px(lon: Double): Double = (lon - west) / (east - west) * w
    fun py(lat: Double): Double = (TileMath.fracY(lat) - yTop) / ySpan * h
    fun at(x: Int, y: Int): Float = metres[y * w + x]

    /**
     * Height of the water surface: sea level where the grid reaches the sea, otherwise the
     * lowest ground in view, which on a lake or river is the flattened water surface.
     */
    val waterLevel: Float by lazy {
        var sea = 0
        var lo = Float.MAX_VALUE
        for (v in metres) { if (v <= 0f) sea++; if (v < lo) lo = v }
        if (sea >= metres.size / 50) 0f else lo
    }

    fun isWater(x: Int, y: Int): Boolean = at(x, y) <= waterLevel + WATER_TOLERANCE_M

    companion object { const val WATER_TOLERANCE_M = 0.3f }
}

/** Where a point sits relative to the shoreline, measured on the height data. */
data class ShoreFix(
    /** Bearing from the point towards open water, or null when it cannot be told. */
    val seaBearing: Int?,
    val onWater: Boolean,
    /** Distance to the nearest change between land and water, in metres. Null if none in range. */
    val shorelineM: Double?,
)

/**
 * Works out which way a beach faces by looking at where the water is within [radiusM] of the
 * point. The answer is the average direction to the water cells, so on a straight beach it is
 * square to the shore. On a spit, in a narrow inlet or beside a river it can be well off.
 */
fun shoreFix(g: ElevationGrid, lat: Double, lon: Double, radiusM: Double = 1200.0): ShoreFix {
    val cx = g.px(lon).roundToInt()
    val cy = g.py(lat).roundToInt()
    if (cx !in 0 until g.w || cy !in 0 until g.h) return ShoreFix(null, false, null)
    val r = (radiusM / g.metresPerPx).roundToInt().coerceAtLeast(2)
    val here = g.isWater(cx, cy)
    var e = 0.0; var n = 0.0; var water = 0; var total = 0
    var nearest = Double.MAX_VALUE
    for (dy in -r..r) for (dx in -r..r) {
        val x = cx + dx; val y = cy + dy
        if (x !in 0 until g.w || y !in 0 until g.h) continue
        val d = sqrt((dx * dx + dy * dy).toDouble())
        if (d > r || d == 0.0) continue
        total++
        val wet = g.isWater(x, y)
        if (wet) { water++; e += dx / d; n += -dy / d }
        if (wet != here && d < nearest) nearest = d
    }
    val frac = if (total == 0) 0.0 else water.toDouble() / total
    // The summed direction is weak when water surrounds the point or barely touches the circle.
    val strength = if (water == 0) 0.0 else sqrt(e * e + n * n) / water
    val bearing = if (frac in 0.05..0.9 && strength > 0.25) {
        ((Math.toDegrees(atan2(e, n)) + 360) % 360).roundToInt() % 360
    } else null
    return ShoreFix(bearing, here, if (nearest == Double.MAX_VALUE) null else nearest * g.metresPerPx)
}

/** Sheltered water downwind of high ground, on a grid [stride] times coarser than the heights. */
class ShadowMask(val w: Int, val h: Int, val strength: FloatArray, val stride: Int) {
    /** Share of the water cells with any shelter, 0 to 1. */
    val shelteredShare: Double get() {
        var wet = 0; var hit = 0
        for (v in strength) { if (v >= 0f) wet++; if (v > 0f) hit++ }
        return if (wet == 0) 0.0 else hit.toDouble() / wet
    }
}

/**
 * Estimates wind shadow on the water for wind from [windFromDeg].
 *
 * Each water cell looks upwind. Ground that stands [H] metres above the water shelters the
 * cell fully when it is within [FULL_SHADOW_H] times H, fading to nothing at [NO_SHADOW_H]
 * times H. Those ratios are a rule of thumb from windbreak studies, not a flow simulation:
 * real shadows also depend on how steep and how wide the obstacle is and on how stable the
 * air is. Buildings and trees are mostly missing from the height data.
 *
 * Cells that are land hold -1, water cells hold shelter strength 0 to 1.
 */
fun windShadow(g: ElevationGrid, windFromDeg: Double, stride: Int = 2, maxReachM: Double = 4000.0): ShadowMask {
    val w = g.w / stride
    val h = g.h / stride
    val out = FloatArray(w * h)
    val rad = Math.toRadians(windFromDeg)
    // Unit step towards where the wind comes from. Screen y grows southwards.
    val ux = sin(rad)
    val uy = -cos(rad)
    val level = g.waterLevel
    val mpp = g.metresPerPx
    val maxSteps = (maxReachM / mpp).toInt()
    for (j in 0 until h) for (i in 0 until w) {
        val x0 = i * stride; val y0 = j * stride
        if (!g.isWater(x0, y0)) { out[j * w + i] = -1f; continue }
        var best = 0f
        var k = 1
        while (k <= maxSteps) {
            val x = (x0 + ux * k).roundToInt()
            val y = (y0 + uy * k).roundToInt()
            if (x !in 0 until g.w || y !in 0 until g.h) break
            val rise = g.at(x, y) - level
            if (rise >= MIN_OBSTACLE_M) {
                val ratio = (k * mpp / rise).toFloat()
                val s = ((NO_SHADOW_H - ratio) / (NO_SHADOW_H - FULL_SHADOW_H)).coerceIn(0f, 1f)
                if (s > best) { best = s; if (best >= 1f) break }
            }
            // Fine steps close in, coarser further out where the ratio changes slowly.
            k += if (k < 40) 1 else 2
        }
        out[j * w + i] = best
    }
    return ShadowMask(w, h, out, stride)
}

const val FULL_SHADOW_H = 8f
const val NO_SHADOW_H = 25f
const val MIN_OBSTACLE_M = 3f
