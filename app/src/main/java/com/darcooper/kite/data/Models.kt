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
    /**
     * Lowest water level the spot can be ridden at, in metres relative to mean sea level, or null
     * when the tide does not matter. Compared with the sea level forecast, which is a model, not a
     * tide gauge.
     */
    val minTideM: Double? = null,
    /**
     * The wind directions that work here, one bit per 16-point compass sector (bit 0 is N, bit 4
     * is E), or null when no list has been made. With a list, only those directions count as
     * rideable; without one, the beach direction rules out wind blowing out to sea.
     */
    val dirMask: Int? = null,
) {
    companion object {
        const val SOURCE_SEED = "seed"
        const val SOURCE_OSM = "osm"
        const val SOURCE_USER = "user"
    }
}

/**
 * A note pinned to the map by the user: a hazard, a no-kite zone, a launch or parking.
 * These are the user's own notes, not official zones.
 */
@Serializable
data class MapMarker(val id: String, val lat: Double, val lon: Double, val type: String, val note: String = "") {
    companion object {
        /** Type key to label. */
        val TYPES = listOf("hazard" to "Hazard", "nokite" to "No-kite zone", "launch" to "Launch", "parking" to "Parking", "note" to "Note")
        fun label(type: String) = TYPES.firstOrNull { it.first == type }?.second ?: "Note"
    }
}

/** A session that has been started and not yet logged. [endMs] is set once Stop is pressed. */
@Serializable
data class ActiveSession(val startMs: Long, val spotId: String? = null, val spotName: String = "", val endMs: Long? = null)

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
    /** Board ridden: one of [BOARDS], or blank when not recorded. */
    val board: String = "",
    /** When a timed session ended. Null for sessions logged afterwards by the hour. */
    val endMs: Long? = null,
    /** Where the wind figure came from, in words: "6 readings at Essendon Arpt, 16 km away". */
    val windDetail: String = "",
    /**
     * What the nearest station and the forecast averaged over the session, kept beside your own
     * reading so the app can learn how the beach differs from each.
     */
    val stationKn: Double? = null,
    val modelKn: Double? = null,
    /** Which station [stationKn] was read at. Null for sessions saved before stations were named. */
    val stationId: String? = null,
    /** The lowest sea level during the session by the same model as the forecast, in metres from mean sea level. Filled in later by the app. */
    val seaLevelM: Double? = null,
    /** How far the clock the session was entered on is from Greenwich, so it reads the same from anywhere. Null for sessions of older versions. */
    val utcOffsetSec: Int? = null,
    /** Whether [modelKn] is the forecast over the water. Up to version 0.14.0 it was the one over the land beside the spot, which reads lower at most beaches. */
    val modelOverWater: Boolean = false,
) {
    val endOrGuessMs: Long get() = endMs ?: (epochMs + GUESS_MS)

    /** Gust factor above which a session counts as gusty and is trusted less. */
    val gusty: Boolean get() = gustKn != null && windKn > 0 && gustKn / windKn >= GUSTY_FACTOR

    companion object {
        const val GUSTY_FACTOR = 1.5
        val BOARDS = listOf("Twintip", "Surfboard", "Foil")

        /** How long a session without an end is taken to have lasted when its wind and tide are looked up. */
        const val GUESS_MS = 90 * 60_000L
    }
}

@Serializable
data class ModelSeries(
    val model: WindModel,
    val speedKn: List<Double?>,
    val gustKn: List<Double?>,
    val dirDeg: List<Double?>,
) {
    val hasData: Boolean get() = speedKn.any { it != null }
}

/** Hourly forecast in the spot's local time. [times] are ISO local, e.g. 2026-12-05T14:00. */
@Serializable
data class Forecast(
    val times: List<String>,
    val utcOffsetSec: Int,
    val airTempC: List<Double?>,
    val models: List<ModelSeries>,
    /** Chance of rain in the hour, percent. */
    val rainPct: List<Double?> = emptyList(),
    /** WMO weather code. 95 and above is a thunderstorm. */
    val weatherCode: List<Int?> = emptyList(),
    /** 1 in daylight, 0 at night. */
    val isDay: List<Int?> = emptyList(),
    /** Forecast rain in millimetres for each hour. */
    val rainMm: List<Double?> = emptyList(),
    /** The time zone of the place, such as "Australia/Melbourne". Empty in forecasts saved by older versions. */
    val zone: String = "",
)

