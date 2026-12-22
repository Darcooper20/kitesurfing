package com.darcooper.kite.data

import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.compassNames
import com.darcooper.kite.domain.distanceKm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Weather stations of the Australian Bureau of Meteorology: several hundred, many of them on
 * piers, beacons and headlands, reporting every 10 to 30 minutes.
 *
 * The files come from the Bureau's anonymous FTP service, which it provides for automated
 * access; its website forbids scraping and is not touched. Material there is free for personal
 * use and may not be passed on or used commercially, so readings are fetched by the phone for
 * its owner and nothing is stored beyond a short cache.
 *
 * Two products are read for each state: IDx60920.xml, the latest reading of every station, and
 * IDx60910.tgz, an archive with the last 72 hours of every station.
 */
object Bom {
    const val HOST = "ftp.bom.gov.au"
    const val DIR = "/anon/gen/fwo/"
    const val PREFIX = "BOM:"
    const val KMH_TO_KN = 0.539957
    private const val MS_TO_KN = 1.943844

    /** Numbers at or below this stand for "no reading" in the Bureau's text files (-9999). */
    private const val MISSING = -9000.0

    /** Degrees a point may lie outside a state's box and still have that state's stations looked at. */
    private const val MARGIN_DEG = 0.7

    private fun box(south: Double, west: Double, north: Double, east: Double) = doubleArrayOf(south, west, north, east)

    /**
     * One state's files. The boxes are rough outlines, generous on purpose: a point in two boxes
     * just has two files read. NSW has two so that it does not swallow all of Victoria.
     */
    enum class State(val letter: Char, val label: String, val zone: String, private val boxes: List<DoubleArray>) {
        VIC('V', "Victoria", "Australia/Melbourne", listOf(box(-39.3, 140.9, -33.9, 150.1))),
        NSW('N', "New South Wales", "Australia/Sydney", listOf(box(-36.2, 140.9, -28.0, 153.7), box(-37.6, 148.0, -36.2, 153.7))),
        QLD('Q', "Queensland", "Australia/Brisbane", listOf(box(-29.3, 137.9, -9.0, 153.7))),
        SA('S', "South Australia", "Australia/Adelaide", listOf(box(-38.2, 128.9, -25.9, 141.1))),
        WA('W', "Western Australia", "Australia/Perth", listOf(box(-35.3, 112.5, -13.5, 129.1))),
        TAS('T', "Tasmania", "Australia/Hobart", listOf(box(-44.0, 143.5, -39.6, 148.7))),
        NT('D', "Northern Territory", "Australia/Darwin", listOf(box(-26.1, 128.9, -10.5, 138.1)));

        fun near(lat: Double, lon: Double, margin: Double) =
            boxes.any { lat in it[0] - margin..it[2] + margin && lon in it[1] - margin..it[3] + margin }

        fun overlaps(south: Double, west: Double, north: Double, east: Double) =
            boxes.any { south <= it[2] && north >= it[0] && west <= it[3] && east >= it[1] }
    }

    /** The states whose stations could be within reach of a point. Empty outside Australia. */
    fun statesNear(lat: Double, lon: Double): List<State> = State.entries.filter { it.near(lat, lon, MARGIN_DEG) }

    fun statesInBox(south: Double, west: Double, north: Double, east: Double): List<State> =
        State.entries.filter { it.overlaps(south, west, north, east) }

    /** True where the Bureau has stations, which is where its feed is worth mentioning. */
    fun covers(lat: Double, lon: Double) = statesNear(lat, lon).isNotEmpty()

    /**
     * Station ids carry [PREFIX], the state letter and the station's WMO number, which is what
     * the history files are named by. A station without a WMO number is listed under its Bureau
     * number after a '#', and has no history.
     */
    fun stationId(state: Char, wmo: String) = "$PREFIX$state$wmo"

    /** The state and WMO number in a station id, or null when it has no history file. */
    fun parseId(stationId: String): Pair<State, String>? {
        val rest = stationId.removePrefix(PREFIX)
        if (rest.length < 2 || !stationId.startsWith(PREFIX)) return null
        val state = State.entries.firstOrNull { it.letter == rest[0] } ?: return null
        val wmo = rest.drop(1)
        return if (wmo.all { it.isDigit() }) state to wmo else null
    }

    // ---- Latest readings (IDx60920.xml) --------------------------------------------------------

