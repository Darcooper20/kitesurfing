package com.darcooper.kite.data

import kotlinx.serialization.Serializable

/**
 * A kite spot.
 * [seaBearing] is the compass bearing (degrees) you face when standing on the beach looking
 * out to sea. It drives the onshore/offshore rating and is null until someone sets it.
 * [approx] marks coordinates that were not surveyed and should be checked on the map.
 */
@Serializable
data class Spot(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val seaBearing: Int? = null,
    val source: String = SOURCE_USER,
    val approx: Boolean = false,
    val region: String = "",
    val notes: String = "",
) {
    companion object {
        const val SOURCE_SEED = "seed"
        const val SOURCE_OSM = "osm"
        const val SOURCE_USER = "user"
    }
}

@Serializable
data class Kite(val id: String, val name: String, val sizeM2: Double)

/**
 * One logged session. [power] is how the kite felt:
 * -2 far too little power, -1 underpowered, 0 ideal, +1 powered up, +2 overpowered.
 */
@Serializable
data class Session(
    val id: String,
    val epochMs: Long,
    val spotId: String? = null,
    val spotName: String = "",
    val kiteId: String,
    val windKn: Double,
    val gustKn: Double? = null,
    val dirDeg: Int? = null,
    val power: Int,
    val notes: String = "",
    /** "model" when the wind was taken from the forecast unchanged, "manual" when typed in. */
    val windSource: String = "manual",
)

data class ModelSeries(
    val model: WindModel,
    val speedKn: List<Double?>,
    val gustKn: List<Double?>,
    val dirDeg: List<Double?>,
) {
    val hasData: Boolean get() = speedKn.any { it != null }
}

/** Hourly forecast in the spot's local time. [times] are ISO local, e.g. 2026-12-05T14:00. */
data class Forecast(
    val times: List<String>,
    val utcOffsetSec: Int,
    val airTempC: List<Double?>,
    val models: List<ModelSeries>,
)

data class Marine(
    val times: List<String>,
    val seaTempC: List<Double?>,
    val seaLevelM: List<Double?>,
    val waveHeightM: List<Double?>,
)

/** Current wind at a spot, for map badges and lists. */
data class NowWind(val speedKn: Double?, val gustKn: Double?, val dirDeg: Double?, val fetchedAtMs: Long)

data class SpotConditions(val forecast: Forecast, val marine: Marine?, val fetchedAtMs: Long)

/**
 * Wind models requested from Open-Meteo. [conusOnly] models cover the contiguous USA only
 * and are requested just for spots inside it.
 */
enum class WindModel(val apiName: String, val label: String, val conusOnly: Boolean = false) {
    BEST("best_match", "Best"),
    ECMWF("ecmwf_ifs025", "ECMWF"),
    GFS("gfs_seamless", "GFS"),
    ICON("icon_seamless", "ICON"),
    GEM("gem_seamless", "GEM"),
    UKMO("ukmo_seamless", "UKMO"),
    HRRR("gfs_hrrr", "HRRR", conusOnly = true),
    NBM("ncep_nbm_conus", "NBM", conusOnly = true);

    companion object {
        /** Rough box around the contiguous USA. */
        fun inConus(lat: Double, lon: Double) = lat in 24.0..50.0 && lon in -126.0..-66.0

        fun forLocation(lat: Double, lon: Double): List<WindModel> =
            entries.filter { !it.conusOnly || inConus(lat, lon) }
    }
}
