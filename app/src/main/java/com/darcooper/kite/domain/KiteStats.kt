package com.darcooper.kite.domain

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import kotlin.math.abs

/**
 * What the logged sessions say about one kite.
 * [lowKn] is where it starts to feel underpowered (power -1), [sweetKn] is ideal (power 0),
 * [highKn] is where it is fully powered up (power +1). A limit no session has felt yet
 * ([lowFelt], [highFelt]) is drawn at most [EDGE_KN] past the wind that was ridden.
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
    /** Which sessions the range was learned from. */
    val scope: Scope = Scope.ALL,
    /** Whether a session felt underpowered, and whether one felt powered up. */
    val lowFelt: Boolean = false,
    val highFelt: Boolean = false,
    /** Power gained for each knot, along the fitted line. */
    val perKn: Double? = null,
    /** From the lightest to the strongest wind that felt ideal. */
    val idealKn: ClosedFloatingPointRange<Double>? = null,
) {
    /** True when the range comes only from sessions at the spot that was asked for. */
    val atSpot: Boolean get() = scope == Scope.SPOT || scope == Scope.SPOT_BOARD

    enum class Scope { SPOT_BOARD, SPOT, BOARD, ALL }

    /** How far to trust the range. Both limits have to be known for it to be trusted highly. */
    val confidence: String get() = when {
        method != Method.FIT -> "Low"
        plusMinusKn != null && plusMinusKn <= 2.0 && sessions >= 8 && lowFelt && highFelt -> "High"
        plusMinusKn != null && plusMinusKn <= 4.0 && sessions >= 5 -> "Medium"
        else -> "Low"
    }

    enum class Method { FIT, OBSERVED, INSUFFICIENT }
}

/** Sessions needed, with at least this spread of wind, before a line is fitted. */
const val MIN_FIT_SESSIONS = 3
private const val MIN_FIT_SPREAD_KN = 3.0

/** Knots between a kite's ideal wind and either limit, used until its sessions can tell. A judgement call. */
private const val DEFAULT_HALF_WIDTH_KN = 4.0

/** How far past the ridden wind a limit may be drawn that no session has felt yet. The fitted line itself can run on into a gale. A judgement call. */
const val EDGE_KN = 2.0

/**
 * How much one session counts in the fit. A wind number copied from the forecast is a guess
 * at what the kite felt, and in gusty wind the average says less about the power in the kite,
 * so both count for less. The factors are judgement calls, not measured values.
 */
fun sessionWeight(s: Session): Double =
    (when (s.windSource) { "model" -> 0.6; "station" -> 0.85; else -> 1.0 }) * (if (s.gusty) 0.6 else 1.0)

/**
 * The sessions a kite's range is learned from. The narrowest group asked for that has at least
 * [MIN_FIT_SESSIONS] wins: this spot on this board, then this spot, then this board, then
 * everything. The same kite can need different wind at different spots (flat water against
 * chop, steady wind against gusty), so a spot's own sessions are preferred once there are enough.
 */
fun rangeSessions(kiteId: String, all: List<Session>, board: String? = null, spotId: String? = null): Pair<List<Session>, KiteRange.Scope> {
    val mine = all.filter { it.kiteId == kiteId }
    val here = spotId?.let { id -> mine.filter { it.spotId == id } }
    val hereOnBoard = if (here != null && board != null) here.filter { it.board == board } else null
    val onBoard = board?.let { b -> mine.filter { it.board == b } }
    return when {
        hereOnBoard != null && hereOnBoard.size >= MIN_FIT_SESSIONS -> hereOnBoard to KiteRange.Scope.SPOT_BOARD
        here != null && here.size >= MIN_FIT_SESSIONS -> here to KiteRange.Scope.SPOT
        onBoard != null && onBoard.size >= MIN_FIT_SESSIONS -> onBoard to KiteRange.Scope.BOARD
        else -> mine to KiteRange.Scope.ALL
    }
}

/** Learns a kite's range from the sessions [rangeSessions] picks. */
fun learnRange(kiteId: String, all: List<Session>, board: String? = null, spotId: String? = null): KiteRange {
    val (s, scope) = rangeSessions(kiteId, all, board, spotId)
    return fitRange(kiteId, s).copy(scope = scope)
}

