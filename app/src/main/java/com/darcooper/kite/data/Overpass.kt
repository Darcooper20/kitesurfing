package com.darcooper.kite.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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

    suspend fun fetch(south: Double, west: Double, north: Double, east: Double): List<Spot> =
        withContext(Dispatchers.IO) {
            val body = "data=" + URLEncoder.encode(query(south, west, north, east), "UTF-8")
            parse(httpRequest("https://overpass-api.de/api/interpreter", body, 40_000))
        }

    fun parse(body: String): List<Spot> {
        val elements = Json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray ?: return emptyList()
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
