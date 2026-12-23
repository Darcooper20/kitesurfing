package com.darcooper.kite.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        MapLibre.getInstance(this)
        // Only on a real launch: after a turn of the phone Android hands over the same intent again.
        if (savedInstanceState == null) take(intent) else shared = savedInstanceState.getString("shared")
        setContent { KiteTheme { Surface(Modifier.fillMaxSize()) { App(wanted, { wanted = null }, shared) { shared = null } } } }
    }

    /** The spot a tapped alert asks for, until it has been opened. */
    private var wanted by mutableStateOf<String?>(null)

    /** Text another app shared to Kite: a map link, a geo: address or coordinates. */
    private var shared by mutableStateOf<String?>(null)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("shared", shared)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(i: android.content.Intent?) {
        i?.getStringExtra(EXTRA_SPOT)?.let { wanted = it }
        sharedText(i)?.let { shared = it }
    }

    private fun sharedText(i: android.content.Intent?): String? = when (i?.action) {
        android.content.Intent.ACTION_SEND -> listOfNotNull(i.getStringExtra(android.content.Intent.EXTRA_SUBJECT), i.getStringExtra(android.content.Intent.EXTRA_TEXT))
            .joinToString("\n").takeIf { it.isNotBlank() }
        android.content.Intent.ACTION_VIEW -> i.dataString
        else -> null
    }

    override fun onStop() {
        super.onStop()
        runCatching { com.darcooper.kite.work.Backups.queue(this) }
    }

    companion object {
        /** Spot id to open, set by a notification. */
        const val EXTRA_SPOT = "spot"
    }
}

/** Moves the app's clock on: at once when the app comes back into view, then at every full minute until it leaves again. */
@Composable
fun KeepTime(vm: MainViewModel) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) { vm.tick(); kotlinx.coroutines.delay(60_000 - System.currentTimeMillis() % 60_000) }
        }
    }
}

private enum class Tab(val label: String) { MAP("Map"), SPOTS("Spots"), SESSIONS("Sessions"), KITES("Kites"), SETTINGS("More") }

