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
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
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
import com.darcooper.kite.data.Net
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.powerChoices
import com.darcooper.kite.domain.spotZone
import com.darcooper.kite.domain.windColor
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToInt

/** A station this close stands in for the beach when a timed session is logged. A judgement call. */
const val STATION_TRUST_KM = 30.0

private val WHEN_FMT = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

@Composable
fun SessionsScreen(vm: MainViewModel, onLog: () -> Unit, onFinish: () -> Unit = {}, onChooseOnMap: () -> Unit = {}, onEdit: (String) -> Unit = {}) {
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
        // Not drawn when empty: it would lie over the text above and hide it from a screen reader.
        else LazyColumn(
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
            items(vm.sessions, key = { it.id }) { s -> SessionRow(vm, s) { onEdit(s.id) } }
            item { Spacer(Modifier.height(88.dp)) }
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.SmallFloatingActionButton(onClick = onLog) { Icon(Icons.Filled.Add, contentDescription = "Log a past session") }
            if (vm.active == null) {
                ExtendedFloatingActionButton(
                    onClick = { choosing = true },
                    // The button hides its text from screen readers, so the icon has to carry the name.
                    icon = { Icon(Icons.Filled.PlayArrow, contentDescription = "Start session") },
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
    var discarding by rememberSaveable { mutableStateOf(false) }
    if (discarding) ConfirmDialog("Discard this session?", "${com.darcooper.kite.domain.fmtDuration(end - a.startMs)} on the water will not be logged.",
        yes = "Discard it", onYes = { discarding = false; onDiscard() }, onNo = { discarding = false })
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
                TextButton(onClick = { discarding = true }) { Text("Discard") }
            }
        }
    }
}

/** Asks before something is thrown away for good. */
@Composable
fun ConfirmDialog(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit, no: String = "Keep it") {
    // A second tap can come before the dialog has closed.
    var done by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onNo, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { if (!done) { done = true; onYes() } }) { Text(yes, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onNo) { Text(no) } },
    )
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
        StatTile("Avg wind", s.map { it.windKn }.average().roundToInt().toString(), "kn", Modifier.weight(1f))
        StatTile("Most used", topKite ?: "–", "", Modifier.weight(1f))
    }
}

