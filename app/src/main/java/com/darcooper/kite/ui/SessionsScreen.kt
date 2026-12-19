package com.darcooper.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.epochForLocalHour
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.localHourOf
import com.darcooper.kite.domain.powerChoices
import com.darcooper.kite.domain.windColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToInt

/** A station this close stands in for the beach when a timed session is logged. A judgement call. */
const val STATION_TRUST_KM = 30.0

private val WHEN_FMT = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

@Composable
fun SessionsScreen(vm: MainViewModel, onLog: () -> Unit, onFinish: () -> Unit = {}, onChooseOnMap: () -> Unit = {}) {
    var choosing by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        if (vm.sessions.isEmpty() && vm.active == null) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("No sessions yet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Tap Start when you launch and Stop when you land. Kite then asks which kite you flew and how it felt, " +
                        "and fills in the wind for exactly that time. The Kites tab turns that into your real wind range for each kite.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Spacer(Modifier.height(4.dp)) }
            vm.active?.let { a ->
                item {
                    ActiveSessionCard(a, onStop = { vm.stopSession(); onFinish() }, onFinish = onFinish,
                        onResume = { vm.resumeSession() }, onDiscard = { vm.discardSession() })
                }
            }
            if (vm.sessions.isNotEmpty()) item { Summary(vm) }
            items(vm.sessions, key = { it.id }) { s -> SessionRow(vm, s) }
            item { Spacer(Modifier.height(88.dp)) }
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.SmallFloatingActionButton(onClick = onLog) { Icon(Icons.Filled.Add, contentDescription = "Log a past session") }
            if (vm.active == null) {
                ExtendedFloatingActionButton(
                    onClick = { choosing = true },
                    icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                    text = { Text("Start session") },
                )
            }
        }
    }
    if (choosing) {
        StartSessionDialog(vm.startChoices(Int.MAX_VALUE), { vm.distanceTo(it) }, onPick = { vm.startSession(it); choosing = false }, onCancel = { choosing = false },
            onMap = { choosing = false; onChooseOnMap() })
    }
}

/** The running (or just stopped) session, with the clock and the buttons that end it. */
@Composable
fun ActiveSessionCard(
    a: com.darcooper.kite.data.ActiveSession, onStop: () -> Unit, onFinish: () -> Unit, onResume: () -> Unit, onDiscard: () -> Unit,
    nowMs: Long? = null,
) {
    // Tick once a minute while running.
    var now by remember { mutableStateOf(nowMs ?: System.currentTimeMillis()) }
    if (nowMs == null && a.endMs == null) LaunchedEffect(a.startMs) { while (true) { kotlinx.coroutines.delay(20_000); now = System.currentTimeMillis() } }
    val end = a.endMs ?: now
    val clock = DateTimeFormatter.ofPattern("HH:mm")
    fun at(ms: Long) = clock.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (a.endMs == null) "On the water" else "Session stopped, not logged yet", style = MaterialTheme.typography.labelLarge)
            Text(com.darcooper.kite.domain.fmtDuration(end - a.startMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(listOf(a.spotName.ifBlank { "No spot chosen" }, "started ${at(a.startMs)}" + (a.endMs?.let { ", stopped ${at(it)}" } ?: "")).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (a.endMs == null) {
                    Button(onClick = onStop, modifier = Modifier.weight(1f).height(52.dp)) { Text("Stop and log") }
                } else {
                    Button(onClick = onFinish, modifier = Modifier.weight(1f).height(52.dp)) { Text("Log it") }
                    TextButton(onClick = onResume) { Text("Keep going") }
                }
                TextButton(onClick = onDiscard) { Text("Discard") }
            }
        }
    }
}

/** Spots whose name contains every word typed, in the order given. Blank text keeps them all. */
fun filterSpots(spots: List<Spot>, query: String): List<Spot> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return if (words.isEmpty()) spots else spots.filter { s -> words.all { s.name.lowercase().contains(it) } }
}

/** Most rows the spot chooser shows at once. Typing narrows the list. */
const val PICKER_ROWS = 30

/**
 * Choose a spot: search the ones you have, open the map to pick or add one, or carry on
 * without. [choices] come nearest first when the phone's position is known.
 */
