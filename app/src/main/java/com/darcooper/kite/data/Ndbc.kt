package com.darcooper.kite.data

import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.distanceKm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Coastal and buoy stations from the US National Data Buoy Center (NOAA). These stand on piers,
 * headlands and buoys, so they are usually closer to beach wind than an airport. Coverage is
 * mostly the USA and its territories, plus scattered buoys elsewhere.
 */
object Ndbc {
    const val LATEST = "https://www.ndbc.noaa.gov/data/latest_obs/latest_obs.txt"
    private const val MS_TO_KN = 1.943844
    const val PREFIX = "NDBC:"

    /** The Americas and the eastern Pacific. Elsewhere the file is not worth downloading. */
    fun covers(lon: Double) = lon in -180.0..-30.0

    /** Airport and coastal stations together, nearest first. A failed buoy request still returns the airports. */
    suspend fun withMetar(lat: Double, lon: Double): List<Observation> {
        val metar = Metar.fetch(lat, lon)
        val buoys = if (covers(lon)) runCatching { near(lat, lon) }.getOrDefault(emptyList()) else emptyList()
        return (metar + buoys).sortedBy { it.distanceKm }.take(4)
    }

    suspend fun historyOf(stationId: String, hours: Int): List<WindSample> =
        if (stationId.startsWith(PREFIX)) history(stationId, hours) else Metar.history(stationId, hours)

    private var cache: Pair<Long, String>? = null
    private const val CACHE_MS = 10 * 60 * 1000L

    /** The one file that lists the latest report of every station. About 100 kB. */
    private fun latestBody(): String {
        val now = System.currentTimeMillis()
        cache?.let { if (now - it.first < CACHE_MS) return it.second }
        return httpGet(LATEST, 30_000).also { cache = now to it }
    }

    /** Stations with a wind reading in the last [Metar.MAX_AGE_SEC] within [radiusKm] of a point, nearest first. */
    suspend fun near(lat: Double, lon: Double, radiusKm: Double = 60.0): List<Observation> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000
        parseLatest(latestBody(), lat, lon).filter { it.distanceKm <= radiusKm && now - it.epochSec <= Metar.MAX_AGE_SEC }
    }

    suspend fun inBox(south: Double, west: Double, north: Double, east: Double): List<Observation> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000
        parseLatest(latestBody(), (south + north) / 2, (west + east) / 2)
            .filter { it.lat in south..north && it.lon in west..east && now - it.epochSec <= Metar.MAX_AGE_SEC }.take(60)
    }

    /** Station ids carry [PREFIX] so a history request knows which service to ask. */
    fun parseLatest(body: String, lat: Double, lon: Double): List<Observation> = body.lineSequence().mapNotNull { line ->
        if (line.startsWith("#")) return@mapNotNull null
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 18) return@mapNotNull null
        val sLat = p[1].toDoubleOrNull() ?: return@mapNotNull null
        val sLon = p[2].toDoubleOrNull() ?: return@mapNotNull null
        val t = epoch(p[3], p[4], p[5], p[6], p[7]) ?: return@mapNotNull null
        val kn = p[9].toDoubleOrNull()?.times(MS_TO_KN) ?: return@mapNotNull null
        Observation(
            stationId = PREFIX + p[0], stationName = "NOAA station ${p[0]}", lat = sLat, lon = sLon, epochSec = t,
            windKn = kn, gustKn = p[10].toDoubleOrNull()?.times(MS_TO_KN), dirDeg = p[8].toDoubleOrNull(),
            tempC = p[17].toDoubleOrNull(), distanceKm = distanceKm(lat, lon, sLat, sLon),
        )
    }.sortedBy { it.distanceKm }.toList()

    /** Reports from one station, oldest first. The file holds 45 days at 6 to 60 minute steps. */
    suspend fun history(stationId: String, hours: Int): List<WindSample> = withContext(Dispatchers.IO) {
        val from = System.currentTimeMillis() / 1000 - hours * 3600L
        parseHistory(httpGet("https://www.ndbc.noaa.gov/data/realtime2/${stationId.removePrefix(PREFIX)}.txt", 30_000)).filter { it.epochSec >= from }
    }

    fun parseHistory(body: String): List<WindSample> = body.lineSequence().mapNotNull { line ->
        if (line.startsWith("#")) return@mapNotNull null
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 8) return@mapNotNull null
        val t = epoch(p[0], p[1], p[2], p[3], p[4]) ?: return@mapNotNull null
        val kn = p[6].toDoubleOrNull()?.times(MS_TO_KN) ?: return@mapNotNull null
        WindSample(t, kn, p[7].toDoubleOrNull()?.times(MS_TO_KN), p[5].toDoubleOrNull())
    }.sortedBy { it.epochSec }.toList()

    private fun epoch(y: String, mo: String, d: String, h: String, mi: String): Long? = runCatching {
        LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt()).toEpochSecond(ZoneOffset.UTC)
    }.getOrNull()
}
