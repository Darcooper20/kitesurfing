package com.darcooper.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.compassNames
import com.darcooper.kite.domain.compassToDeg
import com.darcooper.kite.domain.dayLabel
import com.darcooper.kite.domain.hourOf
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.shoreRating
import com.darcooper.kite.domain.tideEvents
import com.darcooper.kite.domain.timeLabelAt
import com.darcooper.kite.domain.windArrow
import com.darcooper.kite.domain.windColor
import kotlin.math.roundToInt

private fun kn(v: Double?) = v?.roundToInt()?.toString() ?: "–"
private fun one(v: Double?) = v?.let { "%.1f".format(it) } ?: "–"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotScreen(vm: MainViewModel, spot: Spot, onBack: () -> Unit, onLog: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(spot.id, spot.lat, spot.lon) { vm.loadConditions(spot) }
    val state = vm.conditions[spot.id]

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(spot.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { vm.loadConditions(spot, force = true) }) { Icon(Icons.Filled.Refresh, "Refresh") }
                    IconButton(onClick = { editing = true }) { Icon(Icons.Filled.Edit, "Edit spot") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (spot.approx) {
                Note("Approximate location. This starter spot was not surveyed. Check it on the map and correct it with the edit button.")
            }
            if (spot.seaBearing == null) {
                Note("Sea bearing not set, so onshore and offshore wind cannot be rated. Set it with the edit button.")
            }
            when (state) {
                null, LoadState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(8.dp))
                    Text("Loading forecast…")
                }
                is LoadState.Failed -> {
                    Note("Could not load the forecast: ${state.message}")
                    Button(onClick = { vm.loadConditions(spot, force = true) }) { Text("Try again") }
                }
                is LoadState.Ready -> {
                    NowCard(vm, spot, state.data)
                    Button(onClick = onLog, modifier = Modifier.fillMaxWidth()) { Text("Log a session here") }
                    TideCard(state.data)
                    ForecastTable(spot, state.data)
                }
            }
            if (spot.notes.isNotBlank()) Text(spot.notes)
            Text(
                "Weather and marine data: Open-Meteo.com (CC BY 4.0). Map: OpenFreeMap, © OpenStreetMap contributors. " +
                    "Forecasts are model output, not observations. Not for navigation.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (editing) EditSpotDialog(vm, spot, onClose = { editing = false }, onDeleted = { editing = false; onBack() })
}

@Composable
private fun Note(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NowCard(vm: MainViewModel, spot: Spot, data: SpotConditions) {
    val f = data.forecast
    val i = indexForEpoch(f.times, f.utcOffsetSec, System.currentTimeMillis())
    val best = f.models.firstOrNull()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Now (forecast)", style = MaterialTheme.typography.titleMedium)
            if (i < 0 || best == null) {
                Text("No forecast for the current hour.")
                return@Column
            }
            val speed = best.speedKn.getOrNull(i)
            val gust = best.gustKn.getOrNull(i)
            val dir = best.dirDeg.getOrNull(i)
            Text(
                "${kn(speed)} kn, gusting ${kn(gust)} kn" + (dir?.let { "  ${windArrow(it)} ${compass(it)}" } ?: ""),
                style = MaterialTheme.typography.headlineSmall,
            )
            if (dir != null && spot.seaBearing != null) {
                val r = shoreRating(dir, spot.seaBearing)
                Text(
                    r.label + if (r.caution) ": wind blows out to sea" else "",
                    color = if (r.caution) MaterialTheme.colorScheme.error else Color.Unspecified,
                    fontWeight = FontWeight.Bold,
                )
            }
            // How far apart the models are right now: a rough confidence signal.
            val all = f.models.mapNotNull { it.speedKn.getOrNull(i) }
            if (all.size >= 2) {
                Text("Models range ${kn(all.min())} to ${kn(all.max())} kn across ${all.size} models")
            }
            val m = data.marine
            val mi = m?.let { indexForEpoch(it.times, f.utcOffsetSec, System.currentTimeMillis()) } ?: -1
            Text(
                "Air ${one(f.airTempC.getOrNull(i))} °C" +
                    "   Water ${one(m?.seaTempC?.getOrNull(mi))} °C" +
                    "   Waves ${one(m?.waveHeightM?.getOrNull(mi))} m"
            )
            if (speed != null && vm.kites.isNotEmpty()) {
                Text("Your kites at ${kn(speed)} kn", style = MaterialTheme.typography.titleSmall)
                rankKites(vm.kites, vm.sessions, speed).forEach { k ->
                    Text("${k.kite.name}: ${k.label}" + (k.score?.let { " ($it/100)" } ?: ""))
                }
            }
        }
    }
}