    /**
     * Every station in a state file that has a position, a time and a wind reading, nearest to
     * ([lat], [lon]) first. Knots and degrees are used where given; km/h and compass points are
     * converted otherwise. The day's maximum gust is a separate element and is not read.
     */
    fun parseLatest(input: InputStream, state: Char, lat: Double, lon: Double): List<Observation> {
        val out = ArrayList<Observation>()
        val factory = SAXParserFactory.newInstance()
        // The file arrives over an unencrypted connection: never let it name other things to load.
        for (f in listOf("http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false)) runCatching { factory.setFeature(f.first, f.second) }
        factory.newSAXParser().parse(input, object : DefaultHandler() {
            var station: Map<String, String>? = null
            var emitted = false
            var time: Long? = null
            var type: String? = null
            var units: String? = null
            val text = StringBuilder()
            var inElement = false
            var kn: Double? = null; var knKmh: Double? = null; var gust: Double? = null; var gustKmh: Double? = null
            var deg: Double? = null; var point: String? = null; var temp: Double? = null

            fun clear() { kn = null; knKmh = null; gust = null; gustKmh = null; deg = null; point = null; temp = null }

            override fun startElement(uri: String?, localName: String?, qName: String?, atts: Attributes) {
                when (qName?.ifEmpty { localName } ?: localName) {
                    "station" -> { station = (0 until atts.length).associate { atts.getQName(it) to atts.getValue(it) }; emitted = false; time = null; clear() }
                    "period" -> { time = periodTime(atts); clear() }
                    "element" -> { type = atts.getValue("type"); units = atts.getValue("units"); text.setLength(0); inElement = true }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) { if (inElement) text.append(ch, start, length) }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (qName?.ifEmpty { localName } ?: localName) {
                    "element" -> {
                        inElement = false
                        val raw = text.toString().trim()
                        val v = raw.toDoubleOrNull()?.takeIf { it > MISSING }
                        when (type) {
                            "wind_spd", "wind_spd_kt" -> kn = toKnots(v, units)
                            "wind_spd_kmh" -> knKmh = v?.times(KMH_TO_KN)
                            "wind_gust_spd", "gust_kt" -> gust = toKnots(v, units)
                            "gust_kmh" -> gustKmh = v?.times(KMH_TO_KN)
                            "wind_dir_deg" -> deg = v
                            "wind_dir" -> point = raw
                            "air_temperature", "air_temp" -> temp = v
                        }
                    }
                    "period" -> emit()
                    "station" -> { if (!emitted) emit(); station = null }
                }
            }

            fun emit() {
                emitted = true
                val s = station ?: return
                val sLat = s["lat"]?.toDoubleOrNull() ?: return
                val sLon = s["lon"]?.toDoubleOrNull() ?: return
                val t = time ?: return
                val speed = kn ?: knKmh ?: return
                val id = s["wmo-id"]?.takeIf { it.isNotBlank() }?.let { stationId(state, it) }
                    ?: s["bom-id"]?.takeIf { it.isNotBlank() }?.let { "$PREFIX$state#$it" } ?: return
                out += Observation(
                    stationId = id,
                    stationName = s["description"]?.takeIf { it.isNotBlank() } ?: titleCase(s["stn-name"].orEmpty()).ifBlank { "Station" },
                    lat = sLat, lon = sLon, epochSec = t, windKn = speed, gustKn = gust ?: gustKmh,
                    dirDeg = direction(speed, deg, point), tempC = temp,
                    distanceKm = distanceKm(lat, lon, sLat, sLon),
                )
            }
        })
        return out.groupBy { it.stationId }.map { (_, v) -> v.maxBy { it.epochSec } }.sortedBy { it.distanceKm }
    }

    private fun periodTime(atts: Attributes): Long? {
        fun parse(v: String?) = v?.let { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() }
        parse(atts.getValue("time-utc"))?.let { return it }
        for (i in 0 until atts.length) if (atts.getQName(i).contains("time")) parse(atts.getValue(i))?.let { return it }
        return null
    }

    private fun toKnots(v: Double?, units: String?): Double? = when (units?.lowercase()) {
        null -> v
        "km/h", "kmh" -> v?.times(KMH_TO_KN)
        "m/s" -> v?.times(MS_TO_KN)
        else -> v
    }

    /** The Bureau writes calm as speed 0, direction 0 or "CALM"; north is 360 or "N". */
    private fun direction(speedKn: Double, deg: Double?, point: String?): Double? =
        if (speedKn == 0.0 || point.equals("CALM", ignoreCase = true)) null
        else deg?.takeIf { it in 0.0..360.0 } ?: compassDeg(point)

    private fun compassDeg(point: String?): Double? =
        compassNames.indexOf(point?.trim()?.uppercase()).takeIf { it >= 0 }?.let { it * 22.5 }

    private fun titleCase(s: String): String {
        val sb = StringBuilder()
        var start = true
        for (c in s.lowercase()) { sb.append(if (start) c.uppercaseChar() else c); start = !c.isLetterOrDigit() && c != '\'' }
        return sb.toString()
    }

    // ---- 72-hour history (IDx60910.tgz) --------------------------------------------------------

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    private fun stamp(s: String?, zone: ZoneId): Long? =
        s?.trim()?.takeIf { it.length == 14 }?.let { runCatching { LocalDateTime.parse(it, STAMP).atZone(zone).toEpochSecond() }.getOrNull() }

    private fun num(s: String?): Double? = s?.trim()?.toDoubleOrNull()?.takeIf { it > MISSING }

    /** One row of a history file, whichever format it came in. Null when it has no time or no wind. */
    private fun sample(zone: ZoneId, f: (String) -> String?): WindSample? {
        val t = stamp(f("aifstime_utc"), ZoneOffset.UTC) ?: stamp(f("local_date_time_full"), zone) ?: return null
        val kn = num(f("wind_spd_kt")) ?: num(f("wind_spd_kmh"))?.times(KMH_TO_KN) ?: return null
        val gust = num(f("gust_kt")) ?: num(f("gust_kmh"))?.times(KMH_TO_KN)
        return WindSample(t, kn, gust, direction(kn, num(f("wind_dir_deg")), f("wind_dir")))
    }

    /** A station's reports from its JSON file, oldest first. [zone] is only used when a row has no UTC time. */
    fun parseHistoryJson(body: String, zone: ZoneId): List<WindSample> {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return emptyList()
        val data = (root["observations"] as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            sample(zone) { k -> (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content }
        }.distinctBy { it.epochSec }.sortedBy { it.epochSec }
    }

    /** The same from the older AXF text format: a [data] section of comma-separated rows under a header row. */
    fun parseHistoryAxf(body: String, zone: ZoneId): List<WindSample> {
        val lines = body.lines()
        val at = lines.indexOfFirst { it.trim() == "[data]" }
        if (at < 0 || at + 1 >= lines.size) return emptyList()
        val header = csv(lines[at + 1]).map { it.substringBefore('[').trim() }
        return lines.drop(at + 2).takeWhile { !it.startsWith("[") }.filter { it.isNotBlank() }.mapNotNull { line ->
            val cells = csv(line)
            sample(zone) { k -> header.indexOf(k).takeIf { it >= 0 }?.let { cells.getOrNull(it) } }
        }.distinctBy { it.epochSec }.sortedBy { it.epochSec }
    }

    private fun csv(line: String): List<String> {
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        for (c in line) when {
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> { out += cell.toString(); cell.setLength(0) }
            else -> cell.append(c)
        }
        out += cell.toString()
        return out
    }

    private val ENTRY = Regex("^ID[A-Z]60910\\.(\\d+)\\.(json|axf)$")
    private const val MAX_ENTRY = 4_000_000L

    /**
     * Reads a state's archive (a gzipped tar file) and returns the reports of every station in
     * it by WMO number. A station's JSON file is used when there is one, its AXF file otherwise.
     */
    fun parseArchive(input: InputStream, zone: ZoneId): Map<String, List<WindSample>> {
        val json = HashMap<String, List<WindSample>>()
        val axf = HashMap<String, List<WindSample>>()
        val tar = GZIPInputStream(input, 64 * 1024)
        val header = ByteArray(512)
        while (readFully(tar, header) && header.any { it != 0.toByte() }) {
            val size = octal(header, 124, 12) ?: break
            val type = header[156].toInt().toChar()
            val name = text(header, 0, 100).substringAfterLast('/')
            val padded = size + (512 - size % 512) % 512
            val m = if (type == '0' || type == '\u0000') ENTRY.find(name) else null
            if (m == null || size !in 1..MAX_ENTRY) { if (!skipFully(tar, padded)) break; continue }
            val bytes = ByteArray(size.toInt())
            if (!readFully(tar, bytes) || !skipFully(tar, padded - size)) break
            val body = String(bytes, Charsets.UTF_8)
            if (m.groupValues[2] == "json") json[m.groupValues[1]] = parseHistoryJson(body, zone) else axf[m.groupValues[1]] = parseHistoryAxf(body, zone)
        }
        return axf + json
    }

    private fun text(b: ByteArray, from: Int, len: Int): String {
        var end = from
        while (end < from + len && b[end] != 0.toByte()) end++
        return String(b, from, end - from, Charsets.ISO_8859_1)
    }

    private fun octal(b: ByteArray, from: Int, len: Int): Long? = text(b, from, len).trim().ifEmpty { "0" }.toLongOrNull(8)

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var n = 0
        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) return false; n += r }
        return true
    }

