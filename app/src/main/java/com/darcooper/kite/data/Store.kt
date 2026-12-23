package com.darcooper.kite.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.keepForecasts
import com.darcooper.kite.domain.keepOutlook
import com.darcooper.kite.domain.snapshotOf
import java.io.File

/** A file that could not be read. [recovered]: the copy before it was there to go back to. */
@kotlinx.serialization.Serializable
data class StoreProblem(val file: String, val recovered: Boolean)

/**
 * Everything the app remembers, kept as small JSON files in the app's private folder.
 *
 * What the user typed in ([PRECIOUS]) cannot be downloaded again, so each of those files keeps
 * the version before it as "name.last". A file that cannot be read is set aside as
 * "name.damaged-1", never overwritten, and the version before it is used.
 */
class Store(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** Versions before 0.15.0 read the wind over land, where it is slower than on the beach. What they saved of it would pass for the wind over the water, so it goes, once. */
    init {
        synchronized(fileLock) {
            val done = File(dir, "over_water")
            if (!done.exists()) {
                dir.listFiles { f -> Regex("(now|widget|cache_.*|kept_.*)\\.json").matches(f.name) }?.forEach { it.delete() }
                runCatching { done.createNewFile() }
            }
        }
    }

    /** Spots the user added, plus edited copies of seed or OSM spots (same id overrides). */
    fun loadUserSpots(): List<Spot> = read("spots_user.json", Spot.serializer())
    fun saveUserSpots(v: List<Spot>) = write("spots_user.json", Spot.serializer(), v)

    fun loadOsmSpots(): List<Spot> = read("spots_osm.json", Spot.serializer())
    fun saveOsmSpots(v: List<Spot>) = write("spots_osm.json", Spot.serializer(), v)

    fun loadMarkers(): List<MapMarker> = read("markers.json", MapMarker.serializer())
    fun saveMarkers(v: List<MapMarker>) = write("markers.json", MapMarker.serializer(), v)

    fun loadKites(): List<Kite> = read("kites.json", Kite.serializer())
    fun saveKites(v: List<Kite>) = write("kites.json", Kite.serializer(), v)

    fun loadSessions(): List<Session> = read("sessions.json", Session.serializer())
    fun saveSessions(v: List<Session>) = write("sessions.json", Session.serializer(), v)

    fun loadFavourites(): Set<String> = read("favourites.json", String.serializer()).toSet()
    fun saveFavourites(v: Set<String>) = write("favourites.json", String.serializer(), v.toList())

    /** The session in progress, kept on disk so it survives the app being closed on the beach. */
    fun loadActive(): ActiveSession? = readOne("active.json", ActiveSession.serializer())
    fun saveActive(v: ActiveSession?) {
        if (v != null) return writeOne("active.json", ActiveSession.serializer(), v)
        synchronized(fileLock) { File(dir, "active.json").delete(); File(dir, "active.json.last").delete() }
    }

    fun loadSettings(): Settings = readOne("settings.json", Settings.serializer()) ?: Settings()
    fun saveSettings(v: Settings) = writeOne("settings.json", Settings.serializer(), v)

    // ---- Offline copies of the last downloads ---------------------------------------------

    private fun cacheFile(spotId: String) = "cache_" + spotId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
    fun loadConditions(spotId: String): SpotConditions? = readOne(cacheFile(spotId), SpotConditions.serializer(), compact)
    fun saveConditions(spotId: String, v: SpotConditions) = writeOne(cacheFile(spotId), SpotConditions.serializer(), v, compact)
    fun dropConditions(spotId: String) { File(dir, cacheFile(spotId)).delete() }

    // ---- Forecasts kept as they stood, to compare with what happened ---------------------------

    private fun keptFile(spotId: String) = "kept_" + spotId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
    fun loadKept(spotId: String): KeptForecasts? = readOne(keptFile(spotId), KeptForecasts.serializer(), compact)
    private fun saveKept(spotId: String, v: KeptForecasts) = writeOne(keptFile(spotId), KeptForecasts.serializer(), v, compact)
    fun dropKept(spotId: String) { File(dir, keptFile(spotId)).delete() }

    /**
     * Call after every forecast download: keeps the day's first one as it stood. [last] is the
     * download that [fresh] replaces. Returns what is now kept for the spot.
     */
    fun keepDownload(spotId: String, last: SpotConditions?, fresh: SpotConditions): KeptForecasts? = synchronized(keptLock) {
        val before = loadKept(spotId)
        val snap = snapshotOf(fresh.forecast, fresh.fetchedAtMs / 1000) ?: return before
        val after = keepForecasts(before, last?.let { snapshotOf(it.forecast, it.fetchedAtMs / 1000) }, snap, fresh.forecast.utcOffsetSec)
        if (after !== before) saveKept(spotId, after)
        after
    }

    /** Call when a short outlook was loaded in the background: keeps the day's first one for the spot. */
    fun keepBrief(spotId: String, brief: Brief): KeptForecasts? = synchronized(keptLock) {
        val before = loadKept(spotId)
        if (brief.fetchedAtMs <= 0) return before
        val asForecast = Forecast(brief.times, brief.utcOffsetSec, emptyList(), listOf(ModelSeries(WindModel.BEST, brief.speedKn, brief.gustKn, brief.dirDeg)))
        val snap = snapshotOf(asForecast, brief.fetchedAtMs / 1000) ?: return before
        val after = keepOutlook(before, snap, brief.utcOffsetSec)
        if (after !== before) saveKept(spotId, after)
        after
    }

    // ---- Wind of months and years gone by, downloaded once ------------------------------------

    /** The past at a place as hourly wind: by how many days ahead it was forecast, 0 for the last word. */
    @kotlinx.serialization.Serializable
    private class PastFile(val lat: Double, val lon: Double, val takenMs: Long, val startSec: Long, val kn: Map<Int, String>, val dir: Map<Int, String>)

    private fun pastFile(kind: String, spotId: String) = kind + "_" + spotId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"

    /** Null too when the spot has been moved since: the wind is then another place's. */
    private fun loadPast(kind: String, spot: Spot): Pair<Long, Map<Int, PastWind>>? = runCatching {
        val f = readOne(pastFile(kind, spot.id), PastFile.serializer(), compact)?.takeIf { it.lat == spot.lat && it.lon == spot.lon } ?: return null
        val b64 = java.util.Base64.getDecoder()
        f.takenMs to f.kn.mapValues { (k, v) -> PastWind(f.startSec, b64.decode(v), b64.decode(f.dir.getValue(k))) }
    }.getOrNull()

    private fun savePast(kind: String, spot: Spot, series: Map<Int, PastWind>, takenMs: Long) {
        val b64 = java.util.Base64.getEncoder()
        writeOne(pastFile(kind, spot.id), PastFile.serializer(), PastFile(spot.lat, spot.lon, takenMs, series.values.first().startSec,
            series.mapValues { b64.encodeToString(it.value.kn) }, series.mapValues { b64.encodeToString(it.value.dir) }), compact)
    }

    fun loadSeason(spot: Spot): PastWind? = loadPast("season", spot)?.second?.get(0)
    fun saveSeason(spot: Spot, w: PastWind, takenMs: Long) = savePast("season", spot, mapOf(0 to w), takenMs)

    /** What was forecast for the hours of [last], 1 to 7 days ahead, as it was downloaded at [takenMs]. */
    class Ahead(val takenMs: Long, val last: PastWind, val ahead: Map<Int, PastWind>)
    fun loadAhead(spot: Spot): Ahead? = loadPast("ahead", spot)?.let { (taken, all) -> all[0]?.let { Ahead(taken, it, all - 0) } }
    fun saveAhead(spot: Spot, last: PastWind, ahead: Map<Int, PastWind>, takenMs: Long) = savePast("ahead", spot, ahead + (0 to last), takenMs)

    fun dropPast(spotId: String) { File(dir, pastFile("season", spotId)).delete(); File(dir, pastFile("ahead", spotId)).delete() }

    fun loadNow(): Map<String, NowWind> =
        readOne("now.json", MapSerializer(String.serializer(), NowWind.serializer()), compact) ?: emptyMap()
    fun saveNow(v: Map<String, NowWind>) = writeOne("now.json", MapSerializer(String.serializer(), NowWind.serializer()), v, compact)

    /** Keys of the rideable windows already notified, so each is announced once. */
    fun loadAlerted(): Set<String> = read("alerted.json", String.serializer()).toSet()

    /** Reads and saves in one step: the two background checks can finish at the same moment. */
    fun addAlerted(keys: Set<String>) = synchronized(fileLock) {
        write("alerted.json", String.serializer(), (loadAlerted() + keys).toList().takeLast(200))
    }

    /** Files that could not be read since this was last asked, whoever met them. Each is told once. */
    fun problems(): List<StoreProblem> = synchronized(fileLock) {
        read(PROBLEMS, StoreProblem.serializer()).also { File(dir, PROBLEMS).delete() }
    }

    /** Lines shown by the home screen widget. */
    fun loadWidget(): WidgetData? = readOne("widget.json", WidgetData.serializer())
    fun saveWidget(v: WidgetData) = writeOne("widget.json", WidgetData.serializer(), v)
    fun dropWidget() { File(dir, "widget.json").delete() }

    // ---- Backup ---------------------------------------------------------------------------

    /** Everything the user entered. Where the map was left and what this phone was asked stay out: they are about the phone. */
    fun backup(nowMs: Long) = Backup(1, nowMs, loadUserSpots(), loadOsmSpots(), loadKites(), loadSessions(), loadFavourites().toList(),
        loadSettings().copy(mapAt = emptyList(), askedLocation = false), loadMarkers())

    fun exportBackup(nowMs: Long): String = json.encodeToString(Backup.serializer(), backup(nowMs))

    /** Whether [b] holds a session, kite, spot or marker that is not on this phone. */
    fun lacks(b: Backup): Boolean {
        fun ids(x: Backup) = x.sessions.map { it.id } + x.kites.map { it.id } + x.userSpots.map { it.id } + x.markers.map { it.id }
        return !ids(backup(0)).toSet().containsAll(ids(b))
    }

    fun loadBackupPlace(): BackupPlace? = readOne("backup_place.json", BackupPlace.serializer())
    fun saveBackupPlace(v: BackupPlace) = writeOne("backup_place.json", BackupPlace.serializer(), v)
    fun dropBackupPlace() { File(dir, "backup_place.json").delete() }

    /** Parses a backup file, or throws with a message fit to show. */
    fun parseBackup(text: String): Backup = runCatching {
        val o = json.parseToJsonElement(text).jsonObject
        // Every field has a default, so without this any JSON file would pass as an empty backup and put the settings back to theirs.
        require(o.keys.any { it in BACKUP_LISTS })
        json.decodeFromJsonElement(Backup.serializer(), o)
    }.getOrElse { error("This is not a Kite backup file.") }

    /**
     * Merges a backup into what is stored. Entries with the same id are replaced by the
     * backup's copy; everything else already here is kept. Settings come from the backup.
     */
    fun importBackup(b: Backup) {
        fun <T> merge(old: List<T>, new: List<T>, id: (T) -> String): List<T> {
            val m = LinkedHashMap<String, T>()
            (old + new).forEach { m[id(it)] = it }
            return m.values.toList()
        }
        saveUserSpots(merge(loadUserSpots(), b.userSpots) { it.id })
        saveOsmSpots(merge(loadOsmSpots(), b.osmSpots) { it.id })
        saveKites(merge(loadKites(), b.kites) { it.id }.sortedByDescending { it.sizeM2 })
        saveSessions(merge(loadSessions(), b.sessions) { it.id }.sortedByDescending { it.epochMs })
        saveFavourites(loadFavourites() + b.favourites)
        saveSettings(loadSettings().let { b.settings.copy(mapAt = it.mapAt, askedLocation = it.askedLocation) })
        saveMarkers(merge(loadMarkers(), b.markers) { it.id })
        loadBackupPlace()?.let { if (it.held) saveBackupPlace(it.copy(held = false)) }
    }

    private val compact = Json { ignoreUnknownKeys = true }

    companion object {
        /** The app and its background check both keep forecasts; one at a time, so neither undoes the other. */
        private val keptLock = Any()

        /** One file operation at a time. The background checks run in the app's own process, so this covers them. */
        private val fileLock = Any()

        private const val PROBLEMS = "problems.json"

        private val BACKUP_LISTS = setOf("sessions", "kites", "userSpots", "osmSpots", "favourites", "markers")

        /** Files that hold what the user entered. The rest are downloads and notes the app can make again. The same list is in res/xml for Android's own backup. */
        val BACKED_UP = setOf("spots_user.json", "spots_osm.json", "markers.json", "kites.json", "sessions.json", "favourites.json", "settings.json")

        /** The same and the running session, which belongs to this phone and this day. */
        private val PRECIOUS = BACKED_UP + "active.json"
    }

    private fun <T> read(name: String, s: kotlinx.serialization.KSerializer<T>): List<T> = readOne(name, ListSerializer(s)) ?: emptyList()
    private fun <T> write(name: String, s: kotlinx.serialization.KSerializer<T>, v: List<T>) = writeOne(name, ListSerializer(s), v)

    private fun <T> readOne(name: String, s: kotlinx.serialization.KSerializer<T>, j: Json = json): T? = synchronized(fileLock) {
        fun parse(f: File): T? = runCatching { j.decodeFromString(s, f.readText()) }.getOrNull()
        val f = File(dir, name)
        if (name !in PRECIOUS) return if (f.exists()) parse(f) else null
        val last = File(dir, "$name.last")
        if (!f.exists() && !last.exists()) return null
        if (f.exists()) {
            parse(f)?.let { return it }
            f.renameTo(generateSequence(1) { it + 1 }.map { File(dir, "$name.damaged-$it") }.first { !it.exists() })
        }
        val before = parse(last)
        // Put it back in place, or the next save would keep nothing behind it.
        if (before != null) runCatching { last.copyTo(f, overwrite = true) }
        runCatching { write(PROBLEMS, StoreProblem.serializer(), read(PROBLEMS, StoreProblem.serializer()) + StoreProblem(name, before != null)) }
        if (name in BACKED_UP) runCatching { loadBackupPlace()?.let { saveBackupPlace(it.copy(held = true)) } }
        before
    }

    /** Throws when the file cannot be saved, for example when the phone is full. What was there before is then still there. */
    private fun <T> writeOne(name: String, s: kotlinx.serialization.KSerializer<T>, v: T, j: Json = json) = synchronized(fileLock) {
        val f = File(dir, name)
        // Write beside it, then swap: a crash part way leaves the old file whole.
        val tmp = File(dir, "$name.tmp")
        java.io.FileOutputStream(tmp).use {
            it.write(j.encodeToString(s, v).toByteArray())
            // Without this the swap can reach the storage before the words do, and a flat battery leaves a file of zeros.
            if (name in PRECIOUS) it.fd.sync()
        }
        if (name in PRECIOUS && f.exists()) f.renameTo(File(dir, "$name.last"))
        if (!tmp.renameTo(f)) throw java.io.IOException("Could not save $name")
    }
}

