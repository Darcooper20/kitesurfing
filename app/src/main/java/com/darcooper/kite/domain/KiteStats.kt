package com.darcooper.kite.domain

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import kotlin.math.abs
import kotlin.math.max

/**
 * What the logged sessions say about one kite.
 * [lowKn] is where it starts to feel underpowered (power -1), [sweetKn] is ideal (power 0),
 * [highKn] is where it is fully powered up (power +1).
 */
data class KiteRange(
    val kiteId: String,
    val sessions: Int,
    val lowKn: Double?,
    val sweetKn: Double?,
    val highKn: Double?,
    val method: Method,
    /** One standard error of the ideal wind, in knots, when a line was fitted to 4 or more sessions. */
    val plusMinusKn: Double? = null,
) {
    /** How far to trust the range. */
    val confidence: String get() = when {
        method != Method.FIT -> "Low"
        plusMinusKn != null && plusMinusKn <= 2.0 && sessions >= 8 -> "High"
        plusMinusKn != null && plusMinusKn <= 4.0 && sessions >= 5 -> "Medium"
        else -> "Low"
    }

    enum class Method { FIT, OBSERVED, INSUFFICIENT }
}

/** Sessions needed, with at least this spread of wind, before a line is fitted. */
private const val MIN_FIT_SESSIONS = 3
private const val MIN_FIT_SPREAD_KN = 3.0

/** Used when all good sessions sit at one wind speed, so no width can be measured yet. */
private const val DEFAULT_HALF_WIDTH_KN = 4.0

/**
 * How much one session counts in the fit. A wind number copied from the forecast is a guess
 * at what the kite felt, and in gusty wind the average says less about the power in the kite,
 * so both count for less. The factors are judgement calls, not measured values.
 */
fun sessionWeight(s: Session): Double =
    (when (s.windSource) { "model" -> 0.6; "station" -> 0.85; else -> 1.0 }) * (if (s.gusty) 0.6 else 1.0)

/**
 * Learns a kite's range. With [board] set, only sessions on that board are used, as long as
 * there are at least [MIN_FIT_SESSIONS] of them; otherwise every session counts.
 */
fun learnRange(kiteId: String, all: List<Session>, board: String? = null): KiteRange {
    val mine = all.filter { it.kiteId == kiteId }
    val s = board?.let { b -> mine.filter { it.board == b } }?.takeIf { it.size >= MIN_FIT_SESSIONS } ?: mine
    if (s.isEmpty()) return KiteRange(kiteId, 0, null, null, null, KiteRange.Method.INSUFFICIENT)

    // Preferred: least squares line power = a + b * wind. More wind must mean more power,
    // so a flat or negative slope is rejected as noise.
    val spread = s.maxOf { it.windKn } - s.minOf { it.windKn }
    if (s.size >= MIN_FIT_SESSIONS && spread >= MIN_FIT_SPREAD_KN) {
        val sw = s.sumOf { sessionWeight(it) }
        val mx = s.sumOf { sessionWeight(it) * it.windKn } / sw
        val my = s.sumOf { sessionWeight(it) * it.power } / sw
        val sxx = s.sumOf { sessionWeight(it) * (it.windKn - mx) * (it.windKn - mx) }
        val sxy = s.sumOf { sessionWeight(it) * (it.windKn - mx) * (it.power - my) }
        val b = sxy / sxx
        if (b >= 0.05) {
            val a = my - b * mx
            // Scatter of the sessions about the line, turned into knots at the ideal point.
            val plusMinus = if (s.size >= 4) {
                val ssr = s.sumOf { val r = it.power - (a + b * it.windKn); sessionWeight(it) * r * r }
                val sigma = kotlin.math.sqrt(ssr / sw * s.size / (s.size - 2))
                sigma / b / kotlin.math.sqrt(s.size.toDouble())
            } else null
            return KiteRange(
                kiteId, s.size,
                lowKn = max(0.0, (-1 - a) / b),
                sweetKn = max(0.0, -a / b),
                highKn = max(0.0, (1 - a) / b),
                method = KiteRange.Method.FIT,
                plusMinusKn = plusMinus,
            )
        }
    }

    // Fallback: the span of sessions that felt acceptable.
    val good = s.filter { abs(it.power) <= 1 }
    if (good.isEmpty()) return KiteRange(kiteId, s.size, null, null, null, KiteRange.Method.INSUFFICIENT)
    val ideal = good.filter { it.power == 0 }
    val sweet = (ideal.ifEmpty { good }).map { it.windKn }.average()
    return KiteRange(
        kiteId, s.size,
        lowKn = good.minOf { it.windKn },
        sweetKn = sweet,
        highKn = good.maxOf { it.windKn },
        method = KiteRange.Method.OBSERVED,
    )
}

/** Expected power feel (-2..+2 scale, unclamped) for this kite at [windKn], or null if unknown. */
fun predictedPower(range: KiteRange, windKn: Double): Double? {
    val sweet = range.sweetKn ?: return null
    val low = range.lowKn ?: sweet
    val high = range.highKn ?: sweet
    return if (windKn < sweet) {
        val w = (sweet - low).takeIf { it > 0.5 } ?: DEFAULT_HALF_WIDTH_KN
        -(sweet - windKn) / w
    } else {
        val w = (high - sweet).takeIf { it > 0.5 } ?: DEFAULT_HALF_WIDTH_KN
        (windKn - sweet) / w
    }
}

data class KiteSuitability(
    val kite: Kite,
    val range: KiteRange,
    val predictedPower: Double?,
    /** 100 is ideal, 50 is the edge of the usable range, 0 is unusable. Null means no data. */
    val score: Int?,
    val label: String,
)

fun powerLabel(p: Double): String = when {
    p < -1.5 -> "Far too small"
    p < -0.5 -> "Underpowered"
    p <= 0.5 -> "Ideal"
    p <= 1.5 -> "Powered up"
    else -> "Overpowered"
}

val powerChoices: List<Pair<Int, String>> = listOf(
    -2 to "Far too small",
    -1 to "Underpowered",
    0 to "Ideal",
    1 to "Powered up",
    2 to "Overpowered",
)

/** Ranks the quiver for a wind speed, best first. Kites with no data sort last. */
fun rankKites(kites: List<Kite>, sessions: List<Session>, windKn: Double, board: String? = null): List<KiteSuitability> =
    kites.map { k ->
        val r = learnRange(k.id, sessions, board)
        val p = predictedPower(r, windKn)
        val score = p?.let { (100 - 50 * abs(it)).toInt().coerceIn(0, 100) }
        KiteSuitability(k, r, p, score, p?.let(::powerLabel) ?: "No sessions yet")
    }.sortedWith(
        compareByDescending<KiteSuitability> { it.score ?: -1 }
            // Among kites that all score zero, the least wrong one comes first.
            .thenBy { it.predictedPower?.let(::abs) ?: Double.MAX_VALUE }
            .thenBy { it.kite.sizeM2 }
    )