    private fun skipFully(input: InputStream, count: Long): Boolean {
        var left = count
        val scratch = ByteArray(8192)
        while (left > 0) { val r = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt()); if (r < 0) return false; left -= r }
        return true
    }

    /** The feed the app uses. Tests build their own [BomFeed] over made-up files. */
    val feed = BomFeed()
}

/**
 * Downloads and caches the Bureau's files. [fetch] turns a file name such as IDV60920.xml into
 * its bytes; [nowMs] is the clock. The latest readings are kept for 10 minutes and the history
 * archives for 30, which is how often the Bureau replaces them.
 */
class BomFeed(
    private val fetch: (String) -> ByteArray = { Ftp.bytes(Bom.HOST, Bom.DIR + it, timeoutMs = 12_000) },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** How the last download went, in words, for the app to show when the feed is not working. */
    class Status(val atMs: Long, val ok: Boolean, val text: String)

    @Volatile var status: Status? = null
        private set

    private class Cached<T>(val atMs: Long, val value: T?, val failure: Exception? = null)

    private val latest = HashMap<Char, Cached<List<Observation>>>()
    private val archives = HashMap<Char, Cached<Map<String, List<WindSample>>>>()
    private val lock = Mutex()

    /**
     * One download at a time. A failure is remembered for [RETRY_MS]: FTP is blocked on some
     * networks, and without this every screen would wait out the timeout again.
     */
    private suspend fun <T> cached(store: HashMap<Char, Cached<T>>, state: Bom.State, keepMs: Long, load: () -> Pair<T, String>): T = lock.withLock {
        val now = nowMs()
        store[state.letter]?.let { c ->
            if (c.value != null && now - c.atMs < keepMs) return@withLock c.value
            if (c.failure != null && now - c.atMs < RETRY_MS) throw c.failure
        }
        withContext(Dispatchers.IO) {
            try {
                val (value, note) = load()
                store[state.letter] = Cached(now, value)
                status = Status(now, true, note)
                value
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                store[state.letter] = Cached(now, null, e)
                status = Status(now, false, Net.words(e))
                throw e
            }
        }
    }

    private suspend fun stations(state: Bom.State): List<Observation> = cached(latest, state, LATEST_MS) {
        val name = "ID${state.letter}60920.xml"
        val list = Bom.parseLatest(fetch(name).inputStream(), state.letter, 0.0, 0.0)
        list to "${list.size} stations with wind in $name"
    }

    private suspend fun archive(state: Bom.State): Map<String, List<WindSample>> = cached(archives, state, ARCHIVE_MS) {
        val name = "ID${state.letter}60910.tgz"
        val map = Bom.parseArchive(fetch(name).inputStream(), ZoneId.of(state.zone))
        map to "72 hours of ${map.size} stations in $name"
    }

    /** Stations of the given states. One state failing does not hide another; all failing is an error. */
    private suspend fun stationsOf(states: List<Bom.State>): List<Observation> {
        var failure: Exception? = null
        var any = false
        val all = states.flatMap { s ->
            try { stations(s).also { any = true } } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = failure ?: e; emptyList() }
        }
        if (!any) failure?.let { throw it }
        return all
    }

    /** Stations within [radiusKm] of a point that reported in the last [Metar.MAX_AGE_SEC], nearest first. */
    suspend fun near(lat: Double, lon: Double, radiusKm: Double = 60.0): List<Observation> {
        val states = Bom.statesNear(lat, lon)
        if (states.isEmpty()) return emptyList()
        val all = stationsOf(states)
        val now = nowMs() / 1000
        return all.map { it.copy(distanceKm = distanceKm(lat, lon, it.lat, it.lon)) }
            .filter { it.distanceKm <= radiusKm && now - it.epochSec <= Metar.MAX_AGE_SEC }.sortedBy { it.distanceKm }
    }

    /** Stations inside a map view, nearest its centre first. */
    suspend fun inBox(south: Double, west: Double, north: Double, east: Double): List<Observation> {
        val states = Bom.statesInBox(south, west, north, east)
        if (states.isEmpty()) return emptyList()
        val all = stationsOf(states)
        val now = nowMs() / 1000
        val lat = (south + north) / 2
        val lon = (west + east) / 2
        return all.filter { it.lat in south..north && it.lon in west..east && now - it.epochSec <= Metar.MAX_AGE_SEC }
            .map { it.copy(distanceKm = distanceKm(lat, lon, it.lat, it.lon)) }.sortedBy { it.distanceKm }.take(60)
    }

    /** A station's reports over the last [hours] (72 at most), oldest first. */
    suspend fun history(stationId: String, hours: Int): List<WindSample> {
        val (state, wmo) = Bom.parseId(stationId) ?: return emptyList()
        val from = nowMs() / 1000 - hours * 3600L
        return archive(state)[wmo].orEmpty().filter { it.epochSec >= from }
    }

    private companion object {
        const val LATEST_MS = 10 * 60 * 1000L
        const val ARCHIVE_MS = 30 * 60 * 1000L
        const val RETRY_MS = 5 * 60 * 1000L
    }
}