private fun fitRange(kiteId: String, s: List<Session>): KiteRange {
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
            val lightest = s.minOf { it.windKn }
            val strongest = s.maxOf { it.windKn }
            val lowFelt = s.any { it.power <= -1 }
            val highFelt = s.any { it.power >= 1 }
            // The ideal wind lies among the sessions, or half a range past them when all were too light or all too strong.
            val sweet = (-a / b).coerceIn(
                if (s.any { it.power <= 0 }) lightest else lightest - DEFAULT_HALF_WIDTH_KN,
                if (s.any { it.power >= 0 }) strongest else strongest + DEFAULT_HALF_WIDTH_KN,
            )
            val ideal = s.filter { it.power == 0 }.map { it.windKn }
            return KiteRange(
                kiteId, s.size,
                lowKn = ((-1 - a) / b).coerceIn(if (lowFelt) minOf(lightest, sweet) else minOf(lightest, sweet) - EDGE_KN, sweet).coerceAtLeast(0.0),
                sweetKn = sweet.coerceAtLeast(0.0),
                highKn = ((1 - a) / b).coerceIn(sweet, if (highFelt) maxOf(strongest, sweet) else maxOf(strongest, sweet) + EDGE_KN).coerceAtLeast(0.0),
                method = KiteRange.Method.FIT,
                plusMinusKn = plusMinus,
                lowFelt = lowFelt, highFelt = highFelt,
                perKn = b, idealKn = if (ideal.isEmpty()) null else ideal.min()..ideal.max(),
            )
        }
    }

    // Fallback: the span of sessions that felt acceptable.
    val good = s.filter { abs(it.power) <= 1 }
    if (good.isEmpty()) return KiteRange(kiteId, s.size, null, null, null, KiteRange.Method.INSUFFICIENT)
    // With no ideal session yet, the ideal wind is put below one that felt powered up and above one that felt underpowered.
    val ideal = good.filter { it.power == 0 }
    val sweet = if (ideal.isNotEmpty()) ideal.map { it.windKn }.average() else good.map { it.windKn - it.power * DEFAULT_HALF_WIDTH_KN }.average().coerceAtLeast(0.0)
    return KiteRange(
        kiteId, s.size,
        lowKn = minOf(sweet, good.minOf { it.windKn }),
        sweetKn = sweet,
        highKn = maxOf(sweet, good.maxOf { it.windKn }),
        method = KiteRange.Method.OBSERVED,
    )
}

/** Expected power feel (-2..+2 scale, unclamped) for this kite at [windKn], or null if unknown. */
fun predictedPower(range: KiteRange, windKn: Double): Double? {
    val sweet = range.sweetKn ?: return null
    val stronger = windKn >= sweet
    val limit = (if (stronger) range.highKn else range.lowKn) ?: sweet
    val width = abs(limit - sweet).takeIf { it > 0.5 } ?: DEFAULT_HALF_WIDTH_KN
    val off = abs(windKn - sweet)
    // Wind that felt ideal stays ideal, however close behind it the limit is drawn: so far the fitted line holds, and from there it is straight to the limit.
    val held = range.idealKn?.let { if (stronger) it.endInclusive - sweet else sweet - it.start } ?: 0.0
    val perKn = range.perKn ?: 0.0
    val power = when {
        held <= 0 || held >= width || off >= width -> off / width
        off <= held -> perKn * off
        else -> perKn * held + (1 - perKn * held) * (off - held) / (width - held)
    }
    return if (stronger) power else -power
}

/** A predicted power above this is called overpowered. */
private const val TOO_MUCH = 1.5

/** The kite to take in [windKn] knots at a spot, or null when none is known to suit. One that [peakKn], the strongest hour to come, would overpower is passed over. */
fun kiteFor(kites: List<Kite>, sessions: List<Session>, windKn: Double, peakKn: Double = windKn, spotId: String? = null): Kite? =
    rankKites(kites, sessions, windKn, spotId = spotId)
        .firstOrNull { (it.score ?: 0) >= 50 && (predictedPower(it.range, peakKn) ?: 0.0) <= TOO_MUCH }?.kite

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
    p <= TOO_MUCH -> "Powered up"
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
fun rankKites(kites: List<Kite>, sessions: List<Session>, windKn: Double, board: String? = null, spotId: String? = null): List<KiteSuitability> =
    kites.map { k ->
        val r = learnRange(k.id, sessions, board, spotId)
        val p = predictedPower(r, windKn)
        val score = p?.let { (100 - 50 * abs(it)).toInt().coerceIn(0, 100) }
        KiteSuitability(k, r, p, score, p?.let(::powerLabel) ?: "No sessions yet")
    }.sortedWith(
        compareByDescending<KiteSuitability> { it.score ?: -1 }
            // Among kites that all score zero, the least wrong one comes first.
            .thenBy { it.predictedPower?.let(::abs) ?: Double.MAX_VALUE }
            .thenBy { it.kite.sizeM2 }
    )
