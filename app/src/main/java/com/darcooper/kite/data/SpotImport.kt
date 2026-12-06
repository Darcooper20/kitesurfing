package com.darcooper.kite.data

import com.darcooper.kite.domain.distanceKm
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** A named point read from a file or a shared link, before it becomes a spot. */
data class ImportedPoint(val name: String, val lat: Double, val lon: Double, val kind: String = "")

/**
 * Reads spots from files the user chose (GPX, KML, GeoJSON, CSV) and from text shared by
 * another app (a map link, a geo: address or plain coordinates). Nothing here fetches
 * anything: the user brings the data.
 */
object SpotImport {
    class Result(val points: List<ImportedPoint>, val format: String, val skippedOtherSports: Int = 0)

    /** A new spot closer than this to an existing one is treated as the same place. */
    const val SAME_PLACE_KM = 0.3

    private fun ok(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    fun parseFile(text: String): Result {
        val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        val raw = when {
            t.startsWith("{") || t.startsWith("[") -> Result(geoJson(t), "GeoJSON")
            t.contains("<gpx", true) -> Result(gpx(t), "GPX")
            t.contains("<kml", true) || t.contains("<Placemark", true) -> Result(kml(t), "KML")
            else -> Result(csv(t), "CSV")
        }
        if (raw.points.isEmpty()) error("No places with coordinates were found. Supported: GPX, KML, GeoJSON, and CSV with name, lat and lon columns.")
        // A mixed-sport list (surf, dive, kite): keep only the kite rows when the file says which is which.
        val kinds = raw.points.map { it.kind.lowercase() }
        val kite = raw.points.filter { k -> listOf("kite", "wing").any { it in k.kind.lowercase() } }
        return if (kinds.any { it.isNotBlank() } && kite.isNotEmpty() && kite.size < raw.points.size)
            Result(kite, raw.format, raw.points.size - kite.size) else raw
    }

    private fun unescape(s: String) = s.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL), "$1")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").trim()

    private fun tag(block: String, name: String): String? =
        Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(block)?.groupValues?.get(1)?.let(::unescape)

    fun gpx(t: String): List<ImportedPoint> =
        Regex("<wpt\\b([^>]*?)(?:/>|>(.*?)</wpt>)", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(t).mapNotNull { m ->
            val attrs = m.groupValues[1]
            val lat = Regex("lat\\s*=\\s*[\"']([^\"']+)").find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = Regex("lon\\s*=\\s*[\"']([^\"']+)").find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            if (!ok(lat, lon)) return@mapNotNull null
            ImportedPoint(tag(m.groupValues[2], "name").orEmpty(), lat, lon, tag(m.groupValues[2], "type").orEmpty())
        }.toList()

    fun kml(t: String): List<ImportedPoint> =
        Regex("<Placemark\\b.*?</Placemark>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(t).mapNotNull { m ->
            val point = tag(m.value, "Point") ?: return@mapNotNull null
            val c = tag(point, "coordinates")?.split(",")?.map { it.trim() } ?: return@mapNotNull null
            val lon = c.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
            val lat = c.getOrNull(1)?.split(Regex("\\s"))?.first()?.toDoubleOrNull() ?: return@mapNotNull null
            if (!ok(lat, lon)) return@mapNotNull null
            ImportedPoint(tag(m.value, "name").orEmpty(), lat, lon)
        }.toList()

    private val NAME_KEYS = listOf("name", "title", "spot", "spot_name", "label")
    private val KIND_KEYS = listOf("sport", "sports", "type", "category", "activity", "kind", "discipline")
    private val LAT_KEYS = listOf("lat", "latitude", "y")
    private val LON_KEYS = listOf("lon", "lng", "long", "longitude", "x")

    private fun str(e: JsonElement?): String = when (e) {
        is JsonPrimitive -> if (e.isString) e.content else e.toString().takeIf { it != "null" }.orEmpty()
        is JsonArray -> e.joinToString(" ") { str(it) }
        else -> ""
    }

    private fun pick(o: JsonObject, keys: List<String>): JsonElement? =
        keys.firstNotNullOfOrNull { k -> o.entries.firstOrNull { it.key.equals(k, true) }?.value }

    fun geoJson(t: String): List<ImportedPoint> {
        val root = runCatching { Json.parseToJsonElement(t) }.getOrElse { error("That file is not valid JSON.") }
        val items: List<JsonElement> = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["features"] ?: root["spots"] ?: root["data"] ?: root["items"])?.let { it as? JsonArray } ?: listOf(root)
            else -> emptyList()
        }
        return items.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val props = (o["properties"] as? JsonObject) ?: o
            val geom = o["geometry"] as? JsonObject
            val (lat, lon) = if (geom != null) {
                if (str(geom["type"]) != "Point") return@mapNotNull null
                val c = geom["coordinates"]?.jsonArray ?: return@mapNotNull null
                ((c.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null) to ((c.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null)
            } else {
                (str(pick(o, LAT_KEYS)).toDoubleOrNull() ?: return@mapNotNull null) to (str(pick(o, LON_KEYS)).toDoubleOrNull() ?: return@mapNotNull null)
            }
            if (!ok(lat, lon)) return@mapNotNull null
            ImportedPoint(str(pick(props, NAME_KEYS)), lat, lon, str(pick(props, KIND_KEYS)))
        }
    }

    /** Splits one CSV line, honouring double quotes. */
    fun csvLine(line: String, sep: Char): List<String> {
        val out = ArrayList<String>(); val cur = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && line.getOrNull(i + 1) == '"' -> { cur.append('"'); i++ }
                ch == '"' -> q = !q
                ch == sep && !q -> { out.add(cur.toString().trim()); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        out.add(cur.toString().trim())
        return out
    }

    fun csv(t: String): List<ImportedPoint> {
        val lines = t.lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val sep = listOf(',', ';', '\t').maxBy { s -> lines[0].count { it == s } }
        val head = csvLine(lines[0], sep).map { it.lowercase() }
        fun col(keys: List<String>) = keys.firstNotNullOfOrNull { k -> head.indexOf(k).takeIf { it >= 0 } }
        val la = col(LAT_KEYS) ?: return emptyList()
        val lo = col(LON_KEYS) ?: return emptyList()
        val na = col(NAME_KEYS); val ki = col(KIND_KEYS)
        return lines.drop(1).mapNotNull { l ->
            val c = csvLine(l, sep)
            val lat = c.getOrNull(la)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = c.getOrNull(lo)?.toDoubleOrNull() ?: return@mapNotNull null
            if (!ok(lat, lon)) return@mapNotNull null
            ImportedPoint(na?.let { c.getOrNull(it) }.orEmpty(), lat, lon, ki?.let { c.getOrNull(it) }.orEmpty())
        }
    }

    private const val NUM = "(-?\\d{1,3}\\.\\d{3,})"
    private val LINK_PATTERNS = listOf(
        Regex("!3d$NUM!4d$NUM"),                                   // Google Maps place pin
        Regex("[?&](?:q|query|ll|sll|center|destination|daddr|loc)=(?:loc:)?$NUM(?:,|%2C)\\s*$NUM", RegexOption.IGNORE_CASE),
        Regex("geo:$NUM,$NUM", RegexOption.IGNORE_CASE),
        Regex("@$NUM,$NUM"),                                       // Google Maps view centre
        Regex("[?&]mlat=$NUM&mlon=$NUM"),                          // OpenStreetMap marker
        Regex("#map=\\d+/$NUM/$NUM"),                              // OpenStreetMap view
        Regex("[?&]lat=$NUM&(?:lon|lng)=$NUM", RegexOption.IGNORE_CASE),
        Regex("(?<![\\d.])$NUM\\s*[,;]\\s*$NUM(?![\\d.])"),        // plain "lat, lon"
    )

    /** Coordinates in shared text, or null when it holds none (a short link, for example). */
    fun parseShared(text: String): ImportedPoint? {
        val t = runCatching { java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
        for (candidate in listOf(text, t)) for (p in LINK_PATTERNS) {
            val m = p.find(candidate) ?: continue
            val lat = m.groupValues[1].toDouble(); val lon = m.groupValues[2].toDouble()
            if (ok(lat, lon)) return ImportedPoint(sharedName(text), lat, lon)
        }
        return null
    }

    /** The first link in shared text, for following a short link to its full address. */
    fun firstUrl(text: String): String? = Regex("https?://\\S+").find(text)?.value?.trimEnd('.', ',', ')')

    /** A name from the words shared alongside a link, when there are any. */
    fun sharedName(text: String): String {
        val geoLabel = Regex("geo:[^?]*\\?.*?q=[^(]*\\(([^)]+)\\)").find(text)?.groupValues?.get(1)
        if (geoLabel != null) return runCatching { java.net.URLDecoder.decode(geoLabel, "UTF-8") }.getOrDefault(geoLabel).trim()
        val words = text.replace(Regex("https?://\\S+"), " ").replace(Regex("geo:\\S+"), " ").replace(Regex("-?\\d+\\.\\d+\\s*[,;]\\s*-?\\d+\\.\\d+"), " ")
        return words.lines().map { it.trim() }.firstOrNull { it.length in 2..60 && it.any(Char::isLetter) }.orEmpty()
    }

    /** Drops points that sit on a spot already known, and duplicates inside the file itself. */
    fun fresh(points: List<ImportedPoint>, existing: List<Spot>): List<ImportedPoint> {
        val kept = ArrayList<ImportedPoint>()
        for (p in points) {
            if (existing.any { distanceKm(it.lat, it.lon, p.lat, p.lon) < SAME_PLACE_KM }) continue
            if (kept.any { distanceKm(it.lat, it.lon, p.lat, p.lon) < SAME_PLACE_KM }) continue
            kept.add(p)
        }
        return kept
    }
}