/**
 * Stations from several services as one list, nearest first. Where two services report the
 * same place (an airport is in both the METAR and the Bureau lists) the newer reading is kept.
 */
fun mergeStations(all: List<Observation>, limit: Int = 4, sameKm: Double = 2.0): List<Observation> {
    val kept = ArrayList<Observation>()
    for (o in all.sortedBy { it.distanceKm }) {
        val i = kept.indexOfFirst { distanceKm(it.lat, it.lon, o.lat, o.lon) <= sameKm }
        if (i < 0) kept += o else if (o.epochSec > kept[i].epochSec) kept[i] = o
    }
    return kept.sortedBy { it.distanceKm }.take(limit)
}

/** Measured wind from every service that covers a place: airports worldwide, NOAA buoys, Bureau stations. */
object Stations {
    /**
     * The nearest reporting stations, at most four. A service that fails is passed over while
     * another has a station to show; see [combine].
     * The Bureau's files come over FTP, which is slower and blocked on some networks, so when
     * the other services answer first their stations are handed to [partial] straight away.
     */
    suspend fun near(lat: Double, lon: Double, partial: ((List<Observation>) -> Unit)? = null): List<Observation> = gather(
        quick = buildList<suspend () -> List<Observation>> {
            add { Metar.fetch(lat, lon) }
            if (Ndbc.covers(lon)) add { Ndbc.near(lat, lon) }
        },
        slow = if (Bom.covers(lat, lon)) ({ Bom.feed.near(lat, lon) }) else null,
        partial = partial,
    )

