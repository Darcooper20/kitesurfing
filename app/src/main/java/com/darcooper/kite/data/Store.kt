package com.darcooper.kite.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import com.darcooper.kite.domain.keepForecasts
import com.darcooper.kite.domain.keepOutlook
import com.darcooper.kite.domain.snapshotOf
import java.io.File

/** Everything the app remembers, kept as small JSON files in the app's private folder. */
class Store(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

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
        if (v == null) File(dir, "active.json").delete() else writeOne("active.json", ActiveSession.serializer(), v)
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
    fun dropKept(spotId: String) { File(dir, keptFile(spotId)).delete() }

    /**
     * Call after every forecast download: keeps the day's first one as it stood. [last] is the
     * download that [fresh] replaces. Returns what is now kept for the spot.
     */
    fun keepDownload(spotId: String, last: SpotConditions?, fresh: SpotConditions): KeptForecasts? = synchronized(keptLock) {
        val before = loadKept(spotId)
        val snap = snapshotOf(fresh.forecast, fresh.fetchedAtMs / 1000) ?: return before
        val after = keepForecasts(before, last?.let { snapshotOf(it.forecast, it.fetchedAtMs / 1000) }, snap, fresh.forecast.utcOffsetSec)
        if (after !== before) writeOne(keptFile(spotId), KeptForecasts.serializer(), after, compact)
        after
    }

    /** Call when a short outlook was loaded in the background: keeps the day's first one for the spot. */
    fun keepBrief(spotId: String, brief: Brief): KeptForecasts? = synchronized(keptLock) {
        val before = loadKept(spotId)
        if (brief.fetchedAtMs <= 0) return before
        val asForecast = Forecast(brief.times, brief.utcOffsetSec, emptyList(), listOf(ModelSeries(WindModel.BEST, brief.speedKn, brief.gustKn, brief.dirDeg)))
        val snap = snapshotOf(asForecast, brief.fetchedAtMs / 1000) ?: return before
        val after = keepOutlook(before, snap, brief.utcOffsetSec)
        if (after !== before) writeOne(keptFile(spotId), KeptForecasts.serializer(), after, compact)
        after
    }

    fun loadNow(): Map<String, NowWind> =
        readOne("now.json", MapSerializer(String.serializer(), NowWind.serializer()), compact) ?: emptyMap()
    fun saveNow(v: Map<String, NowWind>) = writeOne("now.json", MapSerializer(String.serializer(), NowWind.serializer()), v, compact)

    /** Keys of the rideable windows already notified, so each is announced once. */
    fun loadAlerted(): Set<String> = read("alerted.json", String.serializer()).toSet()
    fun saveAlerted(v: Set<String>) = write("alerted.json", String.serializer(), v.toList().takeLast(200))

    /** Lines shown by the home screen widget. */
    fun loadWidget(): List<String> = read("widget.json", String.serializer())
    fun saveWidget(v: List<String>) = write("widget.json", String.serializer(), v)

    // ---- Backup ---------------------------------------------------------------------------

    fun exportBackup(nowMs: Long): String = json.encodeToString(
        Backup.serializer(),
        Backup(1, nowMs, loadUserSpots(), loadOsmSpots(), loadKites(), loadSessions(), loadFavourites().toList(), loadSettings(), loadMarkers()),
    )

    /** Parses a backup file, or throws with a message fit to show. */
    fun parseBackup(text: String): Backup =
        runCatching { json.decodeFromString(Backup.serializer(), text) }
            .getOrElse { error("This is not a Kite backup file.") }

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
        saveSettings(b.settings)
        saveMarkers(merge(loadMarkers(), b.markers) { it.id })
    }

    private val compact = Json { ignoreUnknownKeys = true }

    private companion object {
        /** The app and its background check both keep forecasts; one at a time, so neither undoes the other. */
        val keptLock = Any()
    }

    private fun <T> readOne(name: String, s: kotlinx.serialization.KSerializer<T>, j: Json = json): T? {
        val f = File(dir, name)
        if (!f.exists()) return null
        return runCatching { j.decodeFromString(s, f.readText()) }.getOrNull()
    }

    private fun <T> writeOne(name: String, s: kotlinx.serialization.KSerializer<T>, v: T, j: Json = json) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(j.encodeToString(s, v))
        tmp.renameTo(File(dir, name))
    }

    private fun <T> read(name: String, s: kotlinx.serialization.KSerializer<T>): List<T> {
        val f = File(dir, name)
        if (!f.exists()) return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(s), f.readText()) }.getOrDefault(emptyList())
    }

    private fun <T> write(name: String, s: kotlinx.serialization.KSerializer<T>, v: List<T>) {
        // Write to a temp file then rename, so a crash mid-write cannot corrupt the log.
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(json.encodeToString(ListSerializer(s), v))
        tmp.renameTo(File(dir, name))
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
    val head = "time_utc,spot,kite,board,wind_kn,gust_kn,direction_deg,power,wind_source,notes"
    return (listOf(head) + sessions.map { s ->
        listOf(
            java.time.Instant.ofEpochMilli(s.epochMs).toString(), q(s.spotName), q(names[s.kiteId] ?: "Deleted kite"), q(s.board),
            s.windKn.toString(), s.gustKn?.toString() ?: "", s.dirDeg?.toString() ?: "", s.power.toString(), s.windSource, q(s.notes),
        ).joinToString(",")
    }).joinToString("\n")
}
