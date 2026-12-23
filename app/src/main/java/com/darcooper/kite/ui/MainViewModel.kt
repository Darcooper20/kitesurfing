package com.darcooper.kite.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.darcooper.kite.data.Backup
import com.darcooper.kite.data.Bom
import com.darcooper.kite.data.Stations
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Metar
import com.darcooper.kite.data.NoaaTides
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Terrain
import com.darcooper.kite.data.TideTable
import com.darcooper.kite.data.sessionsCsv
import com.darcooper.kite.data.MapMarker
import com.darcooper.kite.domain.ScalarField
import com.darcooper.kite.domain.Wash
import com.darcooper.kite.domain.WaveSeries
import com.darcooper.kite.domain.buildScalar
import com.darcooper.kite.domain.ElevationGrid
import com.darcooper.kite.domain.HourCall
import com.darcooper.kite.domain.MapHour
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.ShadowMask
import com.darcooper.kite.domain.ShoreFix
import com.darcooper.kite.domain.rideRange
import com.darcooper.kite.domain.shoreFix
import com.darcooper.kite.domain.windShadow
import com.darcooper.kite.work.Alerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.GridSpec
import com.darcooper.kite.domain.NodeKey
import com.darcooper.kite.domain.NodeSeries
import com.darcooper.kite.domain.WindField
import com.darcooper.kite.domain.buildField
import com.darcooper.kite.domain.distanceKm
import com.darcooper.kite.domain.gridFor
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.data.Net
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Overpass
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.mergeSpots
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import java.util.UUID

/** What a status says while its download is under way. */
const val LOADING = "Loading…"

sealed interface LoadState {
    data object Loading : LoadState
    /** [offline] is set when a refresh failed and [data] is the last copy kept on the phone. */
    data class Ready(val data: SpotConditions, val offline: String? = null, val seaLoading: Boolean = false) : LoadState
    data class Failed(val message: String) : LoadState
}

