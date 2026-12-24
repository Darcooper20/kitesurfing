package com.darcooper.kite.data

import com.darcooper.kite.domain.NodeSeries
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.isThunder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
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

    /**
     * Which point of a model's grid stands for a place. Left alone the service takes one on land,
     * and over land the wind is slower than on the beach. Set against a year of measurements at 27
     * beaches and piers, the point on land had 50% as many days of 15 kn as were measured and the
     * one on water 95%: see README. Where there is no water near, an answer comes all the same.
     */
    private const val ON_WATER = "&cell_selection=sea"

    /** A point on land of about the place's height, what the service takes by itself. */
    private const val ON_LAND = "&cell_selection=land"

    /** The point nearest to the place, land or water: for the map, and for a weather station, which may stand on either. */
    private const val AS_IT_LIES = "&cell_selection=nearest"

    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&hourly=wind_speed_10m,wind_gusts_10m,wind_direction_10m,temperature_2m,precipitation_probability,precipitation,weather_code,is_day" +
            "&models=" + WindModel.forLocation(lat, lon).joinToString(",") { it.apiName } +
            "&wind_speed_unit=kn&timezone=auto&past_days=$PAST_DAYS&forecast_days=$FORECAST_DAYS" + ON_WATER

    fun marineUrl(lat: Double, lon: Double): String =
        "https://marine-api.open-meteo.com/v1/marine?latitude=$lat&longitude=$lon" +
            "&hourly=sea_surface_temperature,sea_level_height_msl,wave_height" +
            "&timezone=auto&past_days=$PAST_DAYS&forecast_days=$MARINE_DAYS"

    /**
     * The weather over the land beside kite spots, asked for because of its thunderstorms. In warm
     * weather they build over land, and a beach lies between the two points. From December 2025 to
     * April 2026 one model had lightning now or within 2 hours in 204 daylight hours at the land
     * points of Victoria's starter spots and in 108 at their water points, 78 of them the same.
     */
    fun stormUrl(points: List<Pair<Double, Double>>, days: Int, pastDays: Int = 0): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&hourly=weather_code&timezone=auto&past_days=$pastDays&forecast_days=$days" + ON_LAND

    /** The weather of each hour of [times] over [water], but a thunderstorm when there is one over [land]. Not known where the land's is not. */
    private fun withStorms(times: List<String>, water: List<Int?>, land: Map<String, Int?>): List<Int?> = times.mapIndexed { i, t ->
        val w = water.getOrNull(i); val l = land[t]
        if (isThunder(w)) w else if (l == null || isThunder(l)) l else w
    }

    private fun parseStorms(body: String): List<Map<String, Int?>> = places(body).map { o ->
        localTimes(o).zip(doubles(o["hourly"]!!.jsonObject, "weather_code").map { it?.toInt() }).toMap()
    }

    /**
     * The hours of an answer on the clocks of its place. The models reckon in full hours of Greenwich. For a place that
     * is not full hours away from there Open-Meteo prints its full hour all the same, next to the values for 30 minutes
     * later in Adelaide and Darwin, 45 minutes later in Eucla, and 30 minutes earlier in Newfoundland. All four were
     * compared on 24 December 2026 with the same answer on Greenwich's clock: wind, rain, weather, daylight and sea
     * (its issue 2163). A time that is not a full hour is left alone, so nothing changes once it prints the right one.
     */
    private fun localTimes(o: JsonObject): List<String> {
        val times = strings(o["hourly"]!!.jsonObject, "time")
        val offMin = (o["utc_offset_seconds"]?.jsonPrimitive?.intOrNull ?: 0) % 3600 / 60L
        return if (offMin == 0L) times
        else times.map { if (it.endsWith(":00")) java.time.LocalDateTime.parse(it).plusMinutes(offMin).toString() else it }
    }

    /** The forecast of a kite spot. Without the thunderstorms over the land it counts as failed, since it could not say that it leaves them out. */
    suspend fun fetchWind(lat: Double, lon: Double, get: (String) -> String = { httpGet(it) }): Forecast = withContext(Dispatchers.IO) {
        val land = async { parseStorms(get(stormUrl(listOf(lat to lon), FORECAST_DAYS, PAST_DAYS))).single() }
        val f = parseForecast(get(forecastUrl(lat, lon)))
        f.copy(weatherCode = withStorms(f.times, f.weatherCode, land.await()))
    }

    /** Water temperature, waves and sea level. Inland the answer is empty values, not an error. */
    suspend fun fetchSea(lat: Double, lon: Double): Marine = withContext(Dispatchers.IO) { parseMarine(httpGet(marineUrl(lat, lon))) }

    /** Most locations to ask for in one current-wind request. */
    const val MAX_BATCH = 40

    fun currentUrl(points: List<Pair<Double, Double>>): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&current=wind_speed_10m,wind_gusts_10m,wind_direction_10m&wind_speed_unit=kn$ON_WATER&timezone=auto"

    /** Current best-match wind for several points in one request, in the order given. */
    suspend fun fetchCurrent(points: List<Pair<Double, Double>>): List<NowWind> = withContext(Dispatchers.IO) {
        parseCurrent(httpGet(currentUrl(points)), System.currentTimeMillis())
    }

    /** The answer for each place, in the order asked. Open-Meteo returns one object for a single point and an array for several. */
    private fun places(body: String): List<JsonObject> {
        val root = Json.parseToJsonElement(body)
        val items = if (root is JsonArray) root.map { it.jsonObject } else listOf(root.jsonObject)
        return items.onEach { o -> o["reason"]?.let { error("Open-Meteo: ${it.jsonPrimitive.content}") } }
    }

    fun parseCurrent(body: String, nowMs: Long): List<NowWind> {
        return places(body).map { o ->
            val c = o["current"]?.jsonObject
            fun d(k: String) = c?.get(k)?.takeIf { it !is JsonNull }?.jsonPrimitive?.doubleOrNull
            NowWind(d("wind_speed_10m"), d("wind_gusts_10m"), d("wind_direction_10m"), nowMs,
                o["utc_offset_seconds"]?.jsonPrimitive?.doubleOrNull?.toInt())
        }
    }

    fun gridUrl(points: List<Pair<Double, Double>>): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&hourly=wind_speed_10m,wind_direction_10m,wind_gusts_10m,precipitation&wind_speed_unit=kn&forecast_days=$FORECAST_DAYS&timezone=GMT" + AS_IT_LIES

    /** Hourly best-match wind (UTC) for several points in one request, in the order given. */
    suspend fun fetchGrid(points: List<Pair<Double, Double>>): List<NodeSeries> = withContext(Dispatchers.IO) {
        parseGrid(httpGet(gridUrl(points), 45_000), System.currentTimeMillis())
    }

    fun parseGrid(body: String, nowMs: Long): List<NodeSeries> {
        return places(body).map { o ->
            val hourly = o["hourly"]!!.jsonObject
            val first = strings(hourly, "time").firstOrNull() ?: error("Open-Meteo: empty grid response")
            val startHour = java.time.LocalDateTime.parse(first).toEpochSecond(java.time.ZoneOffset.UTC) / 3600
            NodeSeries(startHour, doubles(hourly, "wind_speed_10m"), doubles(hourly, "wind_direction_10m"), nowMs,
                doubles(hourly, "wind_gusts_10m"), doubles(hourly, "precipitation"))
        }
    }

    fun waveGridUrl(points: List<Pair<Double, Double>>): String =
        "https://marine-api.open-meteo.com/v1/marine?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&hourly=wave_height&forecast_days=$MARINE_DAYS&timezone=GMT"

    /** Hourly wave height (UTC) for several points in one request, in the order given. */
    suspend fun fetchWaveGrid(points: List<Pair<Double, Double>>): List<com.darcooper.kite.domain.WaveSeries> = withContext(Dispatchers.IO) {
        parseWaveGrid(httpGet(waveGridUrl(points), 45_000), System.currentTimeMillis())
    }

    fun parseWaveGrid(body: String, nowMs: Long): List<com.darcooper.kite.domain.WaveSeries> {
        return places(body).map { o ->
            val hourly = o["hourly"]!!.jsonObject
            val first = strings(hourly, "time").firstOrNull() ?: error("Open-Meteo: empty wave response")
            val startHour = java.time.LocalDateTime.parse(first).toEpochSecond(java.time.ZoneOffset.UTC) / 3600
            com.darcooper.kite.domain.WaveSeries(startHour, doubles(hourly, "wave_height"), nowMs)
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
            times = localTimes(root),
            utcOffsetSec = root["utc_offset_seconds"]?.jsonPrimitive?.intOrNull ?: 0,
            airTempC = best(hourly, "temperature_2m"),
            models = models,
            rainPct = best(hourly, "precipitation_probability"),
            rainMm = best(hourly, "precipitation"),
            weatherCode = best(hourly, "weather_code").map { it?.toInt() },
            isDay = best(hourly, "is_day").map { it?.toInt() },
            zone = root["timezone"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    fun parseMarine(body: String): Marine {
        val root = parseRoot(body)
        val hourly = root["hourly"]!!.jsonObject
        return Marine(
            times = localTimes(root),
            seaTempC = doubles(hourly, "sea_surface_temperature"),
            seaLevelM = doubles(hourly, "sea_level_height_msl"),
            waveHeightM = doubles(hourly, "wave_height"),
        )
    }

    /** Best-match series. With several models the key carries the model name; with one it does not. */
    private fun best(hourly: JsonObject, key: String): List<Double?> =
        doubles(hourly, "${key}_${WindModel.BEST.apiName}").ifEmpty { doubles(hourly, key) }

    fun briefUrl(points: List<Pair<Double, Double>>, days: Int): String =
        "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&hourly=wind_speed_10m,wind_gusts_10m,wind_direction_10m,is_day,weather_code" +
            "&wind_speed_unit=kn&forecast_days=$days&timezone=auto" + ON_WATER

    /** Hourly best-match outlook, each place in its own local time, in the order given. As with [fetchWind], both answers are needed. */
    suspend fun fetchBrief(points: List<Pair<Double, Double>>, days: Int = 3, get: (String) -> String = { httpGet(it, 30_000) }): List<Brief> = withContext(Dispatchers.IO) {
        val land = async { parseStorms(get(stormUrl(points, days))) }
        parseBrief(get(briefUrl(points, days)), System.currentTimeMillis()).zip(land.await()) { b, l -> b.copy(weatherCode = withStorms(b.times, b.weatherCode, l)) }
    }

    fun parseBrief(body: String, nowMs: Long): List<Brief> {
        return places(body).map { o ->
            val h = o["hourly"]!!.jsonObject
            Brief(
                times = localTimes(o),
                utcOffsetSec = o["utc_offset_seconds"]?.jsonPrimitive?.intOrNull ?: 0,
                speedKn = doubles(h, "wind_speed_10m"),
                gustKn = doubles(h, "wind_gusts_10m"),
                dirDeg = doubles(h, "wind_direction_10m"),
                isDay = doubles(h, "is_day").map { it?.toInt() },
                weatherCode = doubles(h, "weather_code").map { it?.toInt() },
                fetchedAtMs = nowMs,
                zone = o["timezone"]?.jsonPrimitive?.contentOrNull ?: "",
            )
        }
    }

    const val CHECK_DAYS = 7

    fun checkUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&hourly=wind_speed_10m,wind_direction_10m" +
            "&models=" + WindModel.forLocation(lat, lon).joinToString(",") { it.apiName } +
            "&wind_speed_unit=kn&timezone=GMT&past_days=$CHECK_DAYS&forecast_days=1" + AS_IT_LIES

    /** What each model said for the last [CHECK_DAYS] days at a point, to set against a station there. */
    suspend fun fetchCheck(lat: Double, lon: Double): Map<WindModel, List<com.darcooper.kite.domain.WindSample>> = withContext(Dispatchers.IO) {
        parseCheck(httpGet(checkUrl(lat, lon), 30_000), System.currentTimeMillis() / 1000)
    }

    /** Hours after [nowSec] are forecast, not history, and are dropped. */
    fun parseCheck(body: String, nowSec: Long): Map<WindModel, List<com.darcooper.kite.domain.WindSample>> {
        val hourly = parseRoot(body)["hourly"]!!.jsonObject
        val times = strings(hourly, "time").map { java.time.LocalDateTime.parse(it).toEpochSecond(java.time.ZoneOffset.UTC) }
        return WindModel.entries.associateWith { m ->
            val kn = doubles(hourly, "wind_speed_10m_${m.apiName}")
            val dir = doubles(hourly, "wind_direction_10m_${m.apiName}")
            times.indices.mapNotNull { i ->
                val v = kn.getOrNull(i) ?: return@mapNotNull null
                if (times[i] > nowSec) null else com.darcooper.kite.domain.WindSample(times[i], v, null, dir.getOrNull(i))
            }
        }.filterValues { it.isNotEmpty() }
    }

    /** How far back past hours can be asked for. The server refused 103 days and served 93 when tried in December 2026. */
    const val PAST_LIMIT_DAYS = 90

    private fun utcDay(ms: Long) = java.time.Instant.ofEpochMilli(ms).atOffset(java.time.ZoneOffset.UTC).toLocalDate()
    private fun utcSec(t: String) = java.time.LocalDateTime.parse(t).toEpochSecond(java.time.ZoneOffset.UTC)

    fun pastWindUrl(lat: Double, lon: Double, startMs: Long, endMs: Long): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&hourly=wind_speed_10m,wind_gusts_10m,wind_direction_10m" +
            "&wind_speed_unit=kn&timezone=GMT&start_date=${utcDay(startMs - 3_600_000)}&end_date=${utcDay(endMs + 3_600_000)}" + ON_WATER

    /** What the best-match model says for hours gone by, for a session logged days later. */
    suspend fun fetchPastWind(lat: Double, lon: Double, startMs: Long, endMs: Long): List<com.darcooper.kite.domain.WindSample> =
        withContext(Dispatchers.IO) { parsePastWind(httpGet(pastWindUrl(lat, lon, startMs, endMs))) }

    fun parsePastWind(body: String): List<com.darcooper.kite.domain.WindSample> {
        val h = parseRoot(body)["hourly"]!!.jsonObject
        val kn = best(h, "wind_speed_10m"); val gust = best(h, "wind_gusts_10m"); val dir = best(h, "wind_direction_10m")
        return strings(h, "time").mapIndexedNotNull { i, t ->
            kn.getOrNull(i)?.let { com.darcooper.kite.domain.WindSample(utcSec(t), it, gust.getOrNull(i), dir.getOrNull(i)) }
        }
    }

    /** How far back sea levels are asked for. In December 2026 the service had them for December 2025 and none for January 2024. */
    const val PAST_SEA_LIMIT_DAYS = 365

    fun pastSeaUrl(lat: Double, lon: Double, startMs: Long, endMs: Long): String =
        "https://marine-api.open-meteo.com/v1/marine?latitude=$lat&longitude=$lon&hourly=sea_level_height_msl&timezone=GMT" +
            "&start_date=${utcDay(startMs - 3_600_000)}&end_date=${utcDay(endMs + 3_600_000)}"

    /** Sea level for hours gone by, as epoch seconds to metres. Hours without a value are left out. */
    suspend fun fetchPastSea(lat: Double, lon: Double, startMs: Long, endMs: Long): List<Pair<Long, Double>> =
        withContext(Dispatchers.IO) { parsePastSea(httpGet(pastSeaUrl(lat, lon, startMs, endMs), 30_000)) }

    fun parsePastSea(body: String): List<Pair<Long, Double>> {
        val h = parseRoot(body)["hourly"]!!.jsonObject
        val lv = doubles(h, "sea_level_height_msl")
        return strings(h, "time").mapIndexedNotNull { i, t -> lv.getOrNull(i)?.let { utcSec(t) to it } }
    }

    fun seaLevelUrl(points: List<Pair<Double, Double>>, days: Int): String =
        "https://marine-api.open-meteo.com/v1/marine?latitude=" + points.joinToString(",") { it.first.toString() } +
            "&longitude=" + points.joinToString(",") { it.second.toString() } +
            "&hourly=sea_level_height_msl&forecast_days=${minOf(days, MARINE_DAYS)}&timezone=auto"

    /** Hourly sea level per point as local time to metres, in the order given. */
    suspend fun fetchSeaLevels(points: List<Pair<Double, Double>>, days: Int = 3): List<Map<String, Double>> = withContext(Dispatchers.IO) {
        parseSeaLevels(httpGet(seaLevelUrl(points, days), 30_000))
    }

    fun parseSeaLevels(body: String): List<Map<String, Double>> {
        return places(body).map { o ->
            val h = o["hourly"]!!.jsonObject
            val lv = doubles(h, "sea_level_height_msl")
            localTimes(o).mapIndexedNotNull { i, t -> lv.getOrNull(i)?.let { t to it } }.toMap()
        }
    }

    /**
     * Briefs with the sea level added for the spots that have a tide limit. A failed sea level
     * request leaves the briefs as they are: the tide is then not checked, which the caller cannot
     * tell from a spot with no limit, so windows may show that the tide would rule out.
     */
    suspend fun fetchBriefWithTide(spots: List<Spot>, days: Int = 3): List<Brief> {
        val briefs = fetchBrief(spots.map { it.lat to it.lon }, days)
        val tidal = spots.withIndex().filter { it.value.minTideM != null }
        if (tidal.isEmpty()) return briefs
        val levels = runCatching { fetchSeaLevels(tidal.map { it.value.lat to it.value.lon }, days) }.getOrNull() ?: return briefs
        val out = briefs.toMutableList()
        tidal.zip(levels).forEach { (s, lv) -> out[s.index] = briefs[s.index].withSea(lv) }
        return out
    }

    fun seasonUrl(lat: Double, lon: Double, firstYear: Int, lastYear: Int): String =
        "https://archive-api.open-meteo.com/v1/archive?latitude=$lat&longitude=$lon&start_date=$firstYear-01-01&end_date=$lastYear-12-31" +
            "&hourly=wind_speed_10m,wind_direction_10m&wind_speed_unit=kn&timezone=GMT" + ON_WATER

    /** The wind of whole years gone by, hour by hour, as weather models have worked it out from the observations of the time. */
    suspend fun fetchSeason(lat: Double, lon: Double, firstYear: Int, lastYear: Int): PastWind =
        withContext(Dispatchers.IO) { parseSeason(httpGet(seasonUrl(lat, lon, firstYear, lastYear), 90_000)) }

    fun parseSeason(body: String): PastWind = pastWind(parseRoot(body)["hourly"]!!.jsonObject, "")
        .also { w -> check((0 until w.hours).any { w.knAt(it) != null }) { "no past wind is kept for this place" } }

    /** The earliest forecasts kept for looking back at, in days before the hour they are for. */
    const val AHEAD_DAYS = 7

    fun aheadUrl(lat: Double, lon: Double): String =
        "https://previous-runs-api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&hourly=" +
            (0..AHEAD_DAYS).joinToString(",") { "wind_speed_10m${madeAhead(it)},wind_direction_10m${madeAhead(it)}" } +
            "&wind_speed_unit=kn&timezone=GMT&past_days=$PAST_LIMIT_DAYS&forecast_days=1" + ON_WATER

    private fun madeAhead(days: Int) = if (days == 0) "" else "_previous_day$days"

    /** What the best-match model said for the last [PAST_LIMIT_DAYS] days: its last word, and what it had said 1 to [AHEAD_DAYS] days earlier. The service has been seen to take 52 s over it. */
    suspend fun fetchAhead(lat: Double, lon: Double): Pair<PastWind, Map<Int, PastWind>> =
        withContext(Dispatchers.IO) { parseAhead(httpGet(aheadUrl(lat, lon), 90_000), System.currentTimeMillis() / 1000) }

    /** Hours after [nowSec] have no last word yet and are left empty. */
    fun parseAhead(body: String, nowSec: Long): Pair<PastWind, Map<Int, PastWind>> {
        val h = parseRoot(body)["hourly"]!!.jsonObject
        return pastWind(h, "", nowSec) to (1..AHEAD_DAYS).filter { "wind_speed_10m${madeAhead(it)}" in h }.associateWith { pastWind(h, madeAhead(it), nowSec) }
    }

    private fun pastWind(hourly: JsonObject, suffix: String, nowSec: Long = Long.MAX_VALUE): PastWind {
        val start = utcSec(strings(hourly, "time").firstOrNull() ?: error("Open-Meteo: no wind for this place"))
        val kn = doubles(hourly, "wind_speed_10m$suffix").mapIndexed { i, v -> v.takeIf { start + i * 3600L <= nowSec } }
        return PastWind.of(start, kn, doubles(hourly, "wind_direction_10m$suffix"))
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

private fun refused(code: Int, host: String): Nothing = if (code == 502) throw BadGateway(host) else error("HTTP $code from $host")

/** Raw bytes of a small file, such as a map tile. */
fun httpBytes(url: String, timeoutMs: Int = 20_000): ByteArray = Net.request {
    Net.check(URL(url).host)
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", "KiteApp/0.1 (Android)")
        if (c.responseCode !in 200..299) refused(c.responseCode, URL(url).host)
        c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}

fun httpRequest(url: String, postBody: String?, timeoutMs: Int = 20_000): String = Net.request {
    Net.check(URL(url).host)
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
        if (code !in 200..299 && !text.trimStart().startsWith("{")) refused(code, URL(url).host)
        text
    } finally {
        c.disconnect()
    }
}