/** Merges the three spot sources. User entries win over OSM, which win over seeds. */
fun mergeSpots(seed: List<Spot>, osm: List<Spot>, user: List<Spot>): List<Spot> {
    val byId = LinkedHashMap<String, Spot>()
    (seed + osm + user).forEach { byId[it.id] = it }
    return byId.values.toList()
}

/** Sessions as a spreadsheet-friendly CSV. */
fun sessionsCsv(sessions: List<Session>, kites: List<Kite>): String {
    fun q(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
    val names = kites.associate { it.id to it.name }
    val local = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
    val head = "time_utc,spot,kite,board,wind_kn,gust_kn,direction_deg,power,wind_source,notes,minutes,sea_level_m,local_time"
    return (listOf(head) + sessions.map { s ->
        listOf(
            java.time.Instant.ofEpochMilli(s.epochMs).toString(), q(s.spotName), q(names[s.kiteId] ?: "Deleted kite"), q(s.board),
            s.windKn.toString(), s.gustKn?.toString() ?: "", s.dirDeg?.toString() ?: "", s.power.toString(), s.windSource, q(s.notes),
            s.endMs?.let { ((it - s.epochMs) / 60_000).toString() } ?: "", s.seaLevelM?.let { "%.2f".format(java.util.Locale.ROOT, it) } ?: "",
            local.format(java.time.Instant.ofEpochMilli(s.epochMs).atZone(com.darcooper.kite.domain.spotZone(s.utcOffsetSec, s.epochMs))),
        ).joinToString(",")
    }).joinToString("\n")
}
