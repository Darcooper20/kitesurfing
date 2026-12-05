package com.darcooper.kite.data

import com.darcooper.kite.domain.NodeSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/** Weather and marine data from Open-Meteo (https://open-meteo.com, CC BY 4.0). */
object OpenMeteo {
    const val PAST_DAYS = 2
    /** Wind forecast length. Models differ: some stop at 7 to 10 days and leave later cells empty. */
    const val FORECAST_DAYS = 14

    /** The marine API serves a shorter range, so tides, waves and water temperature stop sooner. */
    const val MARINE_DAYS = 7

    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&hourly=wind_speed_10m,wind_gusts_10m,wind_direction_10m,temperature_2m" +
            "&models=" + WindModel.forLocation(lat, lon).joinToString(",") { it.apiName } +
            "&wind_speed_unit=kn&timezone=auto&past_days=$PAST_DAYS&forecast_days=$FORECAST_DAYS"

    fun marineUrl(lat: Double, lon: Double): String =
        "https://marine-api.open-meteo.com/v1/marine?latitude=$lat&longitude=$lon" +
            "&hourly=sea_surface_temperature,sea_level_height_msl,wave_height" +
            "&timezone=auto&past_days=$PAST_DAYS&forecast_days=$MARINE_DAYS"

    suspend fun fetch(lat: Double, lon: Double): SpotConditions = withContext(Dispatchers.IO) {
        val forecast = parseForecast(httpGet(forecastUrl(lat, lon)))
        // Marine data is missing for some inland or enclosed water; the wind is still useful.
        val marine = runCatching { parseMarine(httpGet(marineUrl(lat, lon))) }.getOrNull()
        SpotConditions(forecast, marine, System.currentTimeMillis())
    }

    /** Most locations to ask for in one current-wind request. */
    const val MAX_BATCH = 40

    fun currentUrl(points: List<Pair<Double, Double>>): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&current=wind_speed_10m,wind_gusts_10m,wind_direction_10m&wind_speed_unit=kn"

    /** Current best-match wind for several points in one request, in the order given. */
    suspend fun fetchCurrent(points: List<Pair<Double, Double>>): List<NowWind> = withContext(Dispatchers.IO) {
        parseCurrent(httpGet(currentUrl(points)), System.currentTimeMillis())
    }

    /** Open-Meteo returns one object for a single point and an array for several. */
    fun parseCurrent(body: String, nowMs: Long): List<NowWind> {
        val root = Json.parseToJsonElement(body)
        val items = if (root is JsonArray) root.map { it.jsonObject } else listOf(root.jsonObject)
        return items.map { o ->
            o["reason"]?.let { error("Open-Meteo: ${it.jsonPrimitive.content}") }
            val c = o["current"]?.jsonObject
            fun d(k: String) = c?.get(k)?.takeIf { it !is JsonNull }?.jsonPrimitive?.doubleOrNull
            NowWind(d("wind_speed_10m"), d("wind_gusts_10m"), d("wind_direction_10m"), nowMs)
        }
    }

    fun gridUrl(points: List<Pair<Double, Double>>): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&hourly=wind_speed_10m,wind_direction_10m&wind_speed_unit=kn&forecast_days=2&timezone=GMT"

    /** Hourly best-match wind (UTC) for several points in one request, in the order given. */
    suspend fun fetchGrid(points: List<Pair<Double, Double>>): List<NodeSeries> = withContext(Dispatchers.IO) {
        parseGrid(httpGet(gridUrl(points), 30_000), System.currentTimeMillis())
    }

    fun parseGrid(body: String, nowMs: Long): List<NodeSeries> {
        val root = Json.parseToJsonElement(body)
        val items = if (root is JsonArray) root.map { it.jsonObject } else listOf(root.jsonObject)
        return items.map { o ->
            o["reason"]?.let { error("Open-Meteo: ${it.jsonPrimitive.content}") }
            val hourly = o["hourly"]!!.jsonObject
            val first = strings(hourly, "time").firstOrNull() ?: error("Open-Meteo: empty grid response")
            val startHour = java.time.LocalDateTime.parse(first).toEpochSecond(java.time.ZoneOffset.UTC) / 3600
            NodeSeries(startHour, doubles(hourly, "wind_speed_10m"), doubles(hourly, "wind_direction_10m"), nowMs)
        }
    }

    fun parseForecast(body: String): Forecast {
        val root = parseRoot(body)
        val hourly = root["hourly"]!!.jsonObject
        val models = WindModel.entries.map { m ->
            ModelSeries(
                m,
                doubles(hourly, "wind_speed_10m_${m.apiName}"),
                doubles(hourly, "wind_gusts_10m_${m.apiName}"),
                doubles(hourly, "wind_direction_10m_${m.apiName}"),
            )
        }.filter { it.hasData }
        return Forecast(
            times = strings(hourly, "time"),
            utcOffsetSec = root["utc_offset_seconds"]?.jsonPrimitive?.intOrNull ?: 0,
            airTempC = doubles(hourly, "temperature_2m_${WindModel.BEST.apiName}"),
            models = models,
        )
    }

    fun parseMarine(body: String): Marine {
        val hourly = parseRoot(body)["hourly"]!!.jsonObject
        return Marine(
            times = strings(hourly, "time"),
            seaTempC = doubles(hourly, "sea_surface_temperature"),
            seaLevelM = doubles(hourly, "sea_level_height_msl"),
            waveHeightM = doubles(hourly, "wave_height"),
        )
    }

    private fun parseRoot(body: String): JsonObject {
        val root = Json.parseToJsonElement(body).jsonObject
        root["reason"]?.let { error("Open-Meteo: ${it.jsonPrimitive.content}") }
        return root
    }

    private fun doubles(o: JsonObject, key: String): List<Double?> =
        (o[key] as? JsonArray)?.map { if (it is JsonNull) null else it.jsonPrimitive.doubleOrNull } ?: emptyList()

    private fun strings(o: JsonObject, key: String): List<String> =
        o[key]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
}

fun httpGet(url: String, timeoutMs: Int = 20_000): String = httpRequest(url, null, timeoutMs)

fun httpRequest(url: String, postBody: String?, timeoutMs: Int = 20_000): String {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", "KiteApp/0.1 (Android)")
        if (postBody != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(postBody.toByteArray()) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        // Open-Meteo reports errors as JSON with a "reason"; let the parser surface that.
        if (code !in 200..299 && !text.trimStart().startsWith("{")) error("HTTP $code from ${URL(url).host}")
        return text
    } finally {
        c.disconnect()
    }
}