/**
 * A forecast kept as it stood when it was downloaded, so that later it can be set against what
 * the wind really did. [startSec] is the first hour kept, the first that had not yet begun at
 * [takenSec]; each list entry in [models] is one hour after the last.
 */
@Serializable
data class ForecastSnapshot(val takenSec: Long, val startSec: Long, val models: List<ModelSeries>)

/**
 * The forecasts kept for one spot: [first] is the first download of the current day there, and
 * [prev] the last download before that day began, which covers the hours before [first].
 * [early] is the day's first background outlook (best-match model only), kept when it was taken
 * before [first], so a starred spot has a forecast from early in the day even if it was not opened.
 */
@Serializable
data class KeptForecasts(
    val first: ForecastSnapshot? = null, val prev: ForecastSnapshot? = null, val early: ForecastSnapshot? = null,
)

@Serializable
data class Marine(
    val times: List<String>,
    val seaTempC: List<Double?>,
    val seaLevelM: List<Double?>,
    val waveHeightM: List<Double?>,
)

/** Current wind at a spot, for map badges and lists. */
@Serializable
data class NowWind(
    val speedKn: Double?, val gustKn: Double?, val dirDeg: Double?, val fetchedAtMs: Long,
    /** How far the clock of that place is from Greenwich. */
    val utcOffsetSec: Int? = null,
)

@Serializable
data class SpotConditions(
    val forecast: Forecast, val marine: Marine?, val fetchedAtMs: Long,
    /** The sea data (water, waves, tide) did not load with this forecast. [marine] is then an older copy, or null. */
    val seaFailed: Boolean = false,
    /** When [marine] was loaded, or 0 when that is not known. */
    val seaAtMs: Long = if (seaFailed) 0 else fetchedAtMs,
) {
    /** What [model] says as an outlook. The marine forecast is the shorter one, or an old copy: for hours it does not cover the sea level is not known. */
    fun outlook(model: ModelSeries): Brief {
        val levels = marine?.run { times.zip(seaLevelM).toMap() }.orEmpty()
        return Brief(forecast.times, forecast.utcOffsetSec, model.speedKn, model.gustKn, model.dirDeg, forecast.isDay, forecast.weatherCode, fetchedAtMs,
            forecast.times.map { levels[it] }, forecast.zone, seaFailed, seaAtMs)
    }
}

/** A measured wind reading from a weather station: an airport (METAR), a NOAA buoy or a Bureau of Meteorology station. */
data class Observation(
    val stationId: String,
    val stationName: String,
    val lat: Double,
    val lon: Double,
    val epochSec: Long,
    val windKn: Double?,
    val gustKn: Double?,
    /** Null when the station reports variable direction. */
    val dirDeg: Double?,
    val tempC: Double?,
    val distanceKm: Double,
)

/** One high or low water from an official tide table. */
data class TidePoint(val epochMs: Long, val heightM: Double, val high: Boolean)

/** Official tide predictions from the nearest station. */
data class TideTable(val stationId: String, val stationName: String, val distanceKm: Double, val points: List<TidePoint>)