@Composable
private fun TideCard(data: SpotConditions) {
    val m = data.marine ?: return
    val nowIdx = indexForEpoch(m.times, data.forecast.utcOffsetSec, System.currentTimeMillis())
    val events = tideEvents(m.seaLevelM).filter { it.index >= nowIdx }.take(6)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Tides (modelled)", style = MaterialTheme.typography.titleMedium)
            if (events.isEmpty()) {
                Text("No tide data for this location.")
            } else {
                events.forEach { e ->
                    Text("${if (e.high) "High" else "Low "}  ${timeLabelAt(m.times, e.index)}   ${"%+.2f".format(e.heightM)} m")
                }
                Text(
                    "Heights are relative to mean sea level, from an 8 km ocean model. Timing and height can be " +
                        "well off in bays, inlets and estuaries. Use official tide tables where it matters.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ForecastTable(spot: Spot, data: SpotConditions) {
    val f = data.forecast
    val start = indexForEpoch(f.times, f.utcOffsetSec, System.currentTimeMillis()).coerceAtLeast(0)
    // Daylight-ish hours only, from now on.
    val rows = (start until f.times.size).filter { hourOf(f.times[it]) in 6..21 }
    val cell = 76.dp
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text("Wind by model: speed/gust kn", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                var lastDay = ""
                rows.forEach { i ->
                    val day = dayLabel(f.times[i])
                    if (day != lastDay) {
                        lastDay = day
                        Row(Modifier.padding(top = 10.dp, bottom = 2.dp)) {
                            Text(day, Modifier.width(52.dp + cell), fontWeight = FontWeight.Bold, maxLines = 1)
                            f.models.drop(1).forEach {
                                Text(it.model.label, Modifier.width(cell), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("%02d:00".format(hourOf(f.times[i])), Modifier.width(52.dp))
                        f.models.forEach { m ->
                            val s = m.speedKn.getOrNull(i)
                            val d = m.dirDeg.getOrNull(i)
                            val offshore = d != null && spot.seaBearing != null && shoreRating(d, spot.seaBearing).caution
                            Text(
                                if (s == null) "–" else "${kn(s)}/${kn(m.gustKn.getOrNull(i))} ${d?.let(::windArrow) ?: ""}" +
                                    if (offshore) "!" else "",
                                Modifier.width(cell).padding(1.dp).background(Color(windColor(s))).padding(vertical = 4.dp),
                                textAlign = TextAlign.Center,
                                color = Color.Black,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Text(
                "First column is Open-Meteo's best-match blend. Arrows show where the wind blows to. " +
                    "\"!\" marks offshore or cross-offshore wind.",
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun EditSpotDialog(vm: MainViewModel, spot: Spot, onClose: () -> Unit, onDeleted: () -> Unit) {
    var name by remember { mutableStateOf(spot.name) }
    var lat by remember { mutableStateOf(spot.lat.toString()) }
    var lon by remember { mutableStateOf(spot.lon.toString()) }
    var bearing by remember { mutableStateOf(spot.seaBearing) }
    var notes by remember { mutableStateOf(spot.notes) }
    var menu by remember { mutableStateOf(false) }
    val latV = lat.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val lonV = lon.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit spot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        lat, { lat = it }, label = { Text("Latitude") }, singleLine = true, isError = latV == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        lon, { lon = it }, label = { Text("Longitude") }, singleLine = true, isError = lonV == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), modifier = Modifier.weight(1f),
                    )
                }
                OutlinedButton(onClick = { menu = true }) {
                    Text("Beach faces: " + (bearing?.let { compass(it.toDouble()) } ?: "not set"))
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Not set") }, { bearing = null; menu = false })
                    compassNames.forEach { n ->
                        DropdownMenuItem({ Text(n) }, { bearing = compassToDeg(n); menu = false })
                    }
                }
                Text("The direction you look when facing out to sea from the beach.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (hazards, rules, tide)") })
                if (vm.isUserEdited(spot.id)) {
                    TextButton(onClick = { vm.deleteSpot(spot.id); onDeleted() }) {
                        Text(if (spot.id.startsWith("user-")) "Delete spot" else "Discard my edits", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && latV != null && lonV != null,
                onClick = {
                    val moved = latV != spot.lat || lonV != spot.lon
                    vm.saveSpot(
                        spot.copy(
                            name = name.trim(), lat = latV!!, lon = lonV!!, seaBearing = bearing, notes = notes.trim(),
                            // Only a corrected position clears the "approximate" flag.
                            approx = spot.approx && !moved,
                        )
                    )
                    onClose()
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