@Composable
private fun App(wanted: String? = null, onOpened: () -> Unit = {}, shared: String? = null, vm: MainViewModel = viewModel(), onSharedDone: () -> Unit = {}) {
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var openSpotId by rememberSaveable { mutableStateOf<String?>(null) }
    // An alert was tapped. A form that is being filled in stays in front; the spot is behind it.
    androidx.compose.runtime.LaunchedEffect(wanted) { if (wanted != null) { openSpotId = wanted; onOpened() } }
    if (shared != null) SharedSpotDialog(vm, shared, onDone = { id -> onSharedDone(); if (id != null) openSpotId = id })
    val ctx = androidx.compose.ui.platform.LocalContext.current
    KeepTime(vm)
    NoticeDialog(vm)
    // Keep the background check in step with the app each time it starts, and the widget while it is open.
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { com.darcooper.kite.work.Alerts.schedule(ctx, vm.settings) } }
    androidx.compose.runtime.LaunchedEffect(vm.refreshKey) { runCatching { com.darcooper.kite.work.Alerts.freshen(ctx) } }
    androidx.compose.runtime.LaunchedEffect(vm.refreshKey) { vm.checkForUpdate(ctx) }
    androidx.compose.runtime.LaunchedEffect(vm.refreshKey) { vm.readForecastsOverWater() }
    // Null: not logging. Empty string: logging without a spot. Otherwise the spot id.
    var loggingFor by rememberSaveable { mutableStateOf<String?>(null) }
    var movingSpotId by rememberSaveable { mutableStateOf<String?>(null) }
    var bearingSpotId by rememberSaveable { mutableStateOf<String?>(null) }
    // The logged session being changed, and the spot chosen for it when that is changed too.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingSpotId by rememberSaveable { mutableStateOf<String?>(null) }
    // Keeps what is filled in while the map is open to choose a spot, and the state of the map and the list while a spot's page is.
    val forms = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    val openSpot = openSpotId?.let { id -> vm.spots.firstOrNull { it.id == id } }

    // True while the log screen is finishing the timed session rather than logging a past one.
    var finishing by rememberSaveable { mutableStateOf(false) }
    val active = vm.active
    // The map is open only to choose a spot: "log" for a past session, "edit" for one already logged, "finish" for the timed one being logged, "start" for a new one.
    var mapChoice by rememberSaveable { mutableStateOf<String?>(null) }
    if (mapChoice != null) {
        val why = mapChoice
        BackHandler { mapChoice = null }
        WholeScreen { MapScreen(
            vm, onOpenSpot = {},
            onLogAt = { id ->
                val s = vm.spots.firstOrNull { it.id == id }
                when (why) {
                    "log" -> loggingFor = id
                    "edit" -> editingSpotId = id
                    "finish" -> s?.let { vm.setActiveSpot(it) }
                    else -> { vm.startSession(s); tab = Tab.SESSIONS }
                }
                mapChoice = null
            },
            chooseFor = "Tap a spot, then Use this spot. Not there? Add it with the pin button first.",
            onChooseCancel = { mapChoice = null },
        ) }
        return
    }
    if (finishing && active?.endMs != null) {
        val close = { finishing = false; forms.removeState("finish") }
        BackHandler(onBack = close)
        forms.SaveableStateProvider("finish") {
            LogSessionScreen(vm, vm.spots.firstOrNull { it.id == active.spotId }, onClose = close,
                window = active.startMs to active.endMs, windowSpotName = active.spotName,
                onPickSpot = { vm.setActiveSpot(it) }, onPickOnMap = { mapChoice = "finish" })
        }
        return
    }
    if (loggingFor != null) {
        val close = { loggingFor = null; forms.removeState("log") }
        BackHandler(onBack = close)
        forms.SaveableStateProvider("log") {
            LogSessionScreen(vm, vm.spots.firstOrNull { it.id == loggingFor }, onClose = close,
                onPickSpot = { loggingFor = it.id }, onPickOnMap = { mapChoice = "log" })
        }
        return
    }
    val editing = editingId?.let { id -> vm.sessions.firstOrNull { it.id == id } }
    if (editing != null) {
        val close = { editingId = null; editingSpotId = null; forms.removeState("edit") }
        BackHandler(onBack = close)
        forms.SaveableStateProvider("edit") {
            val at = editingSpotId ?: editing.spotId
            LogSessionScreen(vm, vm.spots.firstOrNull { it.id == at }, onClose = close, edit = editing,
                onPickSpot = { editingSpotId = it.id }, onPickOnMap = { mapChoice = "edit" })
        }
        return
    }
    val movingSpot = movingSpotId?.let { id -> vm.spots.firstOrNull { it.id == id } }
    if (movingSpot != null) {
        BackHandler { movingSpotId = null }
        WholeScreen { MapScreen(
            vm, onOpenSpot = {}, onLogAt = {}, pick = movingSpot,
            onPicked = { lat, lon ->
                // A position chosen by eye on the map is no longer "approximate".
                vm.saveSpot(movingSpot.copy(lat = lat, lon = lon, approx = false))
                movingSpotId = null
            },
            onPickCancel = { movingSpotId = null },
        ) }
        return
    }
    val bearingSpot = bearingSpotId?.let { id -> vm.spots.firstOrNull { it.id == id } }
    if (bearingSpot != null) {
        BackHandler { bearingSpotId = null }
        WholeScreen { MapScreen(
            vm, onOpenSpot = {}, onLogAt = {}, pick = bearingSpot, pickBearing = true,
            onBearingPicked = { deg -> vm.saveSpot(bearingSpot.copy(seaBearing = deg)); bearingSpotId = null },
            onPickCancel = { bearingSpotId = null },
        ) }
        return
    }
    if (openSpot != null) {
        BackHandler { openSpotId = null }
        SpotScreen(vm, openSpot, onBack = { openSpotId = null }, onLog = { loggingFor = openSpot.id },
            onStart = { vm.startSession(openSpot); openSpotId = null; tab = Tab.SESSIONS },
            onMove = { movingSpotId = openSpot.id }, onSetBearing = { bearingSpotId = openSpot.id })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = {
                            // A dot when something under More wants attention: an update, or a backup that did not save.
                            val dot = t == Tab.SETTINGS && (vm.update != null || vm.backupPlace?.error != null)
                            androidx.compose.material3.BadgedBox(badge = { if (dot) androidx.compose.material3.Badge() }) { Icon(
                                when (t) {
                                    Tab.MAP -> Icons.Filled.Map
                                    Tab.SPOTS -> Icons.Filled.Place
                                    Tab.SESSIONS -> Icons.Filled.History
                                    Tab.KITES -> Icons.Filled.Air
                                    Tab.SETTINGS -> Icons.Filled.Settings
                                },
                                contentDescription = null,
                            ) }
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        androidx.compose.foundation.layout.Column(Modifier.padding(pad).fillMaxSize()) {
            // Above the page, not over it. A running session comes first: the update can wait.
            val bar = Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally).padding(vertical = 4.dp)
            val u = vm.update
            if (active != null && tab != Tab.SESSIONS) UpdateBanner("", onOpen = { tab = Tab.SESSIONS }, modifier = bar,
                text = if (active.endMs == null) "Session running · tap to stop" else "Session stopped · tap to log it")
            else if (u != null && tab != Tab.SETTINGS) UpdateBanner(u.versionName, onOpen = { tab = Tab.SETTINGS }, modifier = bar)
            Box(Modifier.weight(1f)) { when (tab) {
                // On the way back from a spot's page the open card, the search and the place in the list are still there.
                // Not on the other tabs: they open at the top, where a running session or an update stands.
                Tab.MAP -> forms.SaveableStateProvider("map") { MapScreen(vm, onOpenSpot = { openSpotId = it }, onLogAt = { loggingFor = it }) }
                Tab.SPOTS -> forms.SaveableStateProvider("spots") { SpotsScreen(vm, onOpenSpot = { openSpotId = it }) }
                Tab.SESSIONS -> SessionsScreen(vm, onLog = { loggingFor = "" }, onFinish = { finishing = true }, onChooseOnMap = { mapChoice = "start" }, onEdit = { editingId = it })
                Tab.KITES -> KitesScreen(vm)
                Tab.SETTINGS -> SettingsScreen(vm)
            } }
        }
    }
}