    /** Runs the services side by side and merges what they return. See [near]. */
    suspend fun gather(
        quick: List<suspend () -> List<Observation>>, slow: (suspend () -> List<Observation>)?,
        partial: ((List<Observation>) -> Unit)? = null,
    ): List<Observation> = coroutineScope {
        val late = slow?.let { async { runCatching { it() } } }
        val first = quick.map { async { runCatching { it() } } }.awaitAll()
        if (late != null && partial != null && !late.isCompleted) {
            first.flatMap { it.getOrDefault(emptyList()) }.takeIf { it.isNotEmpty() }?.let { partial(mergeStations(it)) }
        }
        combine(first + listOfNotNull(late?.await()), limit = 4)
    }

    /**
     * What the services returned, as one list. When nothing was found and a service failed, the
     * failure is reported: that there is no station is only known once every service has answered.
     */
    private fun combine(all: List<Result<List<Observation>>>, limit: Int): List<Observation> {
        val failures = all.mapNotNull { it.exceptionOrNull() }
        failures.firstOrNull { it is CancellationException }?.let { throw it }
        val found = all.flatMap { it.getOrDefault(emptyList()) }
        if (found.isEmpty()) failures.firstOrNull()?.let { throw it }
        return mergeStations(found, limit)
    }

    /** Stations inside a map view from every service that has any there. */
    suspend fun inBox(south: Double, west: Double, north: Double, east: Double): List<Observation> = coroutineScope {
        val jobs = buildList {
            add(async { runCatching { Metar.fetchBox(south, west, north, east) } })
            if (Ndbc.covers((west + east) / 2)) add(async { runCatching { Ndbc.inBox(south, west, north, east) } })
            if (Bom.statesInBox(south, west, north, east).isNotEmpty()) add(async { runCatching { Bom.feed.inBox(south, west, north, east) } })
        }.awaitAll()
        combine(jobs, limit = 120)
    }

    /** Reports from one station over the last [hours], oldest first, from whichever service it belongs to. */
    suspend fun historyOf(stationId: String, hours: Int): List<WindSample> = when {
        stationId.startsWith(Bom.PREFIX) -> Bom.feed.history(stationId, hours)
        stationId.startsWith(Ndbc.PREFIX) -> Ndbc.history(stationId, hours)
        else -> Metar.history(stationId, hours)
    }

    /** Longest history a station's service keeps, in hours: what a week-long check can really cover. */
    fun historyHours(stationId: String): Int = if (stationId.startsWith(Bom.PREFIX)) 72 else 168
}