class MainViewModel @JvmOverloads constructor(
    app: Application,
    private val windFor: suspend (Spot) -> com.darcooper.kite.data.Forecast = { OpenMeteo.fetchWind(it.lat, it.lon) },
    private val seaFor: suspend (Spot) -> com.darcooper.kite.data.Marine = { OpenMeteo.fetchSea(it.lat, it.lon) },
    private val pastWindFor: suspend (Spot, Long, Long) -> List<com.darcooper.kite.domain.WindSample> =
        { s, from, to -> OpenMeteo.fetchPastWind(s.lat, s.lon, from, to) },
    private val pastSeaFor: suspend (Spot, Long, Long) -> List<Pair<Long, Double>> = { s, from, to -> OpenMeteo.fetchPastSea(s.lat, s.lon, from, to) },
    private val currentFor: suspend (List<Pair<Double, Double>>) -> List<NowWind> = { OpenMeteo.fetchCurrent(it) },
    private val wavesFor: suspend (List<Pair<Double, Double>>) -> List<WaveSeries> = { OpenMeteo.fetchWaveGrid(it) },
    private val gridOf: suspend (List<Pair<Double, Double>>) -> List<NodeSeries> = { OpenMeteo.fetchGrid(it) },
    private val historyFor: suspend (String, Int) -> List<com.darcooper.kite.domain.WindSample> = { id, hours -> Stations.historyOf(id, hours) },
    private val stationsFor: suspend (Spot, (List<Observation>) -> Unit) -> List<Observation> = { s, early -> Stations.near(s.lat, s.lon, early) },
    /** Where a short link leads. */
    private val followLink: suspend (String) -> String = { Net.follow(it) },
    /** Stations between the south, west, north and east edges given. */
    private val stationsIn: suspend (Double, Double, Double, Double) -> List<Observation> = { s, w, n, e -> Stations.inBox(s, w, n, e) },
    private val newestFor: suspend () -> com.darcooper.kite.data.UpdateInfo = { com.darcooper.kite.data.Updater.check() },
    /** The wind of whole years at a spot, from the first to the last given. */
    private val seasonFor: suspend (Spot, Int, Int) -> PastWind = { s, first, last -> OpenMeteo.fetchSeason(s.lat, s.lon, first, last) },
    private val aheadFor: suspend (Spot) -> Pair<PastWind, Map<Int, PastWind>> = { OpenMeteo.fetchAhead(it.lat, it.lon) },
    private val briefsFor: suspend (List<Spot>, Int) -> List<Brief> = { l, days -> OpenMeteo.fetchBriefWithTide(l, days) },
    private val clock: () -> Long = System::currentTimeMillis,
) : AndroidViewModel(app) {
    private val store = Store(app.filesDir)

    /** The time the screens go by. [tick] moves it every minute while the app is in view, and at once when it is opened again. */
    var nowMs by androidx.compose.runtime.mutableLongStateOf(clock()); private set

    /** Changes every few minutes of [nowMs], and sooner when a download failed. Screens ask for their data again when it does; what is still fresh is not downloaded. */
    val refreshKey: Long get() = nowMs / REFRESH_MS + retries
    private var retries by androidx.compose.runtime.mutableLongStateOf(0L)

    fun tick() {
        nowMs = clock()
        rebuildField()
        // The screens ask, because only they know what is in view by now. Both are looked at: one round will do for the two.
        if (windPause.over() or wavePause.over()) retries++
        // It is saved in the background.
        readBackupPlace()
    }

    var userSpots by mutableStateOf(store.loadUserSpots()); private set
    var osmSpots by mutableStateOf(store.loadOsmSpots()); private set
    var kites by mutableStateOf(store.loadKites()); private set
    var sessions by mutableStateOf(store.loadSessions()); private set

    val spots: List<Spot> get() = mergeSpots(SeedSpots.all, osmSpots, userSpots)

    var favourites by mutableStateOf(store.loadFavourites()); private set

    val conditions = mutableStateMapOf<String, LoadState>()

    /** Forecasts kept as they stood when downloaded, per spot id, for the forecast-and-actual chart. */
    val keptForecasts = mutableStateMapOf<String, com.darcooper.kite.data.KeptForecasts>()
    fun setKeptForTest(spotId: String, k: com.darcooper.kite.data.KeptForecasts) { keptForecasts[spotId] = k }

    /** Current wind per spot id, for map badges and the spot list. */
    val nowWind = mutableStateMapOf<String, NowWind>().apply { putAll(store.loadNow()) }

    var settings by mutableStateOf(store.loadSettings()); private set

    init { Units.apply(settings) }

    fun updateSettings(v: Settings) {
        // A slider reports every pixel; only a real change is worth a write.
        if (v == settings) return
        val alertsChanged = v.alertsOn != settings.alertsOn || v.onNowOn != settings.onNowOn
        settings = v
        keep { store.saveSettings(v) }
        Units.apply(v)
        if (alertsChanged) runCatching { Alerts.schedule(getApplication(), v) }
    }

    /** The wind range used for ranking and alerts: learned from the kites when possible. */
    val rideRange: RideRange get() = rideRange(kites, sessions, settings)

    /** The same at one spot, where a kite with enough sessions there counts by those alone. */
    fun rangeAt(spotId: String): RideRange = rideRange(kites, sessions, settings, spotId)

    /** Whether what was loaded at [atMs] is no older than [maxMs]. Not when it is from the future: after the phone's clock was set back it would count as new until that time came round again. */
    private fun fresh(atMs: Long?, maxMs: Long, now: Long = clock()) = atMs != null && now - atMs in -CLOCK_SLACK_MS..maxMs

    private fun SpotConditions.isCurrent() = fresh(fetchedAtMs, CACHE_MS)
    private fun NowWind.isCurrent() = fresh(fetchedAtMs, NOW_SHOWN_MS, nowMs)

    /** The current wind at [spot], or null when none is known or what is known is no longer current. */
    fun windNow(spot: Spot): NowWind? = nowWind[spot.id]?.takeIf { it.isCurrent() }

    /** [windNow] for every spot that has one, by spot id, for the badges on the map. */
    fun windsNow(): Map<String, NowWind> = nowWind.filterValues { it.isCurrent() }

    /** Why the current wind did not load the last time it was asked for, or null when it did. */
    var nowFailed by mutableStateOf<String?>(null); private set

    /** Whether the spot has been moved since [spot] was handed out. What is then still on its way is for the old place. */
    private fun moved(spot: Spot) = spots.any { it.id == spot.id && (it.lat != spot.lat || it.lon != spot.lon) }

    /** Drops everything kept about a spot, because all of it belongs to the place it was at. */
    private fun forget(id: String) {
        listOf(conditions, keptForecasts, nowWind, observations, stationsFailed, tides, stationHistory, historyFailed, modelChecks, modelCheckStatus, briefs, seasons, aheads, aheadStatus).forEach { it.remove(id) }
        listOf(obsAt, tidesAt, historyAt).forEach { it.remove(id) }
        store.dropConditions(id); store.dropKept(id); store.dropPast(id)
        runCatching { store.saveNow(nowWind.toMap()) }
    }

    // ---- Measured wind, official tides, ranking -------------------------------------------

    /** Nearby station readings per spot id. An empty list means there are none, as far as every service that covers the place knows. */
    val observations = mutableStateMapOf<String, List<Observation>>()
    /** Why the stations near a spot could not be read, per spot id. Gone once they could. */
    val stationsFailed = mutableStateMapOf<String, String>()
    private val obsAt = HashMap<String, Long>()

    fun loadObservations(spot: Spot, force: Boolean = false) {
        val t = clock()
        if (!force && fresh(obsAt[spot.id], OBS_CACHE_MS)) return
        obsAt[spot.id] = t
        viewModelScope.launch {
            runCatching { stationsFor(spot) { early -> if (!moved(spot)) observations[spot.id] = early } }.also { r ->
                if (moved(spot)) return@also
                r.onSuccess { observations[spot.id] = it; stationsFailed.remove(spot.id) }
                    .onFailure { obsAt.remove(spot.id); stationsFailed[spot.id] = Net.words(it) }
            }
            if (Bom.covers(spot.lat, spot.lon)) bureauNote = Bom.feed.status?.takeIf { !it.ok }?.text
        }
    }

    /** Why the Bureau of Meteorology stations did not load, or null when they did or were not asked for. */
    var bureauNote by mutableStateOf<String?>(null); private set
    fun setBureauNoteForTest(v: String?) { bureauNote = v }

    val tides = mutableStateMapOf<String, TideTable>()
    private val tidesAt = HashMap<String, Long>()
    private val noaaStations by lazy {
        runCatching {
            NoaaTides.parseStations(getApplication<Application>().assets.open("noaa_stations.txt").bufferedReader().use { it.readText() })
        }.getOrDefault(emptyList())
    }

    /** Loads official tide predictions when a NOAA station is close enough. USA only. */
    fun loadTides(spot: Spot) {
        // The table covers the days ahead of its download, so one from yesterday is running out.
        val t = clock()
        if (tides[spot.id] != null && fresh(tidesAt[spot.id], TIDE_CACHE_MS)) return
        viewModelScope.launch {
            val near = withContext(Dispatchers.Default) { NoaaTides.nearest(noaaStations, spot.lat, spot.lon) } ?: return@launch
            runCatching { NoaaTides.fetch(near.first, near.second) }.onSuccess { if (it.points.size >= 2 && !moved(spot)) { tides[spot.id] = it; tidesAt[spot.id] = t } }
        }
    }

    /** The nearest station and its reports over the last 3 days, per spot id, for the actual vs forecast chart. */
    class StationHistory(val station: Observation, val samples: List<com.darcooper.kite.domain.WindSample>)
    val stationHistory = mutableStateMapOf<String, StationHistory>()
    /** Why that station's reports could not be read, per spot id. Gone once they could. */
    val historyFailed = mutableStateMapOf<String, String>()
    /** The station last asked for its readings, per spot id, and when. */
    private class Asked(val stationId: String?, val atMs: Long)
    private val historyAt = HashMap<String, Asked>()

    fun loadStationHistory(spot: Spot, force: Boolean = false) {
        // The Bureau's stations load after the airports and are often nearer: then the chart moves to that one.
        val nearest = observations[spot.id]?.firstOrNull()?.stationId
        val before = historyAt[spot.id]
        if (!force && before?.stationId == nearest && fresh(before?.atMs, OBS_CACHE_MS)) return
        val asked = Asked(nearest, clock())
        historyAt[spot.id] = asked
        viewModelScope.launch {
            runCatching {
                val station = (observations[spot.id]?.firstOrNull() ?: stationsFor(spot) {}.firstOrNull()) ?: return@runCatching null
                StationHistory(station, historyFor(station.stationId, 74))
            }.also { r ->
                // Another station has been asked since, or the spot has moved.
                if (historyAt[spot.id] !== asked) return@launch
                r.onSuccess { if (it != null) stationHistory[spot.id] = it; historyFailed.remove(spot.id) }
                    .onFailure { historyAt.remove(spot.id); historyFailed[spot.id] = Net.words(it) }
            }
        }
    }
    fun setStationHistoryForTest(spotId: String, h: StationHistory) { stationHistory[spotId] = h; historyAt[spotId] = Asked(h.station.stationId, clock()) }

    /** How the models did against the nearest station over the last week, per spot id. */
    class ModelCheckResult(val station: Observation, val checks: List<com.darcooper.kite.domain.ModelCheck>, val obsHours: Int)
    val modelChecks = mutableStateMapOf<String, ModelCheckResult>()
    val modelCheckStatus = mutableStateMapOf<String, String>()

    /**
     * Compares each model with the nearest station at the station's own position, so the
     * distance between the spot and the station does not count against the model.
     */
    fun loadModelCheck(spot: Spot) {
        if (modelCheckStatus[spot.id] == "Checking…") return
        modelCheckStatus[spot.id] = "Checking…"
        viewModelScope.launch {
            runCatching {
                val station = (observations[spot.id]?.firstOrNull() ?: stationsFor(spot) {}.firstOrNull())
                    ?: error("no station is reporting near this spot")
                val obs = historyFor(station.stationId, minOf(OpenMeteo.CHECK_DAYS * 24, Stations.historyHours(station.stationId)))
                val models = OpenMeteo.fetchCheck(station.lat, station.lon)
                val checks = withContext(Dispatchers.Default) { com.darcooper.kite.domain.modelChecks(obs, models) }
                if (checks.isEmpty()) error("the station has too few readings to compare")
                ModelCheckResult(station, checks, com.darcooper.kite.domain.hourlyObs(obs).size)
            }.also { r ->
                if (moved(spot)) return@launch
                r.onSuccess { modelChecks[spot.id] = it; modelCheckStatus.remove(spot.id) }.onFailure { modelCheckStatus[spot.id] = "Could not check: ${Net.words(it)}" }
            }
        }
    }
    fun setModelCheckForTest(spotId: String, r: ModelCheckResult) { modelChecks[spotId] = r }

    // ---- Wind of months and years gone by -------------------------------------------------

    /** The wind of [SEASON_YEARS] whole years per spot id, for the best months. A large download, so it is made once and kept. */
    val seasons = mutableStateMapOf<String, PastWind>()
    /** Whose years are loading, or null. */
    var seasonStatus by mutableStateOf<String?>(null); private set
    /** Whose years did not load the last time, and why. */
    var seasonFailed by mutableStateOf<Pair<Spot, String>?>(null); private set

    /** What was forecast days ahead over the last months, per spot id. */
    val aheads = mutableStateMapOf<String, Store.Ahead>()
    /** [LOADING], or why it did not load. */
    val aheadStatus = mutableStateMapOf<String, String>()

    /** Shows what is kept on the phone about a spot's past. Asks nobody. */
    fun openPast(spot: Spot) {
        if (spot.id in seasons && spot.id in aheads) return
        viewModelScope.launch {
            val (season, ahead) = withContext(Dispatchers.IO) { store.loadSeason(spot) to store.loadAhead(spot) }
            if (moved(spot)) return@launch
            if (season != null) seasons.getOrPut(spot.id) { season }
            if (ahead != null) aheads.getOrPut(spot.id) { ahead }
        }
    }

    /** Loads the years of those of [wanted] that are missing, one after the other. The service counts each as many requests, so the first refusal ends it. */
    fun loadSeasons(wanted: List<Spot>) {
        if (seasonStatus != null) return
        seasonStatus = LOADING; seasonFailed = null
        viewModelScope.launch {
            val last = java.time.Instant.ofEpochMilli(clock()).atOffset(java.time.ZoneOffset.UTC).year - 1
            val missing = wanted.filter { it.id !in seasons }
            for ((n, spot) in missing.withIndex()) {
                seasonStatus = "Loading ${spot.name}" + (if (missing.size > 1) ", ${n + 1} of ${missing.size}…" else "…")
                val r = runCatching {
                    withContext(Dispatchers.IO) { store.loadSeason(spot) } ?: seasonFor(spot, last - SEASON_YEARS + 1, last).also { w ->
                        if (!moved(spot)) withContext(Dispatchers.IO) { runCatching { store.saveSeason(spot, w, clock()) } }
                    }
                }
                r.onSuccess { if (!moved(spot)) seasons[spot.id] = it }.onFailure { seasonFailed = spot to Net.words(it) }
                if (r.isFailure) break
            }
            seasonStatus = null
        }
    }

    fun loadAhead(spot: Spot) {
        if (aheadStatus[spot.id] == LOADING) return
        aheadStatus[spot.id] = LOADING
        viewModelScope.launch {
            val at = clock()
            val r = runCatching { aheadFor(spot) }
            if (moved(spot)) return@launch
            r.onSuccess { (last, ahead) ->
                aheads[spot.id] = Store.Ahead(at, last, ahead); aheadStatus.remove(spot.id)
                withContext(Dispatchers.IO) { runCatching { store.saveAhead(spot, last, ahead, at) } }
            }.onFailure { aheadStatus[spot.id] = "Could not load: ${Net.words(it)}" }
        }
    }

    /** Short hourly outlook per spot id, for ranking. */
    val briefs = mutableStateMapOf<String, Brief>()
    var rankStatus by mutableStateOf<String?>(null); private set
    private var briefLoading = false
    private var pendingBriefs: Pair<List<Spot>, Int>? = null
    /**
     * A service that refuses, such as for too many requests, is left alone for a while, however often the map is moved:
     * for a minute and, if it then refuses again, until everything is refreshed next. A lost connection is no refusal:
     * it can be back in a moment. Each service has a pause of its own, so that one's trouble does not hold up or hurry the other.
     */
    private inner class Pause {
        private var last: Pair<Long, String>? = null
        private var twice = false
        private var again = false
        /** Why it refused, while the pause lasts. */
        val why: String? get() = last?.takeIf { (at, _) -> fresh(at, REFUSED_PAUSE_MS) || twice && at / REFRESH_MS == clock() / REFRESH_MS }?.second
        fun failed(e: Throwable) {
            // Of the same round as the refusal before.
            if (why != null) return
            again = true
            if (e is java.io.IOException) return
            twice = last != null
            last = clock() to Net.words(e)
        }
        fun worked() { if (why == null) last = null }
        /** Whether it is time to ask this service again ahead of the next refresh. Says so once. */
        fun over(): Boolean = (again && why == null).also { if (it) again = false }
    }
    private val windPause = Pause()
    private val wavePause = Pause()

    /** The moment the map shows with its slider at [hoursAhead]. A later hour is a full one, as it is for the wind. */
    fun shownMs(hoursAhead: Int): Long = if (hoursAhead > 0) (nowMs / 3_600_000 + hoursAhead) * 3_600_000 else nowMs

    /** What the map says of [spot] with its slider at [hoursAhead], where it shows the wind [w] there. The badge and the card both go by it. */
    fun mapHour(spot: Spot, w: NowWind?, hoursAhead: Int): MapHour =
        com.darcooper.kite.domain.mapHour(spot, w, briefs[spot.id], rangeAt(spot.id), shownMs(hoursAhead), nowMs, settings.minHours)

    /**
     * Loads the outlooks the map needs with its slider at [hoursAhead]: for the spot of the [open]
     * card first, then for the badges of the spots [seen]. At a later hour all of those show their own
     * forecast. For now only a colour can need it, and only where the wind suits: elsewhere it changes nothing.
     */
    fun loadMapBriefs(open: Spot?, seen: List<Spot>, hoursAhead: Int) {
        val badges = when {
            hoursAhead > 0 -> seen
            // Also where the sun is up by the next refresh, which would be the first to ask otherwise.
            badgesByRideable -> seen.filter { s -> listOf(nowMs, nowMs + REFRESH_MS).any { com.darcooper.kite.domain.mapHour(s, windNow(s), null, rangeAt(s.id), it, it, 1).call == HourCall.MAYBE } }
            else -> emptyList()
        }
        loadBriefs(listOfNotNull(open) + badges, hoursAhead)
    }

    /**
     * Makes the forecast of the spot's page its outlook, unless the outlook is newer. With one forecast for both, page and map
     * cannot say different things. Of the sea level, which has a download of its own, both go by the newest there is. Not a
     * forecast that counts as old: the page says how old it is, the list of spots does not.
     */
    private fun fromPage(spot: Spot) {
        val page = (conditions[spot.id] as? LoadState.Ready)?.data?.takeIf { fresh(it.fetchedAtMs, com.darcooper.kite.domain.OLD_FORECAST_MS) } ?: return
        val best = page.forecast.models.firstOrNull { it.model == WindModel.BEST } ?: return
        val b = briefs[spot.id]
        val outlook = page.outlook(best)
        // The page's sea data comes in after its wind, so the same forecast can have more to say by now.
        (if (b != null && b.fetchedAtMs > page.fetchedAtMs) b.withSeaOf(outlook) else outlook.withSeaOf(b)).let { if (it != b) briefs[spot.id] = it }
    }

    /** Loads the outlook of the first of [wanted] that have none, an old one, or one without the sea level a tide limit needs, or that ends too soon for [hoursAhead] from now. */
    fun loadBriefs(wanted: List<Spot>, hoursAhead: Int = 0) {
        wanted.forEach(::fromPage)
        // Not dropped: the map has moved on while the last request was running.
        if (briefLoading) { pendingBriefs = wanted to hoursAhead; return }
        // Three days are today, tomorrow and the day after, wherever the spot is. Past two days all there is is
        // loaded at once: three days reach a little further, but nothing would ask again when they run out.
        val near = hoursAhead <= 48
        val until = clock() + (if (near) hoursAhead else MAX_HOURS_AHEAD) * 3_600_000L
        val need = wanted.distinctBy { it.id }.filter { s ->
            val b = briefs[s.id]
            b == null || !fresh(b.fetchedAtMs, BRIEF_CACHE_MS) || indexForEpoch(b.times, b.utcOffsetSec, until) < 0 ||
                s.minTideM != null && (b.seaFailed || b.seaLevelM.isEmpty()) && !fresh(b.fetchedAtMs, SEA_AGAIN_MS)
        }.take(OpenMeteo.MAX_BATCH)
        // What failed before was for spots that are not wanted now.
        if (need.isEmpty()) { rankStatus = null; return }
        windPause.why?.let { rankStatus = "Could not load forecasts: $it"; return }
        briefLoading = true
        rankStatus = "Loading forecasts for ${need.size} spots…"
        viewModelScope.launch {
            runCatching { briefsFor(need, if (near) 3 else OpenMeteo.FORECAST_DAYS) }
                .onSuccess { r -> need.zip(r).forEach { (s, b) -> if (!moved(s)) briefs[s.id] = b.withSeaOf(briefs[s.id]) }; rankStatus = null; windPause.worked() }
                .onFailure { rankStatus = "Could not load forecasts: ${Net.words(it)}"; windPause.failed(it) }
            briefLoading = false
            pendingBriefs?.let { (w, h) -> pendingBriefs = null; loadBriefs(w, h) }
        }
    }

    /** Works out where the water is around a point from terrain data. */
    suspend fun shoreFixFor(lat: Double, lon: Double): ShoreFix? =
        runCatching { val g = Terrain.around(lat, lon); withContext(Dispatchers.Default) { shoreFix(g, lat, lon) } }.getOrNull()

    // ---- Wind shadow ----------------------------------------------------------------------

    class Shadow(val mask: ShadowMask, val grid: ElevationGrid, val windFromDeg: Int)

    var shadowOn by mutableStateOf(false)
    /** Null follows the wind layer; a number is a direction chosen by hand. */
    var shadowManualDir by mutableStateOf<Int?>(null)
    var shadow by mutableStateOf<Shadow?>(null); private set
    var shadowStatus by mutableStateOf<String?>(null); private set
    private var shadowGrid: ElevationGrid? = null
    private var shadowJob: kotlinx.coroutines.Job? = null

    /** Recomputes the shadow for the visible box. [zoom] guards against asking for a whole state. */
    fun loadShadow(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        if (!shadowOn) { shadow = null; shadowStatus = null; return }
        if (zoom < SHADOW_MIN_ZOOM) { shadow = null; shadowStatus = "Zoom in to see wind shadow"; return }
        val lat = (south + north) / 2
        val lon = (west + east) / 2
        val dir = shadowManualDir ?: windField?.sample(lat, lon)?.let { (u, v) ->
            // (u, v) is where the air goes; the shadow needs where it comes from.
            ((Math.toDegrees(kotlin.math.atan2(-u, -v)) + 360) % 360).toInt()
        }
        if (dir == null) { shadow = null; shadowStatus = "Turn on the wind layer or set a direction"; return }
        shadowJob?.cancel()
        shadowJob = viewModelScope.launch {
            shadowStatus = "Working out wind shadow…"
            runCatching {
                val held = shadowGrid?.takeIf { lat < it.north && lat > it.south && lon > it.west && lon < it.east &&
                    south > it.south - 0.02 && north < it.north + 0.02 && west > it.west - 0.02 && east < it.east + 0.02 }
                val g = held ?: Terrain.grid(south, west, north, east).also { shadowGrid = it }
                Shadow(withContext(Dispatchers.Default) { windShadow(g, dir.toDouble()) }, g, dir)
            }.onSuccess { shadow = it; shadowStatus = null }
                .onFailure { if (it !is kotlinx.coroutines.CancellationException) shadowStatus = "Wind shadow: ${Net.words(it)}" }
        }
    }

    // ---- Backup ---------------------------------------------------------------------------

    fun sessionsCsvText(): String = sessionsCsv(sessions, kites)

    /** Merges a backup file in. Returns a line describing what happened. */
    fun importBackup(text: String): String = runCatching {
        val b: Backup = store.parseBackup(text)
        val before = spots
        store.importBackup(b)
        userSpots = store.loadUserSpots(); osmSpots = store.loadOsmSpots(); kites = store.loadKites()
        before.filter(::moved).forEach { forget(it.id) }
        sessions = store.loadSessions(); favourites = store.loadFavourites(); markers = store.loadMarkers()
        updateSettings(store.loadSettings())
        readForecastsOverWater()
        "Imported ${counted(b.sessions.size, "session")}, ${counted(b.kites.size, "kite")} and ${counted(b.userSpots.size, "spot")}."
    }.getOrElse { it.message ?: "Import failed." }
    private var nowLoading = false
    private var pendingNow: List<Spot>? = null

    // ---- Map wind layer -------------------------------------------------------------------

    var windLayerOn by mutableStateOf(true)

    private var hoursAheadState by mutableStateOf(0)

    /** Hours ahead of now shown by the wind layer. */
    var windHoursAhead: Int
        get() = hoursAheadState
        set(v) { hoursAheadState = v; rebuildField() }
    var windLayerStatus by mutableStateOf<String?>(null); private set

    private val gridNodes = HashMap<NodeKey, NodeSeries>()
    private val waveNodes = HashMap<NodeKey, WaveSeries>()
    private var waveLoading = false

    private var washState by mutableStateOf(Wash.WIND)

    /** What the colour wash shows. */
    var washMode: Wash
        get() = washState
        set(v) { washState = v; rebuildField() }

    /** The colour wash for the chosen hour and quantity. */
    var wash by mutableStateOf<ScalarField?>(null); private set

    /** The hour the wind layer shows, as hours since the Unix epoch. */
    val windEpochHour: Long get() = nowMs / 3_600_000 + hoursAheadState

    /** Live rain radar: the newest picture, refreshed when older than five minutes. */
    var radarFrame by mutableStateOf<com.darcooper.kite.data.RainViewer.Frame?>(null); private set
    var radarStatus by mutableStateOf<String?>(null); private set
    private var radarState by mutableStateOf(false)
    private var radarFetchedMs = 0L
    var radarOn: Boolean
        get() = radarState
        set(v) { radarState = v; if (v) loadRadar() else radarStatus = null }

    fun loadRadar() {
        if (!radarState || fresh(radarFetchedMs, 5 * 60_000) && radarFrame != null) return
        radarStatus = "Loading radar…"
        viewModelScope.launch {
            runCatching { com.darcooper.kite.data.RainViewer.latest() }
                .onSuccess { radarFrame = it; radarFetchedMs = clock(); radarStatus = null }
                .onFailure { radarStatus = "Radar unavailable: ${Net.words(it)}" }
        }
    }

    /** Wind, gust and rain at a point for the chosen hour, from the loaded grid. */
    fun probe(lat: Double, lon: Double): Probe? {
        val g = gridSpec ?: lastCompleteGrid ?: return null
        val hour = windEpochHour
        val (u, v) = windField?.sample(lat, lon) ?: return null
        return Probe(
            lat, lon,
            speedKn = kotlin.math.sqrt(u * u + v * v),
            dirDeg = (Math.toDegrees(kotlin.math.atan2(-u, -v)) + 360) % 360,
            gustKn = buildScalar(g, gridNodes) { it.gustAt(hour) }?.sample(lat, lon),
            rainMm = buildScalar(g, gridNodes) { it.rainAt(hour) }?.sample(lat, lon),
            waveM = buildScalar(g, waveNodes) { it.at(hour) }?.sample(lat, lon),
        )
    }

    /** How far the clocks at [spot] are from Greenwich at [atMs], when something loaded for it said so. */
    fun utcOffsetOf(spot: Spot, atMs: Long): Int? =
        briefs[spot.id]?.let { com.darcooper.kite.domain.offsetAt(it.zone, it.utcOffsetSec, it.fetchedAtMs, atMs) } ?: nowWind[spot.id]?.utcOffsetSec

    /** The wind at [spot] for the hour chosen on the map: its own forecast, or read off the map's wind where that is not loaded. */
    fun windAhead(spot: Spot): NowWind? = ownWindAhead(spot) ?: probe(spot.lat, spot.lon)?.let { NowWind(it.speedKn, it.gustKn, it.dirDeg, 0) }

    /** The spot's own forecast for that hour, over the water. The map's comes from points an eighth of a degree or more apart, on land or not. */
    fun ownWindAhead(spot: Spot): NowWind? {
        val b = briefs[spot.id] ?: return null
        val i = indexForEpoch(b.times, b.utcOffsetSec, windEpochHour * 3_600_000L)
        return b.speedKn.getOrNull(i)?.let { NowWind(it, b.gustKn.getOrNull(i), b.dirDeg.getOrNull(i), b.fetchedAtMs, b.utcOffsetSec) }
    }

    class Probe(val lat: Double, val lon: Double, val speedKn: Double, val dirDeg: Double, val gustKn: Double?, val rainMm: Double?, val waveM: Double?)

    // ---- Stations and the user's own map markers ------------------------------------------

    var stationsOn: Boolean
        get() = settings.stations
        set(v) = updateSettings(settings.copy(stations = v))
    var stations by mutableStateOf<List<Observation>>(emptyList()); private set
    /** Why the stations for the part of the map in view did not load, or null. */
    var mapStationsFailed by mutableStateOf<String?>(null); private set
    private var stationsKey = ""

    fun loadStations(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        if (!stationsOn || zoom < 7.0) { stations = emptyList(); stationsKey = ""; mapStationsFailed = null; return }
        // Snap the box outwards to whole degrees so small pans do not refetch.
        val s = kotlin.math.floor(south); val w = kotlin.math.floor(west); val n = kotlin.math.ceil(north); val e = kotlin.math.ceil(east)
        val key = "$s,$w,$n,$e," + clock() / OBS_CACHE_MS
        if (key == stationsKey) return
        stationsKey = key
        viewModelScope.launch {
            val r = runCatching { stationsIn(s, w, n, e) }
            // The map has moved on since.
            if (key != stationsKey) return@launch
            r.onSuccess { stations = it; mapStationsFailed = null }.onFailure { stationsKey = ""; mapStationsFailed = Net.words(it) }
        }
    }

    var markers by mutableStateOf(store.loadMarkers()); private set

    fun addMarker(lat: Double, lon: Double, type: String, note: String) {
        val m = MapMarker("m-${UUID.randomUUID()}", lat, lon, type, note.trim())
        if (markers.any { it.copy(id = m.id) == m }) return
        markers = markers + m
        keep { store.saveMarkers(markers) }
    }

    fun deleteMarker(id: String) {
        markers = markers.filter { it.id != id }
        keep { store.saveMarkers(markers) }
    }

    var satelliteOn: Boolean
        get() = settings.satellite
        set(v) = updateSettings(settings.copy(satellite = v))

    /** Colour spot badges by whether the wind suits the rider, not by raw speed. */
    var badgesByRideable: Boolean
        get() = settings.rideableBadges
        set(v) = updateSettings(settings.copy(rideableBadges = v))
    private var gridSpec by mutableStateOf<GridSpec?>(null)

    /** The last grid whose nodes were all loaded. Shown while a newer area is still loading. */
    private var lastCompleteGrid: GridSpec? = null
    private var gridVersion = 0
    private var gridLoading = false

    /** A box asked for while a load was running; loaded as soon as that one finishes. */
    private var pendingBox: DoubleArray? = null

    /**
     * The wind field at the chosen hour, or null until one has loaded. This is state that only
     * changes when the data, area or hour changes: the map keys its drawing and animation on the
     * instance, so handing out a fresh object on every read would restart them constantly.
     */
    var windField by mutableStateOf<WindField?>(null); private set
    private var fieldKey: List<Any?>? = null

    /**
     * Rebuilds [windField] if its inputs changed. While the visible area is still loading it
     * falls back to the previous area's field, so the layer never blanks out during a pan.
     */
    private fun rebuildField() {
        val hour = windEpochHour
        val key = listOf(gridSpec, gridVersion, hour, washState)
        if (key == fieldKey) return
        val windKey = key.take(3)
        if (fieldKey?.take(3) != windKey) {
            windField = gridSpec?.let { buildField(it, gridNodes, hour) }
                ?: lastCompleteGrid?.let { buildField(it, gridNodes, hour) }
        }
        fieldKey = key
        val g = windField?.grid
        wash = if (g == null) null else when (washState) {
            Wash.WIND -> buildScalar(g, gridNodes) { it.speedAt(hour) }
            Wash.GUST -> buildScalar(g, gridNodes) { it.gustAt(hour) }
            Wash.RAIN -> buildScalar(g, gridNodes) { it.rainAt(hour) }
            Wash.WAVE -> buildScalar(g, waveNodes) { it.at(hour) }
        }
    }

    /** Makes sure wind is loaded for the visible box. Nodes already held are reused. */
    fun loadWindGrid(south: Double, west: Double, north: Double, east: Double) {
        if (!windLayerOn) return
        val g = gridFor(south, west, north, east)
        if (g == null) {
            windLayerStatus = "Zoom in to see the wind layer"
            return
        }
        gridSpec = g
        val missing = ArrayList<Pair<NodeKey, Pair<Double, Double>>>()
        var absent = 0
        for (iy in 0 until g.ny) for (ix in 0 until g.nx) {
            val k = g.key(ix, iy)
            val have = gridNodes[k]
            if (have == null) absent++
            if (!fresh(have?.fetchedAtMs, GRID_CACHE_MS)) missing += k to (g.lat(iy) to g.lon(ix))
        }
        if (absent == 0) lastCompleteGrid = g
        rebuildField()
        if (washState == Wash.WAVE) loadWaves(g)
        if (missing.isEmpty()) { windLayerStatus = null; return }
        if (gridLoading) {
            // Do not drop this request: the map has moved on while the last one was in flight.
            pendingBox = doubleArrayOf(south, west, north, east)
            return
        }
        fun notLoaded(why: String) = "The wind layer did not load: ${why.trimEnd('.')}. Kite tries again by itself."
        windPause.why?.let { windLayerStatus = notLoaded(it); return }
        gridLoading = true
        if (absent > 0) windLayerStatus = "Loading wind…"
        viewModelScope.launch {
            // Several small requests at once come back sooner than one big one.
            val results = missing.chunked(GRID_CHUNK).map { chunk ->
                async { chunk to runCatching { gridOf(chunk.map { it.second }) } }
            }.awaitAll()
            var failure: Throwable? = null
            results.forEach { (chunk, r) ->
                r.onSuccess { series -> chunk.zip(series).forEach { (m, n) -> gridNodes[m.first] = n } }
                    .onFailure { failure = it; windPause.failed(it) }
            }
            if (failure == null) { lastCompleteGrid = g; windPause.worked() }
            windLayerStatus = failure?.let { notLoaded(windPause.why ?: Net.words(it)) }
            gridVersion++
            rebuildField()
            gridLoading = false
            pendingBox?.let { b -> pendingBox = null; loadWindGrid(b[0], b[1], b[2], b[3]) }
        }
    }

    /** Loads wave height for the grid's nodes that are missing it. Land nodes come back empty. */
    private fun loadWaves(g: GridSpec) {
        if (waveLoading || wavePause.why != null) return
        val missing = ArrayList<Pair<NodeKey, Pair<Double, Double>>>()
        for (iy in 0 until g.ny) for (ix in 0 until g.nx) {
            val k = g.key(ix, iy)
            if (!fresh(waveNodes[k]?.fetchedAtMs, GRID_CACHE_MS)) missing += k to (g.lat(iy) to g.lon(ix))
        }
        if (missing.isEmpty()) return
        waveLoading = true
        viewModelScope.launch {
            missing.chunked(GRID_CHUNK).map { chunk ->
                async { chunk to runCatching { wavesFor(chunk.map { it.second }) } }
            }.awaitAll().forEach { (chunk, r) ->
                // Land comes back as empty values, so a failure is a failed download and is asked for again next time.
                r.onSuccess { series -> chunk.zip(series).forEach { (m, n) -> waveNodes[m.first] = n }; wavePause.worked() }.onFailure { wavePause.failed(it) }
            }
            gridVersion++
            rebuildField()
            waveLoading = false
            gridSpec?.let { if (it != g && washState == Wash.WAVE) loadWaves(it) }
        }
    }

    /** Test hook: installs station readings without a download. */
    fun setObservationsForTest(spotId: String, v: List<Observation>) {
        observations[spotId] = v; obsAt[spotId] = clock()
    }

    /** Test hook: installs grid data directly. */
    fun setWindGridForTest(g: GridSpec, nodes: Map<NodeKey, NodeSeries>) {
        gridNodes.putAll(nodes); gridSpec = g; lastCompleteGrid = g; gridVersion++; rebuildField()
    }

    /** Model shown in the headline numbers and the main forecast rows. */
    var primaryModel: WindModel
        get() = WindModel.entries.firstOrNull { it.name == settings.model } ?: WindModel.BEST
        set(v) = updateSettings(settings.copy(model = v.name))

    /** Last GPS fix (lat, lon), if any. */
    var myLocation by mutableStateOf<Pair<Double, Double>?>(null)

    fun distanceTo(spot: Spot): Double? = myLocation?.let { distanceKm(it.first, it.second, spot.lat, spot.lon) }

    fun toggleFavourite(id: String) {
        favourites = if (id in favourites) favourites - id else favourites + id
        keep { store.saveFavourites(favourites) }
    }

    /** Fetches current wind for those of [wanted] that are missing or stale, in one request. */
    fun refreshNow(wanted: List<Spot>) {
        // Not dropped: the map has moved on while the last request was running.
        if (nowLoading) { pendingNow = wanted; return }
        val need = wanted.filter { s -> !fresh(nowWind[s.id]?.fetchedAtMs, NOW_CACHE_MS) }.take(OpenMeteo.MAX_BATCH)
        if (need.isEmpty()) return
        windPause.why?.let { nowFailed = it; return }
        nowLoading = true
        viewModelScope.launch {
            runCatching { currentFor(need.map { it.lat to it.lon }) }
                .onSuccess { r ->
                    nowFailed = null
                    windPause.worked()
                    need.zip(r).forEach { (s, w) -> if (!moved(s)) nowWind[s.id] = w }
                    runCatching { store.saveNow(nowWind.toMap()) }
                }
                .onFailure { nowFailed = Net.words(it); windPause.failed(it) }
            nowLoading = false
            pendingNow?.let { pendingNow = null; refreshNow(it) }
        }
    }
    var osmStatus by mutableStateOf<String?>(null)

    /** Map camera (lat, lon, zoom) as it was left since the app was started, or null when the map has not been left yet. */
    var camera: Triple<Double, Double, Double>? = null
        set(v) { field = v; if (v != null) updateSettings(settings.copy(mapAt = v.toList())) }

    /** Where the map opens: where it was left, now or the last time the app was used. */
    val mapStart: Triple<Double, Double, Double>?
        get() = camera ?: settings.mapAt.takeIf { it.size == 3 }?.let { (lat, lon, zoom) -> Triple(lat, lon, zoom) }

    fun loadConditions(spot: Spot, force: Boolean = false) {
        // Read again each time: the background check may have kept an outlook since.
        store.loadKept(spot.id)?.let { keptForecasts[spot.id] = it }
        val current = conditions[spot.id]
        if (current is LoadState.Loading || (current as? LoadState.Ready)?.offline == "Refreshing…") return
        if (!force && current is LoadState.Ready && current.data.isCurrent()) return loadSeaAgain(spot)
        // Show the copy kept on the phone straight away; it is replaced when the download lands.
        val kept = (current as? LoadState.Ready)?.data ?: store.loadConditions(spot.id)
        if (kept != null && !force && kept.isCurrent()) {
            conditions[spot.id] = LoadState.Ready(kept)
            return loadSeaAgain(spot)
        }
        conditions[spot.id] = if (kept != null) LoadState.Ready(kept, offline = "Refreshing…") else LoadState.Loading
        viewModelScope.launch {
            // Asked for together, but the wind is shown the moment it is in: a slow sea server must not hold it back.
            val sea = async { runCatching { seaFor(spot) } }
            val loaded = runCatching { windFor(spot) }
            if (moved(spot)) { sea.cancel(); return@launch }
            val forecast = loaded.getOrElse { e ->
                sea.cancel()
                val why = Net.words(e)
                conditions[spot.id] = if (kept != null) LoadState.Ready(kept, offline = why) else LoadState.Failed(why)
                return@launch
            }
            // Until the sea data lands it counts as missing, so a visit after the app was closed asks for it again.
            val wind = SpotConditions(forecast, kept?.marine, clock(), seaFailed = true, seaAtMs = kept?.seaAtMs ?: 0)
            conditions[spot.id] = LoadState.Ready(wind, seaLoading = true)
            withContext(Dispatchers.IO) {
                runCatching { store.saveConditions(spot.id, wind) }
                // Keep the day's first forecast as it stood, to set against what the wind then did.
                runCatching { store.keepDownload(spot.id, kept, wind) }.getOrNull()
            }?.let { keptForecasts[spot.id] = it }
            putSea(spot, sea.await().getOrNull())
        }
    }

    /** Asks again for the sea data alone when it failed last time. The wind stays as it is. */
    private fun loadSeaAgain(spot: Spot) {
        val now = conditions[spot.id] as? LoadState.Ready ?: return
        if (!now.data.seaFailed || now.seaLoading) return
        conditions[spot.id] = now.copy(seaLoading = true)
        viewModelScope.launch { putSea(spot, runCatching { seaFor(spot) }.getOrNull()) }
    }

    private suspend fun putSea(spot: Spot, marine: com.darcooper.kite.data.Marine?) {
        if (moved(spot)) return
        val now = conditions[spot.id] as? LoadState.Ready ?: return
        val data = if (marine != null) now.data.copy(marine = marine, seaFailed = false, seaAtMs = clock()) else now.data
        conditions[spot.id] = now.copy(data = data, seaLoading = false)
        fromPage(spot)
        if (marine != null) withContext(Dispatchers.IO) { runCatching { store.saveConditions(spot.id, data) } }
    }

    fun saveSpot(spot: Spot) {
        if (moved(spot)) forget(spot.id)
        // The outlook at hand was loaded without the sea level.
        if (spot.minTideM != null && spots.none { it.id == spot.id && it.minTideM != null }) briefs.remove(spot.id)
        userSpots = userSpots.filter { it.id != spot.id } + spot
        keep { store.saveUserSpots(userSpots) }
    }

    /** Adds a spot. The same name at the same place again, from a second tap on Add, gives the one that is there. */
    fun newSpot(name: String, lat: Double, lon: Double): Spot =
        userSpots.firstOrNull { it.name == name && it.lat == lat && it.lon == lon }
            ?: Spot("user-${UUID.randomUUID()}", name, lat, lon, source = Spot.SOURCE_USER).also(::saveSpot)

    /** Removes a user spot, or discards the user's edits to a seed or OSM spot. */
    fun deleteSpot(id: String) {
        userSpots = userSpots.filter { it.id != id }
        keep { store.saveUserSpots(userSpots) }
        // A seed or OSM spot may spring back to where it was: what was kept for the edited place no longer fits.
        forget(id)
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
                    keep { store.saveOsmSpots(osmSpots) }
                    osmStatus = "OpenStreetMap: ${counted(found.size, "spot")} here, ${fresh.size} new."
                }
                .onFailure { osmStatus = "OpenStreetMap load failed: ${Net.words(it)}" }
        }
    }

    // ---- App updates ------------------------------------------------------------------------
    /** A newer build than the one installed, once a check has found one. */
    var update by mutableStateOf<com.darcooper.kite.data.UpdateInfo?>(null); private set
    var updateStatus by mutableStateOf<String?>(null); private set
    var updateBusy by mutableStateOf(false); private set
    private var updateCheckedAt: Long? = null

    /** Looks for a newer build, unless it did in the last hours: Android can keep the app going for days. Quiet; [manual] always looks and reports "up to date" and errors too. */
    fun checkForUpdate(ctx: android.content.Context, manual: Boolean = false) {
        if (updateBusy || (!manual && fresh(updateCheckedAt, UPDATE_EVERY_MS))) return
        if (manual) updateStatus = "Checking…"
        viewModelScope.launch {
            runCatching { newestFor() }
                .onSuccess { info ->
                    updateCheckedAt = clock()
                    val newer = com.darcooper.kite.data.Updater.isNewer(info, com.darcooper.kite.data.Updater.installedCode(ctx))
                    update = if (newer) info else null
                    if (!newer && !updateBusy) com.darcooper.kite.data.Updater.clear(ctx)
                    if (manual || newer) updateStatus = if (newer) null else "You have the latest version."
                }
                .onFailure { if (manual) updateStatus = "Could not check for updates: ${Net.words(it)}" }
        }
    }

    /** Downloads the new build and opens Android's install prompt. */
    fun installUpdate(ctx: android.content.Context) {
        val info = update ?: return
        if (updateBusy) return
        updateBusy = true
        viewModelScope.launch {
            runCatching {
                val (newest, f) = com.darcooper.kite.data.Updater.fetchNewest(ctx, info) { updateStatus = "Downloading… $it%" }
                update = newest
                updateStatus = "Downloaded. Confirm the update in the prompt Android shows. If none comes up, tap Update now again."
                com.darcooper.kite.data.Updater.install(ctx, f)
            }.onFailure { updateStatus = "Update failed: ${Net.words(it)}" }
            updateBusy = false
        }
    }

    fun setUpdateForTest(info: com.darcooper.kite.data.UpdateInfo?) { update = info }

    /** Progress of the region-wide OpenStreetMap pull and of file imports, for the settings screen. */
    var importStatus by mutableStateOf<String?>(null)
    var regionsLoading by mutableStateOf(false); private set

    /** Pulls every OpenStreetMap kite spot in the app's regions, one region at a time. */
    fun loadOsmRegions() {
        if (regionsLoading) return
        regionsLoading = true
        viewModelScope.launch {
            var added = 0; val failed = ArrayList<String>()
            for (r in Overpass.REGIONS) {
                importStatus = "OpenStreetMap: loading ${r.name}…"
                runCatching { Overpass.fetch(r.south, r.west, r.north, r.east, timeoutS = 90) }
                    .onSuccess { found ->
                        val known = osmSpots.map { it.id }.toSet()
                        val fresh = found.filter { it.id !in known }
                        osmSpots = osmSpots + fresh
                        keep { store.saveOsmSpots(osmSpots) }
                        added += fresh.size
                    }
                    .onFailure { failed.add(r.name) }
            }
            importStatus = "OpenStreetMap: ${counted(added, "new spot")}." +
                (if (failed.isEmpty()) "" else " Could not load: ${failed.joinToString()}. Try again later.") +
                " Positions and names are as mapped by volunteers; check each before you trust it."
            regionsLoading = false
        }
    }

    /** Spots read from a file that wait for a yes: a line about the file, and those not on the map yet. */
    var foundSpots by mutableStateOf<Pair<String, List<com.darcooper.kite.data.ImportedPoint>>?>(null)

    /** Reads spots from a file, which can sit in a cloud drive and be slow to answer. */
    fun readSpots(read: () -> String) {
        viewModelScope.launch {
            runCatching { previewImport(withContext(Dispatchers.IO) { read() }) }.onSuccess { (r, fresh) ->
                importStatus = null
                foundSpots = "${r.format}: ${counted(r.points.size, "kite place")}" +
                    (if (r.skippedOtherSports > 0) " (${r.skippedOtherSports} for other sports left out)" else "") +
                    ", ${r.points.size - fresh.size} already on your map." to fresh
            }.onFailure { importStatus = it.message ?: "Could not read that file." }
        }
    }

    /** What a chosen file holds, before anything is saved. */
    fun previewImport(text: String): Pair<com.darcooper.kite.data.SpotImport.Result, List<com.darcooper.kite.data.ImportedPoint>> {
        val r = com.darcooper.kite.data.SpotImport.parseFile(text)
        return r to com.darcooper.kite.data.SpotImport.fresh(r.points, spots)
    }

    /** Saves imported points as the user's own spots, marked approximate until checked. */
    fun importPoints(points: List<com.darcooper.kite.data.ImportedPoint>, source: String): Int {
        val made = points.mapIndexed { i, p ->
            Spot("user-${UUID.randomUUID()}", p.name.ifBlank { "Imported spot ${i + 1}" }, p.lat, p.lon,
                source = Spot.SOURCE_USER, approx = true, notes = "Imported from $source")
        }
        userSpots = userSpots + made
        keep { store.saveUserSpots(userSpots) }
        return made.size
    }

    /**
     * Finds coordinates in text shared from another app. A short link holds none, so it is
     * followed once to its full address. Returns null when there is no position in it, and
     * throws when the link could not be opened.
     */
    suspend fun resolveShared(text: String): com.darcooper.kite.data.ImportedPoint? {
        com.darcooper.kite.data.SpotImport.parseShared(text)?.let { return it }
        val url = com.darcooper.kite.data.SpotImport.firstUrl(text) ?: return null
        return com.darcooper.kite.data.SpotImport.parseShared(followLink(url))?.copy(name = com.darcooper.kite.data.SpotImport.sharedName(text))
    }

    fun addKite(name: String, sizeM2: Double): Kite =
        kites.firstOrNull { it.name == name && it.sizeM2 == sizeM2 } ?: Kite(UUID.randomUUID().toString(), name, sizeM2).also(::putKite)

    /** Adds a kite, or replaces the one with its id. */
    fun putKite(k: Kite) {
        kites = (kites.filter { it.id != k.id } + k).sortedByDescending { it.sizeM2 }
        keep { store.saveKites(kites) }
    }

    /** Deletes a kite. Its sessions are kept so the history is not lost. */
    fun deleteKite(id: String) {
        kites = kites.filter { it.id != id }
        keep { store.saveKites(kites) }
    }

    // ---- Timed sessions ---------------------------------------------------------------------
    /** The session in progress, or stopped and waiting to be logged. */
    var active by mutableStateOf(store.loadActive()); private set

    private fun putActive(v: com.darcooper.kite.data.ActiveSession?) { active = v; keep { store.saveActive(v) } }

    fun startSession(spot: Spot?, nowMs: Long = clock()) =
        putActive(com.darcooper.kite.data.ActiveSession(nowMs, spot?.id, spot?.name.orEmpty()))

    fun stopSession(nowMs: Long = clock()) { active?.let { if (it.endMs == null) putActive(it.copy(endMs = nowMs)) } }

    /** Back on the water: undo Stop and keep the original start time. */
    fun resumeSession() { active?.let { putActive(it.copy(endMs = null)) } }

    fun discardSession() = putActive(null)

    /** Sets or changes where the running or stopped session is, for one started without a spot. */
    fun setActiveSpot(spot: Spot) { active?.let { putActive(it.copy(spotId = spot.id, spotName = spot.name)) } }

    /** Spots to offer when starting: nearest first when the phone's position is known, else favourites first. */
    fun startChoices(limit: Int = 8): List<Spot> =
        (if (myLocation != null) spots.sortedBy { distanceTo(it) ?: Double.MAX_VALUE }
        else spots.sortedBy { if (it.id in favourites) 0 else 1 }).take(limit)

    class StationWindow(val station: com.darcooper.kite.data.Observation, val wind: com.darcooper.kite.domain.WindowWind)

    /** Measured wind across a session from the nearest reporting station, or null when there is none. Throws when the stations could not be read. */
    suspend fun stationWindow(spot: Spot, startMs: Long, endMs: Long): StationWindow? {
        val station = stationsFor(spot) {}.firstOrNull() ?: return null
        val hours = ((clock() - startMs) / 3_600_000 + 2).toInt()
        val wind = com.darcooper.kite.domain.windowWind(historyFor(station.stationId, hours), startMs, endMs) ?: return null
        return StationWindow(station, wind)
    }

    /** The model's wind across hours the loaded forecast does not reach back to, or null when it cannot be had. */
    suspend fun pastWind(spot: Spot, startMs: Long, endMs: Long): com.darcooper.kite.domain.WindowWind? {
        if (clock() - startMs > OpenMeteo.PAST_LIMIT_DAYS * 86_400_000L) return null
        return runCatching { com.darcooper.kite.domain.windowWind(pastWindFor(spot, startMs, endMs), startMs, endMs) }.getOrNull()
    }

    /** Adds a session, or replaces the one with the same id. False when it is not on the phone's storage; the user has then been told. */
    fun putSession(s: Session): Boolean {
        // The sea level belongs to the place and hours it was read for.
        val was = sessions.firstOrNull { it.id == s.id }
        val moved = was != null && (was.epochMs != s.epochMs || was.endMs != s.endMs || was.spotId != s.spotId)
        sessions = (sessions.filter { it.id != s.id } + if (moved) s.copy(seaLevelM = null) else s).sortedByDescending { it.epochMs }
        val saved = keep { store.saveSessions(sessions) }
        seaAsked -= s.id
        s.spotId?.let(::fillSeaLevels)
        return saved
    }

    /** Sessions whose sea level has been asked for and is not to be had, until the app is started again. */
    private val seaAsked = HashSet<String>()

    /** Looks up the sea level for the sessions at a spot that have none yet, in one request. */
    fun fillSeaLevels(spotId: String) {
        val spot = spots.firstOrNull { it.id == spotId } ?: return
        val from = clock() - OpenMeteo.PAST_SEA_LIMIT_DAYS * 86_400_000L
        val open = sessions.filter { it.spotId == spotId && it.seaLevelM == null && it.epochMs > from && it.id !in seaAsked }
        if (open.isEmpty()) return
        seaAsked += open.map { it.id }
        viewModelScope.launch {
            val levels = runCatching { pastSeaFor(spot, open.minOf { it.epochMs }, open.maxOf { it.endOrGuessMs }) }
                .getOrElse { seaAsked -= open.map { s -> s.id }.toSet(); return@launch }
            val filled = sessions.map { s ->
                if (s.spotId == spotId && s.seaLevelM == null) s.copy(seaLevelM = com.darcooper.kite.domain.lowestLevel(levels, s.epochMs, s.endOrGuessMs)) else s
            }
            if (filled != sessions) { sessions = filled; keep { store.saveSessions(filled) } }
        }
    }

    /**
     * Gives the sessions that still have the forecast over land the one over the water, as far
     * back as it can be asked for, so that what kites and spots have shown fits the forecast the
     * app goes by now. The first failure ends it until this is called again.
     */
    fun readForecastsOverWater() {
        if (readingOverWater?.isActive == true) return
        readingOverWater = viewModelScope.launch {
            val from = clock() - OpenMeteo.PAST_LIMIT_DAYS * 86_400_000L
            for (s in sessions.filter { !it.modelOverWater && (it.modelKn != null || it.windSource == "model") && it.epochMs > from && it.id !in unknownOverWater }) {
                val spot = spots.firstOrNull { it.id == s.spotId } ?: continue
                val wind = runCatching { com.darcooper.kite.domain.windowWind(pastWindFor(spot, s.epochMs, s.endOrGuessMs), s.epochMs, s.endOrGuessMs) }.getOrElse { return@launch }
                if (wind == null) { unknownOverWater += s.id; continue }
                // Left alone when it was changed or deleted meanwhile.
                sessions = sessions.map { if (it == s) com.darcooper.kite.domain.overWater(s, wind) else it }
                // Without a word when the phone is full: nobody made this change, and it can be made again.
                if (runCatching { store.saveSessions(sessions) }.isFailure) return@launch
            }
        }
    }
    private var readingOverWater: kotlinx.coroutines.Job? = null
    /** Sessions the service had no wind for. */
    private val unknownOverWater = HashSet<String>()

    fun deleteSession(id: String) {
        sessions = sessions.filter { it.id != id }
        keep { store.saveSessions(sessions) }
    }

    // ---- What the user must be told about their own data ---------------------------------------

    /** Shown over whatever is on the screen until it is closed. */
    var notice by mutableStateOf<String?>(null); private set
    fun closeNotice() { notice = null }

    // After everything above has been loaded: loading is what finds a damaged file.
    init { store.problems().takeIf { it.isNotEmpty() }?.let { notice = damagedWords(it, backedUp = store.loadBackupPlace() != null) } }

    /** Saves what the user entered. When the phone cannot, they are told at once: what the screen shows would be gone after a restart. */
    private fun keep(save: () -> Unit): Boolean = runCatching(save).onFailure {
        notice = "Not saved: ${Net.words(it).trimEnd('.')}. The change is lost when Kite closes. Free some space on the phone, then make it again."
    }.isSuccess

    /**
     * Work started on a page and what came of it. It lives here and not in the page, because
     * turning the phone ends whatever the page itself has running.
     */
    class PageJob {
        var busy by mutableStateOf(false)
        var message by mutableStateOf<String?>(null)
        /** The page was left. What it said has been read; what is still to come has not. */
        fun left() { if (!busy) message = null }
    }
    val alertsJob = PageJob()
    val backupJob = PageJob()

    fun work(on: PageJob, job: suspend () -> Unit) {
        if (on.busy) return
        on.busy = true; on.message = null
        viewModelScope.launch {
            runCatching { job() }.onFailure { on.message = Net.words(it) }
            on.busy = false
        }
    }

    /** A backup that waits for a yes, and the place to go on keeping it in when it came from there. */
    var foundBackup by mutableStateOf<Pair<String, android.net.Uri?>?>(null)

    /** Where the backup is kept up to date and how it stands, or null when no place has been chosen. */
    var backupPlace by mutableStateOf(store.loadBackupPlace()); private set
    fun readBackupPlace() { backupPlace = store.loadBackupPlace() }

    private companion object {
        const val CACHE_MS = 30 * 60 * 1000L
        const val SEASON_YEARS = 5
        const val REFRESH_MS = 5 * 60 * 1000L
        const val TIDE_CACHE_MS = 12 * 60 * 60 * 1000L
        const val NOW_CACHE_MS = 20 * 60 * 1000L
        const val UPDATE_EVERY_MS = 6 * 60 * 60 * 1000L
        /** How old the current wind may be and still be shown as the wind now. */
        const val NOW_SHOWN_MS = 60 * 60 * 1000L
        /** How far ahead of the clock the screens go by something may be stamped: that clock moves once a minute. */
        const val CLOCK_SLACK_MS = 5 * 60 * 1000L
        const val GRID_CACHE_MS = 60 * 60 * 1000L
        const val GRID_CHUNK = 10
        const val OBS_CACHE_MS = 10 * 60 * 1000L
        const val BRIEF_CACHE_MS = 60 * 60 * 1000L
        /** A sea level that did not come with an outlook is asked for again after this time. */
        const val SEA_AGAIN_MS = 5 * 60 * 1000L
        const val REFUSED_PAUSE_MS = 60 * 1000L
        const val SHADOW_MIN_ZOOM = 10.5
    }
}

