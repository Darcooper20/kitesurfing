package com.darcooper.kite.data

import com.darcooper.kite.domain.distanceKm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Measured wind from airport weather stations (METAR), served by the US Aviation Weather
 * Center for stations worldwide. Airports are often inland, so a reading can differ from
 * the beach: it is a cross-check on the forecast, not the wind at the spot.
 */
object Metar {
    /** Half-size of the search box in degrees. The second value is tried when the first finds nothing. */
    private val SEARCH_DEG = listOf(0.6, 1.5)

    /** Readings older than this are dropped. */
    const val MAX_AGE_SEC = 3 * 3600L

    /**
     * Asked without hours, the service gives each station's newest report only, and leaves the
     * station out when that one is stamped with a time still to come. Many airports send the
     * report for the full hour some minutes early, so they vanished before every hour.
     */
    fun url(lat: Double, lon: Double, half: Double): String =
        "https://aviationweather.gov/api/data/metar?bbox=${lat - half},${lon - half},${lat + half},${lon + half}&hours=${MAX_AGE_SEC / 3600}&format=json"

    /** Recent readings near a point, nearest first. Empty when no station reports nearby. */
    suspend fun fetch(
        lat: Double, lon: Double, now: Long = System.currentTimeMillis() / 1000, get: (String) -> String = { httpGet(it) },
    ): List<Observation> = withContext(Dispatchers.IO) {
        for (half in SEARCH_DEG) {
            val found = parse(get(url(lat, lon, half)), lat, lon).filter { now - it.epochSec <= MAX_AGE_SEC }
            if (found.isNotEmpty()) return@withContext found.take(3)
        }
        emptyList()
    }

    /** Recent readings inside a box, for station markers on the map. */
    suspend fun fetchBox(
        south: Double, west: Double, north: Double, east: Double, now: Long = System.currentTimeMillis() / 1000, get: (String) -> String = { httpGet(it) },
    ): List<Observation> = withContext(Dispatchers.IO) {
        val lat = (south + north) / 2
        val lon = (west + east) / 2
        // See url. Two hours, because one answer holds at most 400 reports and a map of the US east coast has 180 in that time.
        parse(get("https://aviationweather.gov/api/data/metar?bbox=$south,$west,$north,$east&hours=2&format=json"), lat, lon)
            .filter { now - it.epochSec <= MAX_AGE_SEC }.take(60)
    }

    /** Every report from one station over the last [hours], for averaging across a session. */
    suspend fun history(stationId: String, hours: Int): List<com.darcooper.kite.domain.WindSample> = withContext(Dispatchers.IO) {
        parseHistory(httpGet("https://aviationweather.gov/api/data/metar?ids=$stationId&hours=${hours.coerceIn(1, 168)}&format=json"))
    }

    fun parseHistory(body: String): List<com.darcooper.kite.domain.WindSample> {
        if (body.isBlank()) return emptyList()
        val root = Json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        return root.mapNotNull { e ->
            val o = e.jsonObject
            val time = o["obsTime"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            com.darcooper.kite.domain.WindSample(time, num(o, "wspd") ?: return@mapNotNull null, num(o, "wgst"), num(o, "wdir"))
        }.distinctBy { it.epochSec }.sortedBy { it.epochSec }
    }

    fun parse(body: String, lat: Double, lon: Double): List<Observation> {
        if (body.isBlank()) return emptyList()
        val root = Json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        return root.mapNotNull { e ->
            val o = e.jsonObject
            val sLat = num(o, "lat") ?: return@mapNotNull null
            val sLon = num(o, "lon") ?: return@mapNotNull null
            val time = o["obsTime"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            Observation(
                stationId = text(o, "icaoId") ?: "?",
                stationName = (text(o, "name") ?: text(o, "icaoId") ?: "Station").substringBefore(","),
                lat = sLat, lon = sLon, epochSec = time,
                windKn = num(o, "wspd"),
                gustKn = num(o, "wgst"),
                // "VRB" (variable) is not a number and comes out as null.
                dirDeg = num(o, "wdir"),
                tempC = num(o, "temp"),
                distanceKm = distanceKm(lat, lon, sLat, sLon),
            )
        }.filter { it.windKn != null }
            // Several reports can arrive for one station; keep the newest.
            .groupBy { it.stationId }.map { (_, v) -> v.maxBy { it.epochSec } }
            .sortedBy { it.distanceKm }
    }

    private fun num(o: JsonObject, k: String) = o[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.doubleOrNull
    private fun text(o: JsonObject, k: String) = o[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
}
