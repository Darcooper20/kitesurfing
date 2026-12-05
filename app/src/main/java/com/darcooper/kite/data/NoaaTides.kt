package com.darcooper.kite.data

import com.darcooper.kite.domain.distanceKm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Official high and low water predictions from NOAA CO-OPS (https://tidesandcurrents.noaa.gov).
 * NOAA covers the USA and its territories only; elsewhere the app falls back to the ocean model.
 */
object NoaaTides {
    data class Station(val id: String, val name: String, val lat: Double, val lon: Double)

    /** A station further away than this says little about the tide at the spot. */
    const val MAX_STATION_KM = 60.0

    /** Parses the bundled list: one "id|name|lat|lon" per line. */
    fun parseStations(text: String): List<Station> = text.lineSequence().mapNotNull { l ->
        val p = l.split('|')
        if (p.size < 4) null else Station(p[0], p[1], p[2].toDoubleOrNull() ?: return@mapNotNull null, p[3].toDoubleOrNull() ?: return@mapNotNull null)
    }.toList()

    fun nearest(stations: List<Station>, lat: Double, lon: Double): Pair<Station, Double>? =
        stations.asSequence()
            // Cheap box test first: 1 degree of latitude is about 111 km.
            .filter { kotlin.math.abs(it.lat - lat) < 1.0 }
            .map { it to distanceKm(lat, lon, it.lat, it.lon) }
            .filter { it.second <= MAX_STATION_KM }
            .minByOrNull { it.second }

    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun url(stationId: String, nowMs: Long): String {
        val begin = LocalDateTime.ofEpochSecond(nowMs / 1000 - 86_400, 0, ZoneOffset.UTC).format(DAY)
        return "https://api.tidesandcurrents.noaa.gov/api/prod/datagetter?product=predictions&application=KiteApp" +
            "&begin_date=$begin&range=120&datum=MLLW&station=$stationId&time_zone=gmt&units=metric&interval=hilo&format=json"
    }

    suspend fun fetch(station: Station, distanceKm: Double): TideTable = withContext(Dispatchers.IO) {
        TideTable(station.id, station.name, distanceKm, parse(httpGet(url(station.id, System.currentTimeMillis()))))
    }

    fun parse(body: String): List<TidePoint> {
        val root = Json.parseToJsonElement(body).jsonObject
        root["error"]?.let { error("NOAA: " + (it.jsonObject["message"]?.jsonPrimitive?.content ?: "error")) }
        return root["predictions"]!!.jsonArray.map { e ->
            val o = e.jsonObject
            val t = LocalDateTime.parse(o["t"]!!.jsonPrimitive.content, STAMP).toEpochSecond(ZoneOffset.UTC) * 1000
            TidePoint(t, o["v"]!!.jsonPrimitive.content.toDouble(), o["type"]!!.jsonPrimitive.content == "H")
        }
    }
}
