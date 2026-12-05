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
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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

private val WHEN_FMT = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

@Composable
fun SessionsScreen(vm: MainViewModel, onLog: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (vm.sessions.isEmpty()) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("No sessions yet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "After each ride, log the kite you used, the wind and how it felt. " +
                        "The Kites tab turns that into your real wind range for each kite.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Spacer(Modifier.height(4.dp)) }
            if (vm.sessions.isNotEmpty()) item { Summary(vm) }
            items(vm.sessions, key = { it.id }) { s -> SessionRow(vm, s) }
            item { Spacer(Modifier.height(88.dp)) }
        }
        ExtendedFloatingActionButton(
            onClick = onLog,
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Log session") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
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
                        if (s.windSource == "model") " · from forecast" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    listOf(s.spotName, WHEN_FMT.format(Instant.ofEpochMilli(s.epochMs).atZone(ZoneId.systemDefault())))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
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
fun LogSessionScreen(vm: MainViewModel, spot: Spot?, onClose: () -> Unit) {
    // With a spot, times are in the spot's zone and wind can be prefilled from its forecast.
    LaunchedEffect(spot?.id) { spot?.let { vm.loadConditions(it); vm.loadObservations(it) } }
    val measured = spot?.let { vm.observations[it.id] }?.firstOrNull()
    val forecast = (spot?.let { vm.conditions[it.id] } as? LoadState.Ready)?.data?.forecast
    val now = remember { System.currentTimeMillis() }
    val offsetSec = forecast?.utcOffsetSec ?: (TimeZone.getDefault().getOffset(now) / 1000)

    var spotName by remember { mutableStateOf(spot?.name ?: "") }
    var daysAgo by remember { mutableIntStateOf(0) }
    var hour by remember(offsetSec) { mutableIntStateOf(localHourOf(now, offsetSec).coerceIn(5, 21)) }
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

    val epoch = epochForLocalHour(now, offsetSec, daysAgo, hour)

    // Prefill from the forecast for the chosen hour until the user changes the numbers.
    LaunchedEffect(forecast, epoch) {
        if (forecast == null || userEdited) return@LaunchedEffect
        val i = indexForEpoch(forecast.times, forecast.utcOffsetSec, epoch)
        val best = forecast.models.firstOrNull()
        val s = best?.speedKn?.getOrNull(i)
        if (i >= 0 && s != null) {
            wind = s.roundToInt()
            gust = best.gustKn.getOrNull(i)?.roundToInt()
            dir = best.dirDeg.getOrNull(i)?.roundToInt()
            fromModel = true
        }
    }

    val canSave = kiteId != null && wind != null && power != null && epoch <= now + 3_600_000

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
                OutlinedTextField(
                    spotName, { spotName = it }, label = { Text("Spot") }, singleLine = true,
                    readOnly = spot != null, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Today", "Yesterday", "2 days ago").forEachIndexed { i, label ->
                        FilterChip(daysAgo == i, { daysAgo = i }, { Text(label) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("%02d:00".format(hour), Modifier.width(60.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Slider(hour.toFloat(), { hour = it.roundToInt() }, valueRange = 5f..21f, steps = 15, modifier = Modifier.weight(1f))
                }
            }

            SectionCard("Kite") {
                if (vm.kites.isEmpty()) {
                    QuickAddKite(vm)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        vm.kites.forEach { k -> FilterChip(kiteId == k.id, { kiteId = k.id }, { Text(k.name) }) }
                    }
                }
            }

            SectionCard("Wind", trailing = if (fromModel) "from forecast" else null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stepper("Average", wind, Modifier.weight(1f)) { wind = it; userEdited = true; fromModel = false }
                    Stepper("Gust", gust, Modifier.weight(1f), startAt = (wind ?: 18) + 5) { gust = it; userEdited = true; fromModel = false }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("N" to 0, "NE" to 45, "E" to 90, "SE" to 135, "S" to 180, "SW" to 225, "W" to 270, "NW" to 315).forEach { (l, d) ->
                        val selected = dir != null && compass(dir!!.toDouble()).let { it == l || (it.length == 3 && it.drop(1) == l) }
                        FilterChip(selected, { dir = d; userEdited = true; fromModel = false }, { Text(l) })
                    }
                }
                if (measured?.windKn != null && daysAgo == 0) {
                    TextButton(onClick = {
                        wind = measured.windKn.roundToInt(); gust = measured.gustKn?.roundToInt(); dir = measured.dirDeg?.roundToInt() ?: dir
                        userEdited = true; fromModel = false
                    }) {
                        Text("Use ${measured.stationName} reading: ${measured.windKn.roundToInt()} kn" +
                            (measured.gustKn?.let { " gusting ${it.roundToInt()}" } ?: "") + ", ${fmtKm(measured.distanceKm)} away")
                    }
                }
                Text(
                    when {
                        fromModel -> "Filled from the forecast for that hour. Change it to what you measured if you can: " +
                            "learned ranges are only as good as these numbers."
                        spot == null || forecast == null -> "Enter the wind you measured or saw on a local station."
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
                            windSource = if (fromModel) "model" else "manual",
                            board = board,
                        )
                    )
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