@Composable
fun StartSessionDialog(
    choices: List<Spot>, distance: (Spot) -> Double?, onPick: (Spot?) -> Unit, onCancel: () -> Unit,
    title: String = "Start session at", onMap: (() -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    val shown = filterSpots(choices, query)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (choices.size > 8) {
                    OutlinedTextField(query, { query = it }, label = { Text("Search your spots") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (onMap != null) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onMap).padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Map, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Choose on the map", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
                shown.take(PICKER_ROWS).forEach { s ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(s) }.padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        distance(s)?.let { Text(fmtKm(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (shown.isEmpty()) Text("No spot of yours matches. Choose on the map to find or add it.", Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (shown.size > PICKER_ROWS) Text("${shown.size - PICKER_ROWS} more. Type to narrow the list.", Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Somewhere else (no spot)", Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(null) }.padding(vertical = 12.dp, horizontal = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Without a spot the wind cannot be filled in for you.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun Summary(vm: MainViewModel) {
    val s = vm.sessions
    val topKite = s.groupingBy { it.kiteId }.eachCount().maxByOrNull { it.value }
        ?.let { e -> vm.kites.firstOrNull { it.id == e.key }?.name }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Sessions", s.size.toString(), "", Modifier.weight(1f))
        StatTile("Avg wind", fmtKn(s.map { it.windKn }.average()), "kn", Modifier.weight(1f))
        StatTile("Most used", topKite ?: "–", "", Modifier.weight(1f))
    }
}

@Composable
private fun SessionRow(vm: MainViewModel, s: Session) {
    val kite = vm.kites.firstOrNull { it.id == s.kiteId }?.name ?: "Deleted kite"
    val feel = powerChoices.firstOrNull { it.first == s.power }?.second ?: ""
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(powerColor(s.power)))
            Spacer(Modifier.width(12.dp))
            WindBadge(s.windKn, s.dirDeg?.toDouble(), 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(kite, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Pill(feel, powerColor(s.power), Color.Black)
                }
                Text(
                    "${s.windKn.roundToInt()} kn" + (s.gustKn?.let { ", gusts ${it.roundToInt()}" } ?: "") +
                        (s.dirDeg?.let { " · ${compass(it.toDouble())}" } ?: "") +
                        (if (s.board.isNotBlank()) " · ${s.board}" else "") +
                        when (s.windSource) { "model" -> " · from forecast"; "station" -> " · measured"; else -> "" },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    listOf(s.spotName, WHEN_FMT.format(Instant.ofEpochMilli(s.epochMs).atZone(ZoneId.systemDefault())),
                        s.endMs?.let { com.darcooper.kite.domain.fmtDuration(it - s.epochMs) }.orEmpty())
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (s.windDetail.isNotBlank()) {
                    Text(s.windDetail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (s.notes.isNotBlank()) {
                    Text(s.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = { vm.deleteSession(s.id) }) {
                Icon(Icons.Filled.Delete, "Delete session", tint = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogSessionScreen(
    vm: MainViewModel, spot: Spot?, onClose: () -> Unit, window: Pair<Long, Long>? = null, windowSpotName: String = "",
    /** Called with the spot chosen from the list. Null hides the chooser. */
    onPickSpot: ((Spot) -> Unit)? = null,
    onPickOnMap: (() -> Unit)? = null,
) {
    var pickingSpot by remember { mutableStateOf(false) }
    if (pickingSpot && onPickSpot != null) {
        StartSessionDialog(vm.startChoices(Int.MAX_VALUE), { vm.distanceTo(it) }, title = "Where was the session?",
            onPick = { s -> pickingSpot = false; if (s != null) onPickSpot(s) }, onCancel = { pickingSpot = false },
            onMap = onPickOnMap?.let { go -> { pickingSpot = false; go() } })
    }
    // With a spot, times are in the spot's zone and wind can be prefilled from its forecast.
    LaunchedEffect(spot?.id) { spot?.let { vm.loadConditions(it); vm.loadObservations(it) } }
    val forecast = (spot?.let { vm.conditions[it.id] } as? LoadState.Ready)?.data?.forecast
    val now = remember { System.currentTimeMillis() }
    val offsetSec = forecast?.utcOffsetSec ?: (TimeZone.getDefault().getOffset(now) / 1000)

    var spotName by remember { mutableStateOf(spot?.name ?: windowSpotName) }
    // Timed session: wind across the exact window, from the nearest station and from the forecast.
    var stationWin by remember { mutableStateOf<MainViewModel.StationWindow?>(null) }
    var stationLooked by remember { mutableStateOf(false) }
    // Logging afterwards: start time to the quarter hour and how long you were out.
    var startMin by remember(offsetSec) { mutableIntStateOf(0) }
    var durMin by remember { mutableIntStateOf(90) }
    var windSource by remember { mutableStateOf("manual") }
    var windDetail by remember { mutableStateOf("") }
    var daysAgo by remember { mutableIntStateOf(0) }
    var hour by remember(offsetSec) { mutableIntStateOf((localHourOf(now, offsetSec) - 2).coerceIn(5, 21)) }
    var kiteId by remember { mutableStateOf(vm.kites.singleOrNull()?.id) }
    var wind by remember { mutableStateOf<Int?>(null) }
    var gust by remember { mutableStateOf<Int?>(null) }
    var dir by remember { mutableStateOf<Int?>(null) }
    var power by remember { mutableStateOf<Int?>(null) }
    var notes by remember { mutableStateOf("") }
    // Start on the board used last time.
    var board by remember { mutableStateOf(vm.sessions.firstOrNull()?.board ?: "") }
    // True while the wind fields still hold untouched forecast values.
    var fromModel by remember { mutableStateOf(false) }
    var userEdited by remember { mutableStateOf(false) }

    val epoch = window?.first ?: (epochForLocalHour(now, offsetSec, daysAgo, hour) + startMin * 60_000L)
    // The period the wind is taken over: the timed session, or the start and duration entered here.
    val win = window ?: (epoch to epoch + durMin * 60_000L)
    LaunchedEffect(spot?.id, win) {
        stationLooked = false
        if (spot != null) {
            // Wait for the sliders to settle before asking the station.
            kotlinx.coroutines.delay(if (window == null) 700 else 0)
            stationWin = vm.stationWindow(spot, win.first, win.second); stationLooked = true
        }
    }
    val modelWin = if (forecast != null) forecast.models.firstOrNull()?.let { m ->
        com.darcooper.kite.domain.windowWind(
            com.darcooper.kite.domain.forecastSamples(forecast.times, forecast.utcOffsetSec, m.speedKn, m.gustKn, m.dirDeg), win.first, win.second)
    } else null

    // What your own readings at this spot have shown against each source, once there are enough.
    val stationOffset = com.darcooper.kite.domain.spotOffset(vm.sessions, spot?.id, com.darcooper.kite.domain.stationRef(stationWin?.station?.stationId))?.takeIf { it.usable }
    val modelOffset = com.darcooper.kite.domain.spotOffset(vm.sessions, spot?.id) { it.modelKn }?.takeIf { it.usable }
    fun offsetNote(o: com.darcooper.kite.domain.SpotOffset?, what: String) = o?.let {
        ". Adjusted %+d kn: your %d readings here run that far %s %s".format(it.offsetKn.roundToInt(), it.sessions, if (it.offsetKn > 0) "above" else "below", what)
    } ?: ""
    fun useStation(w: MainViewModel.StationWindow) {
        val add = stationOffset?.offsetKn ?: 0.0
        wind = (w.wind.kn + add).roundToInt().coerceAtLeast(1); gust = w.wind.gustKn?.let { (it + add).roundToInt() }; dir = w.wind.dirDeg?.roundToInt() ?: dir
        windSource = "station"; fromModel = false
        windDetail = "${w.wind.samples} readings at ${w.station.stationName}, ${fmtKm(w.station.distanceKm)} from the spot (${w.wind.minKn.roundToInt()} to ${w.wind.maxKn.roundToInt()} kn)" +
            offsetNote(stationOffset, "the station")
    }
    fun useModel(w: com.darcooper.kite.domain.WindowWind) {
        val add = modelOffset?.offsetKn ?: 0.0
        wind = (w.kn + add).roundToInt().coerceAtLeast(1); gust = w.gustKn?.let { (it + add).roundToInt() }; dir = w.dirDeg?.roundToInt() ?: dir
        windSource = "model"; fromModel = true
        windDetail = "Forecast average over ${w.samples} h (${w.minKn.roundToInt()} to ${w.maxKn.roundToInt()} kn)" + offsetNote(modelOffset, "the forecast")
    }
    // Timed session: prefer a station close enough to stand in for the beach, else the forecast.
    LaunchedEffect(stationWin, stationLooked, modelWin?.kn) {
        if (userEdited) return@LaunchedEffect
        val st = stationWin
        when {
            st != null && st.station.distanceKm <= STATION_TRUST_KM -> useStation(st)
            modelWin != null -> useModel(modelWin)   // replaced by the station if one answers
        }
    }

    val canSave = kiteId != null && wind != null && power != null && epoch <= now && win.second <= now + 15 * 60_000

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Log session") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard("Where and when") {
                if (onPickSpot != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(spot?.name ?: "No spot chosen", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (spot == null) Text("Choose one so the wind can be filled in and the kite's range learned for that spot.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.material3.OutlinedButton(onClick = { pickingSpot = true }) { Text(if (spot == null) "Choose spot" else "Change") }
                    }
                }
                if (spot == null) {
                    OutlinedTextField(
                        spotName, { spotName = it }, label = { Text(if (onPickSpot != null) "Or just type a place name" else "Spot") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (onPickSpot == null) {
                    OutlinedTextField(spotName, { spotName = it }, label = { Text("Spot") }, singleLine = true, readOnly = true, modifier = Modifier.fillMaxWidth())
                }
                if (window != null) {
                    val clock = DateTimeFormatter.ofPattern("HH:mm")
                    fun at(ms: Long) = clock.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
                    Text("${at(window.first)} to ${at(window.second)} · ${com.darcooper.kite.domain.fmtDuration(window.second - window.first)} on the water",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Today", "Yesterday", "2 days ago").forEachIndexed { i, label ->
                            FilterChip(daysAgo == i, { daysAgo = i }, { Text(label) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Start", Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("%02d:%02d".format(hour, startMin), Modifier.width(60.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        // 05:00 to 21:45 in quarter hours.
                        Slider((hour * 4 + startMin / 15).toFloat(), { val q = it.roundToInt(); hour = q / 4; startMin = (q % 4) * 15 },
                            valueRange = 20f..87f, steps = 66, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("For", Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(com.darcooper.kite.domain.fmtDuration(durMin * 60_000L), Modifier.width(60.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        // 15 minutes to 6 hours.
                        Slider((durMin / 15).toFloat(), { durMin = it.roundToInt() * 15 }, valueRange = 1f..24f, steps = 22, modifier = Modifier.weight(1f))
                    }
                    val clock = DateTimeFormatter.ofPattern("HH:mm")
                    Text(
                        if (win.second > now + 15 * 60_000) "That ends in the future. Shorten it or move the start."
                        else "Out until " + clock.format(Instant.ofEpochMilli(win.second).atOffset(java.time.ZoneOffset.ofTotalSeconds(offsetSec))) + ". Wind below is for this period.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (win.second > now + 15 * 60_000) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard(if (window != null) "Which kite did you fly?" else "Kite") {
                if (vm.kites.isEmpty()) {
                    QuickAddKite(vm)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        vm.kites.forEach { k -> FilterChip(kiteId == k.id, { kiteId = k.id }, { Text(k.name) }) }
                    }
                }
            }

            SectionCard("Wind during the session",
                trailing = when { windSource == "station" && !userEdited -> "measured nearby"; fromModel -> "from forecast"; else -> null }) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stepper("Average", wind, Modifier.weight(1f)) { wind = it; userEdited = true; fromModel = false; windSource = "manual"; windDetail = "" }
                    Stepper("Gust", gust, Modifier.weight(1f), startAt = (wind ?: 18) + 5) { gust = it; userEdited = true; fromModel = false; windSource = "manual"; windDetail = "" }
                }
                run {
                    stationWin?.let { w ->
                        TextButton(onClick = { userEdited = false; useStation(w) }) {
                            Text("Measured: ${w.wind.kn.roundToInt()} kn" + (w.wind.gustKn?.let { " gusting ${it.roundToInt()}" } ?: "") +
                                " at ${w.station.stationName}, ${fmtKm(w.station.distanceKm)} away")
                        }
                    }
                    modelWin?.let { w ->
                        TextButton(onClick = { userEdited = false; useModel(w) }) {
                            Text("Forecast for those hours: ${w.kn.roundToInt()} kn" + (w.gustKn?.let { " gusting ${it.roundToInt()}" } ?: ""))
                        }
                    }
                    if (windDetail.isNotBlank()) Text(windDetail, style = MaterialTheme.typography.bodySmall)
                    if (spot != null && stationLooked && stationWin == null) {
                        Text("No weather station reported near this spot during the session.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("N" to 0, "NE" to 45, "E" to 90, "SE" to 135, "S" to 180, "SW" to 225, "W" to 270, "NW" to 315).forEach { (l, d) ->
                        val selected = dir != null && compass(dir!!.toDouble()).let { it == l || (it.length == 3 && it.drop(1) == l) }
                        FilterChip(selected, { dir = d; userEdited = true; fromModel = false; windSource = "manual"; windDetail = "" }, { Text(l) })
                    }
                }
                Text(
                    when {
                        windSource == "station" -> "Averaged from the nearest weather station over your exact session time. It is not on the beach, so adjust it if the wind felt different."
                        fromModel && spot != null -> "No station close enough, so this is the forecast averaged over your session. A handheld meter or a beach station reading is better if you have one."
                        fromModel -> "Filled from the forecast for that hour. Change it to what you measured if you can: " +
                            "learned ranges are only as good as these numbers."
                        wind == null && spot != null -> "Looking up the wind for that period. You can also enter your own."
                        spot == null || forecast == null -> "Enter the wind you measured or saw on a local station."
                        spot != null && (stationWin != null || modelWin != null) ->
                            "Your own reading. Good. It is saved beside the station and forecast figures, and after ${com.darcooper.kite.domain.MIN_OFFSET_SESSIONS} such sessions here the app corrects those for this spot."
                        else -> "Your own reading. Good."
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("Board") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Session.BOARDS.forEach { b -> FilterChip(board == b, { board = if (board == b) "" else b }, { Text(b) }) }
                }
            }

            SectionCard("How did the kite feel?") { PowerPicker(power) { power = it } }

            OutlinedTextField(notes, { notes = it }, label = { Text("Notes (water state, lines, anything odd)") }, modifier = Modifier.fillMaxWidth())

            Button(
                enabled = canSave,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                onClick = {
                    vm.addSession(
                        Session(
                            id = UUID.randomUUID().toString(),
                            epochMs = epoch,
                            spotId = spot?.id,
                            spotName = spotName.trim(),
                            kiteId = kiteId!!,
                            windKn = wind!!.toDouble(),
                            gustKn = gust?.toDouble(),
                            dirDeg = dir,
                            power = power!!,
                            notes = notes.trim(),
                            windSource = windSource,
                            board = board,
                            endMs = win.second,
                            windDetail = windDetail,
                            stationKn = stationWin?.wind?.kn,
                            stationId = stationWin?.station?.stationId,
                            modelKn = modelWin?.kn,
                        )
                    )
                    if (window != null) vm.discardSession()
                    onClose()
                },
            ) { Text("Save session") }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Big plus and minus control for a whole number of knots. */
@Composable
private fun Stepper(label: String, value: Int?, modifier: Modifier = Modifier, startAt: Int = 18, onChange: (Int) -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = { onChange(((value ?: startAt) - 1).coerceAtLeast(1)) }) { Icon(Icons.Filled.Remove, "Less") }
            Text(
                value?.toString() ?: "–", Modifier.width(64.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                color = Color(windColor(value?.toDouble())),
            )
            FilledTonalIconButton(onClick = { onChange(((value ?: (startAt - 1)) + 1).coerceAtMost(70)) }) { Icon(Icons.Filled.Add, "More") }
        }
        Text("kn", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Five-step scale from far too small to overpowered. */
@Composable
private fun PowerPicker(selected: Int?, onPick: (Int) -> Unit) {
    val short = listOf("Way under", "Under", "Ideal", "Powered", "Over")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        powerChoices.forEachIndexed { n, (v, _) ->
            val on = selected == v
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (on) powerColor(v) else MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onPick(v) }.padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.width(18.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (on) Color.Black else powerColor(v)))
                Text(short[n], style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                    color = if (on) Color.Black else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
        }
    }
    Text(
        powerChoices.firstOrNull { it.first == selected }?.second ?: "Pick one",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun QuickAddKite(vm: MainViewModel) {
    var size by remember { mutableStateOf("") }
    val v = size.toDoubleOrNull()?.takeIf { it in 1.0..25.0 }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            size, { size = it }, label = { Text("Kite size m²") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
        )
        TextButton(enabled = v != null, onClick = { vm.addKite(kiteLabel(v!!), v); size = "" }) { Text("Add kite") }
    }
}

fun kiteLabel(size: Double): String =
    (if (size == size.toInt().toDouble()) size.toInt().toString() else size.toString()) + " m"
