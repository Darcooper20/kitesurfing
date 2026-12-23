package com.darcooper.kite.domain

import com.darcooper.kite.data.Session
import com.darcooper.kite.data.WindModel
import kotlin.math.abs

/**
 * How one model compared with a station over the hours both have.
 * [biasKn] is model minus station: positive means the model reads high.
 * [windyBiasKn] is the same over hours when either was at [WINDY_KN] or more, the hours that
 * matter for kiting. Null when there were fewer than [MIN_WINDY_HOURS] of those.
 */
data class ModelCheck(
    val model: WindModel, val hours: Int, val biasKn: Double, val maeKn: Double,
    val windyHours: Int, val windyBiasKn: Double?,
    /** Bias by the quarter the station wind came from (N, E, S, W), where there were enough windy hours. */
    val byQuarter: Map<String, Double> = emptyMap(),
)

const val WINDY_KN = 10.0
const val MIN_CHECK_HOURS = 24
const val MIN_WINDY_HOURS = 12
const val MIN_QUARTER_HOURS = 8

/**
 * Station reports averaged into whole hours (nearest hour), as epoch hour to (kn, direction).
 * [offsetSec] is where a place's whole hours fall within those of Greenwich: 1800 in Adelaide.
 */
fun hourlyObs(obs: List<WindSample>, offsetSec: Long = 0): Map<Long, Pair<Double, Double?>> =
    obs.groupBy { Math.floorDiv(it.epochSec - offsetSec + 1800, 3600L) }.mapValues { (_, v) -> v.map { it.kn }.average() to meanDirection(v.mapNotNull { it.dirDeg }) }

fun quarterOf(dirDeg: Double): String = listOf("N", "E", "S", "W")[(((dirDeg % 360 + 360) % 360 + 45) / 90).toInt() % 4]

/**
 * Scores each model against station readings, best (smallest typical error) first. Models with
 * fewer than [MIN_CHECK_HOURS] matching hours are left out: too few to say anything.
 */
fun modelChecks(obs: List<WindSample>, models: Map<WindModel, List<WindSample>>): List<ModelCheck> {
    val o = hourlyObs(obs)
    return models.mapNotNull { (model, series) ->
        val pairs = series.mapNotNull { s -> o[s.epochSec / 3600]?.let { Triple(s.kn, it.first, it.second) } }
        if (pairs.size < MIN_CHECK_HOURS) return@mapNotNull null
        val windy = pairs.filter { it.first >= WINDY_KN || it.second >= WINDY_KN }
        ModelCheck(
            model, pairs.size,
            biasKn = pairs.map { it.first - it.second }.average(),
            maeKn = pairs.map { abs(it.first - it.second) }.average(),
            windyHours = windy.size,
            windyBiasKn = if (windy.size >= MIN_WINDY_HOURS) windy.map { it.first - it.second }.average() else null,
            byQuarter = windy.filter { it.third != null }.groupBy { quarterOf(it.third!!) }
                .filter { it.value.size >= MIN_QUARTER_HOURS }.mapValues { (_, v) -> v.map { it.first - it.second }.average() },
        )
    }.sortedBy { it.maeKn }
}

/** "reads 3 kn high", "reads 2 kn low" or "about right" (within 1 kn). */
fun biasText(biasKn: Double): String {
    val r = Math.round(abs(biasKn)).toInt()
    return if (abs(biasKn) < 1.0) "about right" else "reads $r kn ${if (biasKn > 0) "high" else "low"}"
}

/**
 * How your own readings at a spot compare with a reference (the station or the forecast for the
 * same session). [offsetKn] is yours minus the reference: add it to the reference to estimate
 * the wind at the beach. [spreadKn] is the standard deviation: a wide spread means the offset
 * is not steady and should not be trusted much.
 */
data class SpotOffset(val sessions: Int, val offsetKn: Double, val spreadKn: Double) {
    /** Steady enough to apply: the offset is at least a knot and bigger than its own scatter allows for. */
    val usable: Boolean get() = abs(offsetKn) >= 1.0 && spreadKn <= MAX_OFFSET_SPREAD_KN
}

const val MIN_OFFSET_SESSIONS = 5
const val MAX_OFFSET_SPREAD_KN = 4.0

/** Null until [MIN_OFFSET_SESSIONS] sessions at the spot have both your own reading and the reference. */
fun spotOffset(sessions: List<Session>, spotId: String?, ref: (Session) -> Double?): SpotOffset? {
    if (spotId == null) return null
    val d = sessions.filter { it.spotId == spotId && it.windSource == "manual" }.mapNotNull { s -> ref(s)?.let { s.windKn - it } }
    if (d.size < MIN_OFFSET_SESSIONS) return null
    val mean = d.average()
    return SpotOffset(d.size, mean, kotlin.math.sqrt(d.sumOf { (it - mean) * (it - mean) } / d.size))
}

/**
 * The station reading of a session, for [spotOffset], counted only when it was taken at
 * [stationId]: an offset learned against an airport says nothing about a pier station.
 * Sessions saved before station ids were kept were measured at airports or NOAA buoys, so they
 * count for those and not for a Bureau of Meteorology station.
 */
fun stationRef(stationId: String?): (Session) -> Double? = { s ->
    when {
        stationId == null -> null
        s.stationId == stationId -> s.stationKn
        s.stationId == null && !stationId.startsWith("BOM:") -> s.stationKn
        else -> null
    }
}

/** The forecast of a session, for [spotOffset], counted only when it was the one over the water, which is the one shown now. */
val forecastRef: (Session) -> Double? = { s -> s.modelKn?.takeIf { s.modelOverWater } }

/** Who runs a station, for the line under its reading: "BoM", "NOAA" or an airport's ICAO code. */
fun stationSource(stationId: String): String = when {
    stationId.startsWith(com.darcooper.kite.data.Bom.PREFIX) -> "BoM"
    stationId.startsWith(com.darcooper.kite.data.Ndbc.PREFIX) -> "NOAA"
    else -> stationId
}

/** "airport station", "Bureau of Meteorology station" or "NOAA station". */
fun stationKind(stationId: String): String = when (stationSource(stationId)) {
    "BoM" -> "Bureau of Meteorology station"
    "NOAA" -> "NOAA station"
    else -> "airport station"
}

/** Local midnight at or before [nowSec], as epoch seconds, for a place [utcOffsetSec] from UTC. */
fun localDayStart(nowSec: Long, utcOffsetSec: Int): Long = Math.floorDiv(nowSec + utcOffsetSec, 86_400L) * 86_400L - utcOffsetSec
