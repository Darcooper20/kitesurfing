package com.darcooper.kite.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/** Kite spots from OpenStreetMap (ODbL) through the public Overpass API. */
object Overpass {
    /** Refuse boxes wider than this many degrees, to keep the public server happy. */
    const val MAX_SPAN_DEG = 6.0

    fun query(south: Double, west: Double, north: Double, east: Double): String =
        "[out:json][timeout:25];nwr[\"sport\"~\"kitesurfing|kitesurf|kiteboarding\"]" +
            "($south,$west,$north,$east);out center tags;"

    /** Public Overpass servers, tried in order. The second is a community mirror. */
    val SERVERS = listOf("https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter")

    /** The areas this app is for. Each is one request; the kitesurfing tag is rare enough for that. */
    class Region(val name: String, val south: Double, val west: Double, val north: Double, val east: Double)
    val REGIONS = listOf(
        Region("Victoria", -39.3, 140.9, -33.9, 150.1),
        Region("Australia", -44.0, 112.0, -10.0, 154.0),
        Region("Dominican Republic", 17.4, -72.1, 20.1, -68.2),
        Region("Brazil", -34.0, -74.0, 5.5, -34.5),
        Region("USA mainland", 24.0, -125.0, 49.5, -66.5),
        Region("Hawaii", 18.5, -161.0, 22.5, -154.5),
    )

    suspend fun fetch(south: Double, west: Double, north: Double, east: Double, timeoutS: Int = 25): List<Spot> =
        withContext(Dispatchers.IO) {
            val body = "data=" + URLEncoder.encode(query(south, west, north, east).replace("timeout:25", "timeout:$timeoutS"), "UTF-8")
            var last: Throwable? = null
            for (server in SERVERS) {
                runCatching { return@withContext parse(httpRequest(server, body, (timeoutS + 15) * 1000)) }.onFailure { last = it }
            }
            throw last ?: IllegalStateException("No Overpass server answered")
        }

    fun parse(body: String): List<Spot> {
        val root = Json.parseToJsonElement(body).jsonObject
        // A query that runs out of time or memory still answers "200 OK", with what it had found by then and the error in a remark.
        root["remark"]?.jsonPrimitive?.contentOrNull?.takeIf { "error" in it }?.let {
            error("the map server " + if ("timed out" in it) "ran out of time" else "gave up")
        }
        val elements = root["elements"]?.jsonArray ?: return emptyList()
        return elements.mapNotNull { e ->
            val o = e.jsonObject
            val center = o["center"]?.jsonObject
            val lat = (o["lat"] ?: center?.get("lat"))?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lon = (o["lon"] ?: center?.get("lon"))?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val tags = o["tags"]?.jsonObject
            val name = tags?.get("name")?.jsonPrimitive?.content ?: "Kite spot (OSM)"
            Spot(
                id = "osm-${o["type"]?.jsonPrimitive?.content}-${o["id"]?.jsonPrimitive?.content}",
                name = name,
                lat = lat,
                lon = lon,
                source = Spot.SOURCE_OSM,
            )
        }
    }
}