/** What to tell the user about files that could not be read. [backedUp]: a backup is being kept, and waits when this happens. */
fun damagedWords(problems: List<com.darcooper.kite.data.StoreProblem>, backedUp: Boolean = false): String {
    fun name(file: String) = when (file) {
        "sessions.json" -> "your sessions"
        "kites.json" -> "your kites"
        "spots_user.json" -> "your own spots"
        "spots_osm.json" -> "the OpenStreetMap spots"
        "markers.json" -> "your map markers"
        "favourites.json" -> "your starred spots"
        "settings.json" -> "your settings"
        "active.json" -> "the running session"
        else -> file
    }
    val (back, gone) = problems.partition { it.recovered }
    return listOfNotNull(
        back.takeIf { it.isNotEmpty() }?.let { "Kite could not read ${it.joinToString(" and ") { p -> name(p.file) }} and went back to the copy before the last change. Check that the latest change is still there." +
            if (backedUp) " If it is not, bring it back with Restore, under More: your backup has been left as it was." else "" },
        gone.takeIf { it.isNotEmpty() }?.let {
            "Kite could not read ${it.joinToString(" and ") { p -> name(p.file) }}, and there was no earlier copy. The damaged file is kept on the phone. If you have a backup, bring it back with Restore, under More."
        },
    ).joinToString("\n\n")
}
