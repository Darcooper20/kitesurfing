package com.darcooper.kite.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/** Everything the app remembers, kept as small JSON files in the app's private folder. */
class Store(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** Spots the user added, plus edited copies of seed or OSM spots (same id overrides). */
    fun loadUserSpots(): List<Spot> = read("spots_user.json", Spot.serializer())
    fun saveUserSpots(v: List<Spot>) = write("spots_user.json", Spot.serializer(), v)

    fun loadOsmSpots(): List<Spot> = read("spots_osm.json", Spot.serializer())
    fun saveOsmSpots(v: List<Spot>) = write("spots_osm.json", Spot.serializer(), v)

    fun loadKites(): List<Kite> = read("kites.json", Kite.serializer())
    fun saveKites(v: List<Kite>) = write("kites.json", Kite.serializer(), v)

    fun loadSessions(): List<Session> = read("sessions.json", Session.serializer())
    fun saveSessions(v: List<Session>) = write("sessions.json", Session.serializer(), v)

    fun loadFavourites(): Set<String> = read("favourites.json", String.serializer()).toSet()
    fun saveFavourites(v: Set<String>) = write("favourites.json", String.serializer(), v.toList())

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
