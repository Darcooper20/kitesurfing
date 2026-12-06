package com.darcooper.kite.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Measured rain from weather radar, through RainViewer's public API. Free for personal use
 * with credit to RainViewer. It serves the last two hours only (no forecast) and nothing
 * finer than zoom 7, so close in the picture is blocky. Places without radar show nothing.
 */
object RainViewer {
    const val INDEX = "https://api.rainviewer.com/public/weather-maps.json"
    const val MAX_ZOOM = 7

    /** One radar picture: when it was measured and the tile address pattern for the map. */
    class Frame(val epochSec: Long, val tiles: String)

    suspend fun latest(): Frame = withContext(Dispatchers.IO) { parse(httpGet(INDEX, 15_000)).lastOrNull() ?: error("No radar pictures available") }

    /** Frames oldest first. Colour scheme 2 (blue), smoothed, snow shown. */
    fun parse(body: String): List<Frame> {
        val root = Json.parseToJsonElement(body).jsonObject
        val host = root["host"]?.jsonPrimitive?.content ?: return emptyList()
        val past = root["radar"]?.jsonObject?.get("past")?.jsonArray ?: return emptyList()
        return past.mapNotNull { e ->
            val o = e.jsonObject
            val time = o["time"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val path = o["path"]?.jsonPrimitive?.content ?: return@mapNotNull null
            Frame(time, "$host$path/256/{z}/{x}/{y}/2/1_1.png")
        }.sortedBy { it.epochSec }
    }
}