/** Short hourly outlook for one place, used to rank spots and find rideable windows. */
@Serializable
data class Brief(
    val times: List<String>,
    val utcOffsetSec: Int,
    val speedKn: List<Double?>,
    val gustKn: List<Double?>,
    val dirDeg: List<Double?>,
    val isDay: List<Int?>,
    val weatherCode: List<Int?>,
    val fetchedAtMs: Long = 0,
    /** Forecast sea level per hour, only loaded for spots with a tide limit. */
    val seaLevelM: List<Double?> = emptyList(),
    /** The name of the place's time zone, such as "Australia/Melbourne", or empty in an outlook saved by an older version. */
    val zone: String = "",
    /** The sea level did not load with this outlook. What there is of [seaLevelM] was known before. */
    val seaFailed: Boolean = false,
    /** When the newest of [seaLevelM] was loaded, or 0 when that is not known. */
    val seaAtMs: Long = 0,
) {
    /** The hours as the clocks at the place show them, which after a change of the clocks are not those in [times]. */
    val shown: List<String> by lazy { com.darcooper.kite.domain.onTheClocks(times, utcOffsetSec, zone, fetchedAtMs) }

    /** This outlook with the sea level that was loaded along with it, by local time. For the other hours it is not known. */
    fun withSea(levels: Map<String, Double>): Brief = copy(seaLevelM = times.map { levels[it] }, seaAtMs = fetchedAtMs)

    /**
     * This outlook with what the [other] knows of the sea level. That has a download of its own, which can be late or fail,
     * so the one that was loaded later goes first, whichever wind it came with, and the other fills the hours it does not
     * cover. Not after a change of the clocks, when the same time is another moment.
     */
    fun withSeaOf(other: Brief?): Brief {
        if (other == null || other.utcOffsetSec != utcOffsetSec) return this
        val theirs = other.times.zip(other.seaLevelM).toMap()
        val later = other.seaAtMs > seaAtMs
        val levels = times.mapIndexed { i, t -> seaLevelM.getOrNull(i).let { own -> if (later) theirs[t] ?: own else own ?: theirs[t] } }
        return if (levels.any { it != null }) copy(seaLevelM = levels, seaFailed = seaFailed || seaLevelM.isEmpty(), seaAtMs = maxOf(seaAtMs, other.seaAtMs)) else this
    }
}

/** What the home screen widget is drawn from: the first starred spot's outlook, and the next rideable window at any starred spot. */
@Serializable
data class WidgetData(val spot: String, val brief: Brief, val next: String = "", val nextEndMs: Long = 0, val unit: String = "kn")

@Serializable
data class Settings(
    val speedUnit: String = "kn",
    val tempUnit: String = "C",
    val alertsOn: Boolean = false,
    /** Wind range used for alerts and ranking until kites have learned ranges. */
    val minKn: Int = 15,
    val maxKn: Int = 30,
    /** Shortest run of good hours worth an alert. */
    val minHours: Int = 2,
    /** Spots further away than this are left out of the ranking. */
    val rankRadiusKm: Int = 150,
    /** Tell me when a station near a starred spot reads rideable wind right now. */
    val onNowOn: Boolean = false,
    /** The forecast model chosen for the headline numbers, by [WindModel] name. */
    val model: String = "BEST",
    /** What was switched on or off on the map. */
    val rideableBadges: Boolean = false,
    val satellite: Boolean = false,
    val stations: Boolean = true,
    /** The map has asked for the phone's location once. After that only its button asks. */
    val askedLocation: Boolean = false,
    /** Where the map was left: latitude, longitude, zoom. Empty until it has been moved. */
    val mapAt: List<Double> = emptyList(),
)

/**
 * The file the backup is kept in, and how the last save went. [print] and [counts] are of what was last written.
 * [held]: a file on this phone was damaged since then, so the backup may hold more than the phone and is left alone.
 */
@Serializable
data class BackupPlace(
    val uri: String, val name: String = "", val savedAtMs: Long = 0, val error: String? = null,
    val print: Int = 0, val counts: List<Int> = emptyList(), val held: Boolean = false,
)

/** Everything the user has entered, as one file for backup and restore. */
@Serializable
data class Backup(
    val version: Int = 1,
    val exportedAtMs: Long = 0,
    val userSpots: List<Spot> = emptyList(),
    val osmSpots: List<Spot> = emptyList(),
    val kites: List<Kite> = emptyList(),
    val sessions: List<Session> = emptyList(),
    val favourites: List<String> = emptyList(),
    val settings: Settings = Settings(),
    val markers: List<MapMarker> = emptyList(),
)

/**
 * Wind models requested from Open-Meteo. [conusOnly] models cover the contiguous USA only
 * and are requested just for spots inside it.
 */
@Serializable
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