@Composable
private fun SessionRow(vm: MainViewModel, s: Session, onEdit: () -> Unit) {
    val kite = vm.kites.firstOrNull { it.id == s.kiteId }?.name ?: "Deleted kite"
    val feel = powerChoices.firstOrNull { it.first == s.power }?.second ?: ""
    Surface(onEdit, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer,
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
                    listOf(s.spotName, WHEN_FMT.format(Instant.ofEpochMilli(s.epochMs).atZone(spotZone(s.utcOffsetSec, s.epochMs))),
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
            Icon(Icons.Filled.Edit, "Edit session", Modifier.padding(end = 16.dp).size(20.dp), tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/** What still keeps a session from being saved, in words, or null when nothing does. */
fun stillToDo(hasKites: Boolean, kite: Boolean, wind: Boolean, power: Boolean, endsInFuture: Boolean): String? =
    listOfNotNull(
        if (kite) null else if (hasKites) "choose a kite" else "add a kite",
        if (wind) null else "set the wind",
        if (power) null else "say how the kite felt",
        if (endsInFuture) "move the time, it ends in the future" else null,
    ).takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Still to do: ", postfix = ".")

/** When a session that is being logged began, as a first guess: two hours ago, or the afternoon before when that was in the night. */
fun likelyStart(now: java.time.LocalDateTime): java.time.LocalDateTime = now.minusHours(2).let { t ->
    if (t.hour < 5) t.toLocalDate().minusDays(1).atTime(17, 0) else t.toLocalDate().atTime(t.hour.coerceAtMost(21), 0)
}

/** The form for a new session, for the timed one that has just been stopped ([window]), or for changing one ([edit]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogSessionScreen(
    vm: MainViewModel, spot: Spot?, onClose: () -> Unit, window: Pair<Long, Long>? = null, windowSpotName: String = "",
    /** Called with the spot chosen from the list. Null hides the chooser. */
    onPickSpot: ((Spot) -> Unit)? = null,
    onPickOnMap: (() -> Unit)? = null,
    edit: Session? = null,
) {
    var pickingSpot by remember { mutableStateOf(false) }
    if (pickingSpot && onPickSpot != null) {
        StartSessionDialog(vm.startChoices(Int.MAX_VALUE), { vm.distanceTo(it) }, title = "Where was the session?",
            onPick = { s -> pickingSpot = false; if (s != null) onPickSpot(s) }, onCancel = { pickingSpot = false },
            onMap = onPickOnMap?.let { go -> { pickingSpot = false; go() } })
    }
    LaunchedEffect(spot?.id) { spot?.let { vm.loadConditions(it); vm.loadObservations(it) } }
    val loaded = (spot?.let { vm.conditions[it.id] } as? LoadState.Ready)?.data
    val forecast = loaded?.forecast
    val now = remember { System.currentTimeMillis() }
    // A new session is entered on the spot's own clock, and keeps it, so the list and this form always show the same hour.
    val zone: ZoneId = if (edit != null) spotZone(edit.utcOffsetSec, edit.epochMs) else spotZone(forecast?.utcOffsetSec, now)

    // Everything typed or picked is kept across a turn of the phone and a trip to the map.
    var spotName by rememberSaveable { mutableStateOf(edit?.spotName ?: windowSpotName) }
    var pickedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var pickedStart by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickedLength by rememberSaveable { mutableStateOf<Int?>(null) }
    var kiteId by rememberSaveable { mutableStateOf(edit?.kiteId ?: vm.kites.singleOrNull()?.id) }
    var wind by rememberSaveable { mutableStateOf(edit?.windKn?.roundToInt()) }
    var gust by rememberSaveable { mutableStateOf(edit?.gustKn?.roundToInt()) }
    var dir by rememberSaveable { mutableStateOf(edit?.dirDeg) }
    var power by rememberSaveable { mutableStateOf(edit?.power) }
    var notes by rememberSaveable { mutableStateOf(edit?.notes ?: "") }
    // Start on the board used last time.
    var board by rememberSaveable { mutableStateOf(edit?.board ?: vm.sessions.firstOrNull()?.board ?: "") }
    var windSource by rememberSaveable { mutableStateOf(edit?.windSource ?: "manual") }
    var windDetail by rememberSaveable { mutableStateOf(edit?.windDetail ?: "") }
    // As it stood when the form was opened: the app may read a session's forecast again meanwhile.
    var modelKn by rememberSaveable { mutableStateOf(edit?.modelKn) }
    var modelOverWater by rememberSaveable { mutableStateOf(edit?.modelOverWater == true) }
    // False while the wind may be filled in by the app; true once it is yours, and for a logged session until its time moves.
    var windFixed by rememberSaveable { mutableStateOf(edit != null) }
    fun own() { windFixed = true; windSource = "manual"; windDetail = "" }
    // Wind the app filled in belongs to the place and the hours it was read for.
    fun clearFound() { windFixed = false; wind = null; gust = null; dir = null; windDetail = ""; windSource = "manual" }

    // Another spot means another wind. The kite, the feel and the notes stay.
    var windSpot by rememberSaveable { mutableStateOf(spot?.id) }
    LaunchedEffect(spot?.id) {
        if (spot != null) spotName = spot.name
        if (windSpot != spot?.id) {
            windSpot = spot?.id
            if (windSource != "manual") clearFound()
        }
    }

    // ---- When ----
    val was = edit?.let { Instant.ofEpochMilli(it.epochMs).atZone(zone) }
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val first = was?.toLocalDateTime() ?: likelyStart(Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime())
    val day = pickedDay?.let(LocalDate::ofEpochDay) ?: first.toLocalDate()
    val startMin = pickedStart ?: (first.hour * 60 + first.minute)
    val lengthMin = pickedLength ?: edit?.endMs?.let { ((it - edit.epochMs) / 60_000).toInt() }
    val sameTime = edit != null && pickedDay == null && pickedStart == null && pickedLength == null
    val start = window?.first ?: if (sameTime) edit!!.epochMs else day.atTime(startMin / 60, startMin % 60).atZone(zone).toInstant().toEpochMilli()
    // An old session may have no end. It keeps none until a length is set, and its wind is looked up over an hour and a half.
    val end: Long? = window?.second ?: when {
        sameTime -> edit!!.endMs
        lengthMin == null && edit != null -> null
        else -> start + (lengthMin ?: 90) * 60_000L
    }
    val win = start to (end ?: (start + Session.GUESS_MS))
    val inFuture = win.second > now + 15 * 60_000
    fun timeMoved() { if (windSource != "manual") clearFound() }

    // ---- Wind across that time, from the nearest station and from the forecast ----
    // Kept with the spot and the hours it was found for, so nothing found for other hours can be taken for these.
    var found by remember { mutableStateOf<FoundWind?>(null) }
    val here = found?.takeIf { it.spotId == spot?.id && it.win == win }
    val stationWin = here?.station
    val looked = here?.done == true
    val loadedWin = forecast?.models?.firstOrNull()?.let { m ->
        com.darcooper.kite.domain.windowWind(
            com.darcooper.kite.domain.forecastSamples(forecast.times, forecast.utcOffsetSec, m.speedKn, m.gustKn, m.dirDeg), win.first, win.second)
    }
    LaunchedEffect(spot?.id, win, loadedWin == null) {
        if (spot == null || inFuture) return@LaunchedEffect
        // Wait for the sliders to settle before asking.
        kotlinx.coroutines.delay(if (window == null) 700 else 0)
        val answer = runCatching { vm.stationWindow(spot, win.first, win.second) }
        val failed = answer.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it else Net.words(it).trimEnd('.') }
        val station = answer.getOrNull()
        found = FoundWind(spot.id, win, station, null, done = loadedWin != null, failed)
        if (loadedWin == null) found = FoundWind(spot.id, win, station, vm.pastWind(spot, win.first, win.second), done = true, failed)
    }
    val modelWin = loadedWin ?: here?.past

    // What your own readings at this spot have shown against each source, once there are enough.
    val stationOffset = com.darcooper.kite.domain.spotOffset(vm.sessions, spot?.id, com.darcooper.kite.domain.stationRef(stationWin?.station?.stationId))?.takeIf { it.usable }
    val modelOffset = com.darcooper.kite.domain.spotOffset(vm.sessions, spot?.id, com.darcooper.kite.domain.forecastRef)?.takeIf { it.usable }
    fun offsetNote(o: com.darcooper.kite.domain.SpotOffset?, what: String) = o?.let {
        ". ${com.darcooper.kite.domain.ADJUSTED} %+d kn: your %d readings here run that far %s %s".format(it.offsetKn.roundToInt(), it.sessions, if (it.offsetKn > 0) "above" else "below", what)
    } ?: ""
    fun useStation(w: MainViewModel.StationWindow) {
        val add = stationOffset?.offsetKn ?: 0.0
        wind = (w.wind.kn + add).roundToInt().coerceAtLeast(1); gust = w.wind.gustKn?.let { (it + add).roundToInt() }; dir = w.wind.dirDeg?.roundToInt() ?: dir
        windSource = "station"
        windDetail = "${w.wind.samples} readings at ${w.station.stationName}, ${fmtKm(w.station.distanceKm)} from the spot (${w.wind.minKn.roundToInt()} to ${w.wind.maxKn.roundToInt()} kn)" +
            offsetNote(stationOffset, "the station")
    }
    fun useModel(w: com.darcooper.kite.domain.WindowWind) {
        val add = modelOffset?.offsetKn ?: 0.0
        wind = (w.kn + add).roundToInt().coerceAtLeast(1); gust = w.gustKn?.let { (it + add).roundToInt() }; dir = w.dirDeg?.roundToInt() ?: dir
        windSource = "model"; modelKn = w.kn; modelOverWater = true
        windDetail = com.darcooper.kite.domain.forecastDetail(w) + offsetNote(modelOffset, "the forecast")
    }
    // Prefer a station close enough to stand in for the beach, else the forecast.
    LaunchedEffect(win, stationWin, looked, modelWin?.kn, windFixed) {
        if (windFixed) return@LaunchedEffect
        val st = stationWin
        when {
            st != null && st.station.distanceKm <= STATION_TRUST_KM -> useStation(st)
            modelWin != null -> useModel(modelWin)   // replaced by the station if one answers
        }
    }

    // One id for this form, so a second tap on Save replaces the session instead of adding it again.
    val id = rememberSaveable { edit?.id ?: UUID.randomUUID().toString() }
    val missing = stillToDo(vm.kites.isNotEmpty(), kiteId != null, wind != null, power != null, inFuture)
    fun save() {
        val same = sameTime && spot?.id == edit?.spotId
        val saved = vm.putSession(
            (edit ?: Session(id = id, epochMs = 0, kiteId = "", windKn = 0.0, power = 0)).copy(
                epochMs = start, endMs = end, spotId = spot?.id ?: edit?.spotId, spotName = spotName.trim(), kiteId = kiteId!!,
                // A figure that was not touched keeps its decimals.
                windKn = edit?.windKn?.takeIf { it.roundToInt() == wind } ?: wind!!.toDouble(),
                gustKn = edit?.gustKn?.takeIf { it.roundToInt() == gust } ?: gust?.toDouble(),
                dirDeg = dir, power = power!!, notes = notes.trim(), board = board, windSource = windSource, windDetail = windDetail,
                // What the station and the forecast said belongs to the hours it was read for.
                stationKn = if (same) edit?.stationKn else stationWin?.wind?.kn,
                stationId = if (same) edit?.stationId else stationWin?.station?.stationId,
                modelKn = if (same) modelKn else modelWin?.kn,
                modelOverWater = if (same) modelOverWater else true,
                utcOffsetSec = if (edit != null) edit.utcOffsetSec else zone.rules.getOffset(Instant.ofEpochMilli(start)).totalSeconds,
            )
        )
        // Not on the phone's storage: the form and the running session stay, so nothing is lost and Save can be tapped again.
        if (!saved) return
        if (window != null) vm.discardSession()
        onClose()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (edit != null) "Edit session" else "Log session") },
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
                    OutlinedTextField(spot.name, {}, label = { Text("Spot") }, singleLine = true, readOnly = true, modifier = Modifier.fillMaxWidth())
                }
                if (window != null) {
                    fun at(ms: Long) = CLOCK.format(Instant.ofEpochMilli(ms).atZone(zone))
                    Text("${at(window.first)} to ${at(window.second)} · ${com.darcooper.kite.domain.fmtDuration(window.second - window.first)} on the water",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                } else {
                    DayChips(day, today) { pickedDay = it.toEpochDay(); timeMoved() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Start", Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("%02d:%02d".format(startMin / 60, startMin % 60), Modifier.width(68.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        // 05:00 to 21:45 in quarter hours.
                        Slider((startMin / 15f).coerceIn(20f, 87f), { pickedStart = it.roundToInt() * 15; timeMoved() },
                            valueRange = 20f..87f, steps = 66, modifier = Modifier.weight(1f).testTag("start"))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("For", Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (end == null) "not set" else com.darcooper.kite.domain.fmtDuration(end - start), Modifier.width(68.dp),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        // 15 minutes to 6 hours.
                        Slider(((lengthMin ?: 90) / 15f).coerceIn(1f, 24f), { pickedLength = it.roundToInt() * 15; timeMoved() },
                            valueRange = 1f..24f, steps = 22, modifier = Modifier.weight(1f).testTag("length"))
                    }
                    if (inFuture || end != null) Text(
                        if (inFuture) "That ends in the future. Shorten it or move the start."
                        else "Out until " + CLOCK.format(Instant.ofEpochMilli(win.second).atZone(zone)) + ". The wind below is for this period.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (inFuture) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard(if (window != null) "Which kite did you fly?" else "Kite") {
                if (vm.kites.isEmpty()) {
                    QuickAddKite(vm) { kiteId = it }
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        vm.kites.forEach { k -> FilterChip(kiteId == k.id, { kiteId = k.id }, { Text(k.name) }) }
                    }
                }
                if (kiteId != null && vm.kites.none { it.id == kiteId }) Text("Logged on a kite you have since deleted. Leave it, or choose another.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionCard("Wind during the session", trailing = when (windSource) { "station" -> "measured nearby"; "model" -> "from forecast"; else -> null }) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stepper("Average", wind, Modifier.weight(1f)) { wind = it; own() }
                    Stepper("Gust", gust, Modifier.weight(1f), startAt = (wind ?: 18) + 5) { gust = it; own() }
                }
                stationWin?.let { w ->
                    TextButton(onClick = { windFixed = true; useStation(w) }) {
                        Text("Measured: ${w.wind.kn.roundToInt()} kn" + (w.wind.gustKn?.let { " gusting ${it.roundToInt()}" } ?: "") +
                            " at ${w.station.stationName}, ${fmtKm(w.station.distanceKm)} away")
                    }
                }
                modelWin?.let { w ->
                    TextButton(onClick = { windFixed = true; useModel(w) }) {
                        Text("Forecast for those hours: ${w.kn.roundToInt()} kn" + (w.gustKn?.let { " gusting ${it.roundToInt()}" } ?: ""))
                    }
                }
                if (windDetail.isNotBlank()) Text(windDetail, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("N" to 0, "NE" to 45, "E" to 90, "SE" to 135, "S" to 180, "SW" to 225, "W" to 270, "NW" to 315).forEach { (l, d) ->
                        val selected = dir != null && compass(dir!!.toDouble()).let { it == l || (it.length == 3 && it.drop(1) == l) }
                        FilterChip(selected, { dir = d; own() }, { Text(l) })
                    }
                }
                Text(
                    when {
                        windSource == "station" -> "Averaged from the nearest weather station over your session. It is not on the beach, so adjust it if the wind felt different."
                        windSource == "model" && here?.failed != null -> "The weather stations could not be read (${here.failed}), so this is the forecast averaged over your session. " +
                            "Stations keep their readings for at least 3 days: open the session again before then to use the measured wind."
                        windSource == "model" -> "No station reading close enough for that time, so this is the forecast averaged over your session. A handheld meter or a beach station is better if you have one."
                        wind == null && spot == null -> "Enter the wind you measured or saw on a local station."
                        wind == null && !looked && !inFuture -> "Looking up the wind for that period. You can also enter your own."
                        wind == null && here?.failed != null -> "The weather stations could not be read (${here.failed}). Enter what you measured or remember."
                        wind == null -> "No wind found for that time. Enter what you measured or remember."
                        stationWin != null || modelWin != null ->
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

            if (missing != null) Text(missing, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
            Button(::save, enabled = missing == null, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(if (edit != null) "Save changes" else "Save session") }
            if (edit != null) {
                var deleting by rememberSaveable { mutableStateOf(false) }
                TextButton({ deleting = true }, Modifier.fillMaxWidth()) { Text("Delete session", color = MaterialTheme.colorScheme.error) }
                if (deleting) ConfirmDialog("Delete this session?", "It goes from the log, and so does what it taught about the kite's wind range.",
                    yes = "Delete", onYes = { deleting = false; vm.deleteSession(edit.id); onClose() }, onNo = { deleting = false })
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Wind found for one spot and one stretch of time. [done]: there is nothing more to wait for. [failed]: why the stations could not be read. */
private class FoundWind(
    val spotId: String, val win: Pair<Long, Long>, val station: MainViewModel.StationWindow?, val past: com.darcooper.kite.domain.WindowWind?, val done: Boolean, val failed: String?,
)

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** Today, the two days before, or any other day from a calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayChips(day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    var calendar by rememberSaveable { mutableStateOf(false) }
    val near = listOf("Today", "Yesterday", "2 days ago")
    val back = java.time.temporal.ChronoUnit.DAYS.between(day, today)
    val older = back !in near.indices
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The chosen day must be in sight: at the end of the row it would be cut off by the edge of the screen.
        if (older) FilterChip(true, { calendar = true }, { Text(day.format(DAY)) })
        near.forEachIndexed { i, label -> FilterChip(back == i.toLong(), { onPick(today.minusDays(i.toLong())) }, { Text(label) }) }
        if (!older) FilterChip(false, { calendar = true }, { Text("Other day") })
    }
    if (!calendar) return
    fun ms(d: LocalDate) = d.toEpochDay() * 86_400_000L
    val state = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = ms(day), yearRange = (today.year - 5)..today.year,
        selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= ms(today)
        },
    )
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = { calendar = false },
        confirmButton = { TextButton({ calendar = false; state.selectedDateMillis?.let { onPick(LocalDate.ofEpochDay(it / 86_400_000L)) } }) { Text("Use this day") } },
        dismissButton = { TextButton({ calendar = false }) { Text("Cancel") } },
    ) { androidx.compose.material3.DatePicker(state) }
}

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM")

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
private fun QuickAddKite(vm: MainViewModel, onAdded: (String) -> Unit) {
    var size by remember { mutableStateOf("") }
    val v = kiteSize(size)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            size, { size = it }, label = { Text("Kite size m²") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
        )
        TextButton(enabled = v != null, onClick = { onAdded(vm.addKite(kiteLabel(v!!), v).id); size = "" }) { Text("Add kite") }
    }
}

fun kiteLabel(size: Double): String =
    (if (size == size.toInt().toDouble()) size.toInt().toString() else size.toString()) + " m"

/** A kite size in square metres as typed, or null when it is not one. Some keyboards offer a comma. */
fun kiteSize(typed: String): Double? = typed.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..25.0 }