/** For a map without the tabs under it: keeps it clear of the clock and of Android's navigation buttons. */
@Composable
private fun WholeScreen(map: @Composable () -> Unit) = Box(Modifier.fillMaxSize().systemBarsPadding()) { map() }

/** Turns a place shared from another app into a spot, after the user names it. */
@Composable
fun SharedSpotDialog(vm: MainViewModel, shared: String, onDone: (String?) -> Unit) {
    // Found stays null while looking, when there is no position, and when the link could not be opened, which [failed] tells apart.
    var looking by androidx.compose.runtime.remember(shared) { mutableStateOf(true) }
    var found by androidx.compose.runtime.remember(shared) { mutableStateOf<com.darcooper.kite.data.ImportedPoint?>(null) }
    var failed by androidx.compose.runtime.remember(shared) { mutableStateOf<String?>(null) }
    var attempt by androidx.compose.runtime.remember(shared) { androidx.compose.runtime.mutableIntStateOf(0) }
    var name by rememberSaveable(shared) { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(shared, attempt) {
        looking = true; failed = null
        runCatching { vm.resolveShared(shared) }.onSuccess { found = it }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; failed = com.darcooper.kite.data.Net.words(it).trimEnd('.') }
        if (name.isBlank()) name = found?.name.orEmpty()
        looking = false
    }
    SharedSpotContent(looking, found, name, { name = it },
        nearby = found?.let { p -> vm.spots.firstOrNull { com.darcooper.kite.domain.distanceKm(it.lat, it.lon, p.lat, p.lon) < com.darcooper.kite.data.SpotImport.SAME_PLACE_KM }?.name },
        onAdd = { found?.let { p -> onDone(vm.newSpot(name.trim(), p.lat, p.lon).id) } }, onCancel = { onDone(null) },
        failed = failed, onRetry = { attempt++ })
}

@Composable
fun SharedSpotContent(
    looking: Boolean, found: com.darcooper.kite.data.ImportedPoint?, name: String, onName: (String) -> Unit,
    nearby: String?, onAdd: () -> Unit, onCancel: () -> Unit, failed: String? = null, onRetry: () -> Unit = {},
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel, properties = FORM_DIALOG,
        title = { Text(if (looking) "Reading the shared place…" else if (failed != null) "The link could not be opened" else if (found == null) "No position found" else "Add this spot?") },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                when {
                    looking -> Text("Looking for coordinates in what was shared.")
                    failed != null -> Text("What was shared is a link, and the place is behind it. Opening it did not work: $failed.")
                    found == null -> Text("What was shared has no coordinates Kite can read. Share from a map app (Google Maps, Organic Maps, OsmAnd) or paste the coordinates, or use the add button on the map and place the pin by hand.")
                    else -> {
                        androidx.compose.material3.OutlinedTextField(name, onName, singleLine = true, label = { Text("Spot name") })
                        Text("%.5f, %.5f".format(found.lat, found.lon), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                        if (nearby != null) Text("Close to a spot you already have: $nearby.", color = androidx.compose.material3.MaterialTheme.colorScheme.tertiary,
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (failed != null) androidx.compose.material3.TextButton(onClick = onRetry) { Text("Try again") }
            else androidx.compose.material3.TextButton(enabled = found != null && name.isNotBlank(), onClick = onAdd) { Text("Add spot") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onCancel) { Text(if (found == null && !looking) "Close" else "Cancel") } },
    )
}

/** Small pill shown on every tab while an update is waiting. */
@Composable
fun UpdateBanner(version: String, onOpen: () -> Unit, modifier: Modifier = Modifier, text: String = "Update to $version available · tap") {
    Surface(modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary, shadowElevation = 6.dp) {
        Text(text, Modifier.clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 7.dp),
            style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
    }
}
