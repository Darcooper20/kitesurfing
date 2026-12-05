package com.darcooper.kite.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.GridSpec
import com.darcooper.kite.domain.NodeKey
import com.darcooper.kite.domain.NodeSeries
import com.darcooper.kite.domain.WindField
import com.darcooper.kite.domain.buildField
import com.darcooper.kite.domain.distanceKm
import com.darcooper.kite.domain.gridFor
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Overpass
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.mergeSpots
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface LoadState {
    data object Loading : LoadState
    data class Ready(val data: SpotConditions) : LoadState
    data class Failed(val message: String) : LoadState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app.filesDir)

    var userSpots by mutableStateOf(store.loadUserSpots()); private set
    var osmSpots by mutableStateOf(store.loadOsmSpots()); private set
    var kites by mutableStateOf(store.loadKites()); private set
    var sessions by mutableStateOf(store.loadSessions()); private set

    val spots: List<Spot> get() = mergeSpots(SeedSpots.all, osmSpots, userSpots)

    var favourites by mutableStateOf(store.loadFavourites()); private set

    val conditions = mutableStateMapOf<String, LoadState>()

    /** Current wind per spot id, for map badges and the spot list. */
    val nowWind = mutableStateMapOf<String, NowWind>()
    private var nowLoading = false

    // ---- Map wind layer -------------------------------------------------------------------

    var windLayerOn by mutableStateOf(true)

    /** Hours ahead of now shown by the wind layer. */
    var windHoursAhead by mutableStateOf(0)
    var windLayerStatus by mutableStateOf<String?>(null); private set

    private val gridNodes = HashMap<NodeKey, NodeSeries>()
    private var gridSpec by mutableStateOf<GridSpec?>(null)
    private var gridVersion by mutableStateOf(0)
    private var gridLoading = false

    /** The wind field for the visible area at the chosen hour, or null until it has loaded. */
    val windField: WindField?
        get() {
            gridVersion // read so Compose recomposes when nodes arrive
            val g = gridSpec ?: return null
            return buildField(g, gridNodes, System.currentTimeMillis() / 3_600_000 + windHoursAhead)
        }

    /** Makes sure wind is loaded for the visible box. Nodes already held are reused. */
    fun loadWindGrid(south: Double, west: Double, north: Double, east: Double) {
        if (!windLayerOn) return
        val g = gridFor(south, west, north, east)
        if (g == null) {
            windLayerStatus = "Zoom in to see the wind layer"
            gridSpec = null
            return
        }
        gridSpec = g
        val t = System.currentTimeMillis()
        val missing = ArrayList<Pair<NodeKey, Pair<Double, Double>>>()
        for (iy in 0 until g.ny) for (ix in 0 until g.nx) {
            val k = g.key(ix, iy)
            val have = gridNodes[k]
            if (have == null || t - have.fetchedAtMs > GRID_CACHE_MS) missing += k to (g.lat(iy) to g.lon(ix))
        }
        if (missing.isEmpty()) { windLayerStatus = null; return }
        if (gridLoading) return
        gridLoading = true
        windLayerStatus = "Loading wind…"
        viewModelScope.launch {
            runCatching { OpenMeteo.fetchGrid(missing.map { it.second }) }
                .onSuccess { r ->
                    missing.zip(r).forEach { (m, series) -> gridNodes[m.first] = series }
                    windLayerStatus = null
                    gridVersion++
                }
                .onFailure { windLayerStatus = "Wind layer: ${it.message ?: it.javaClass.simpleName}" }
            gridLoading = false
        }
    }

    /** Test hook: installs grid data directly. */
    fun setWindGridForTest(g: GridSpec, nodes: Map<NodeKey, NodeSeries>) {
        gridNodes.putAll(nodes); gridSpec = g; gridVersion++
    }

    /** Model shown in the headline numbers and the main forecast rows. */
    var primaryModel by mutableStateOf(WindModel.BEST)

    /** Last GPS fix (lat, lon), if any. */
    var myLocation by mutableStateOf<Pair<Double, Double>?>(null)

    fun distanceTo(spot: Spot): Double? = myLocation?.let { distanceKm(it.first, it.second, spot.lat, spot.lon) }

    fun toggleFavourite(id: String) {
        favourites = if (id in favourites) favourites - id else favourites + id
        store.saveFavourites(favourites)
    }

    /** Fetches current wind for those of [wanted] that are missing or stale, in one request. */
    fun refreshNow(wanted: List<Spot>) {
        if (nowLoading) return
        val t = System.currentTimeMillis()
        val need = wanted.filter { s -> nowWind[s.id]?.let { t - it.fetchedAtMs > NOW_CACHE_MS } ?: true }
            .take(OpenMeteo.MAX_BATCH)
        if (need.isEmpty()) return
        nowLoading = true
        viewModelScope.launch {
            runCatching { OpenMeteo.fetchCurrent(need.map { it.lat to it.lon }) }
                .onSuccess { r -> need.zip(r).forEach { (s, w) -> nowWind[s.id] = w } }
            nowLoading = false
        }
    }
    var osmStatus by mutableStateOf<String?>(null)

    /** Last map camera (lat, lon, zoom), kept so the map reopens where it was left. */
    var camera: Triple<Double, Double, Double>? = null

    fun loadConditions(spot: Spot, force: Boolean = false) {
        val current = conditions[spot.id]
        if (current is LoadState.Loading) return
        if (!force && current is LoadState.Ready &&
            System.currentTimeMillis() - current.data.fetchedAtMs < CACHE_MS
        ) return
        conditions[spot.id] = LoadState.Loading
        viewModelScope.launch {
            conditions[spot.id] = runCatching { OpenMeteo.fetch(spot.lat, spot.lon) }
                .fold({ LoadState.Ready(it) }, { LoadState.Failed(it.message ?: it.javaClass.simpleName) })
        }
    }

    fun saveSpot(spot: Spot) {
        // Moving a spot makes its cached forecast wrong.
        val old = spots.firstOrNull { it.id == spot.id }
        if (old != null && (old.lat != spot.lat || old.lon != spot.lon)) {
            conditions.remove(spot.id)
            nowWind.remove(spot.id)
        }
        userSpots = userSpots.filter { it.id != spot.id } + spot
        store.saveUserSpots(userSpots)
    }

    fun newSpot(name: String, lat: Double, lon: Double): Spot =
        Spot("user-${UUID.randomUUID()}", name, lat, lon, source = Spot.SOURCE_USER).also(::saveSpot)

    /** Removes a user spot, or discards the user's edits to a seed or OSM spot. */
    fun deleteSpot(id: String) {
        userSpots = userSpots.filter { it.id != id }
        store.saveUserSpots(userSpots)
        conditions.remove(id)
    }

    fun isUserEdited(id: String) = userSpots.any { it.id == id }

    fun loadOsm(south: Double, west: Double, north: Double, east: Double) {
        if (north - south > Overpass.MAX_SPAN_DEG || east - west > Overpass.MAX_SPAN_DEG || east < west) {
            osmStatus = "Zoom in further to load OpenStreetMap spots."
            return
        }
        osmStatus = "Loading OpenStreetMap spots…"
        viewModelScope.launch {
            runCatching { Overpass.fetch(south, west, north, east) }
                .onSuccess { found ->
                    val known = osmSpots.map { it.id }.toSet()
                    val fresh = found.filter { it.id !in known }
                    osmSpots = osmSpots + fresh
                    store.saveOsmSpots(osmSpots)
                    osmStatus = "OpenStreetMap: ${found.size} spots here, ${fresh.size} new."
                }
                .onFailure { osmStatus = "OpenStreetMap load failed: ${it.message ?: it.javaClass.simpleName}" }
        }
    }

    fun addKite(name: String, sizeM2: Double) {
        kites = (kites + Kite(UUID.randomUUID().toString(), name, sizeM2)).sortedByDescending { it.sizeM2 }
        store.saveKites(kites)
    }

    /** Deletes a kite. Its sessions are kept so the history is not lost. */
    fun deleteKite(id: String) {
        kites = kites.filter { it.id != id }
        store.saveKites(kites)
    }

    fun addSession(s: Session) {
        sessions = (sessions + s).sortedByDescending { it.epochMs }
        store.saveSessions(sessions)
    }

    fun deleteSession(id: String) {
        sessions = sessions.filter { it.id != id }
        store.saveSessions(sessions)
    }

    private companion object {
        const val CACHE_MS = 30 * 60 * 1000L
        const val NOW_CACHE_MS = 20 * 60 * 1000L
        const val GRID_CACHE_MS = 60 * 60 * 1000L
    }
}
