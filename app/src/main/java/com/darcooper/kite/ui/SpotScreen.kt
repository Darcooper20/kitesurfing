package com.darcooper.kite.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.domain.Agreement
import com.darcooper.kite.domain.agreement
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.compassNames
import com.darcooper.kite.domain.compassToDeg
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.shoreRating
import com.darcooper.kite.domain.windColor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotScreen(
    vm: MainViewModel, spot: Spot, onBack: () -> Unit, onLog: () -> Unit,
    onMove: () -> Unit = {}, onSetBearing: () -> Unit = {},
) {
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(spot.id, spot.lat, spot.lon) { vm.loadConditions(spot) }
    val state = vm.conditions[spot.id]
    val fav = spot.id in vm.favourites

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(spot.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(
                            vm.distanceTo(spot)?.let(::fmtKm),
                            when (spot.source) {
                                Spot.SOURCE_OSM -> "OpenStreetMap"
                                Spot.SOURCE_SEED -> "Starter spot"
                                else -> "My spot"
                            },
                        ).joinToString(" · ")
                        Text(sub, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { vm.toggleFavourite(spot.id) }) {
                        Icon(
                            if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, "Favourite",
                            tint = if (fav) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
            if (spot.approx) Banner("Approximate location, not surveyed.", action = "Move", onAction = onMove)
            if (spot.seaBearing == null) {
                Banner("Set which way the beach faces to get onshore and offshore warnings.", action = "Set", onAction = onSetBearing)
            }
            when (state) {
                null, LoadState.Loading -> Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text("  Loading forecast…")
                }
                is LoadState.Failed -> {
                    Banner("Could not load the forecast: ${state.message}", action = "Retry", onAction = { vm.loadConditions(spot, force = true) })
                }
                is LoadState.Ready -> {
                    Hero(vm, spot, state.data)
                    ModelChips(vm, state.data)
                    KiteSuggestions(vm, state.data)
                    Button(onClick = onLog, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text("  Log a session here")
                    }
                    val f = state.data.forecast
                    val main = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
                    val nowIdx = indexForEpoch(f.times, f.utcOffsetSec, System.currentTimeMillis())
                    if (main != null) {
                        SectionCard("14-day outlook", trailing = "${main.model.label} · daytime kn") {
                            OutlookStrip(dailyOutlook(f.times, main.speedKn, main.dirDeg, nowIdx))
                            Text("Typical daytime wind, with the strongest hour below. Past about 5 days treat it as a trend, not a plan.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    SectionCard("Forecast", trailing = "kn · swipe →") {
                        ForecastGrid(spot, state.data, vm.primaryModel)
                        Text("Hourly for 3 days, then every 3 hours. Empty cells are past that model's range.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (state.data.marine != null) {
                        SectionCard("Tide, next 48 h", trailing = "m above mean sea level") {
                            TideChart(state.data)
                            Text(
                                "From an 8 km ocean model. Timing and height can be well off inside bays and inlets. " +
                                    "Check official tide tables where it matters.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (spot.notes.isNotBlank()) SectionCard("Notes") { Text(spot.notes) }
            Text(
                "Weather and marine data: Open-Meteo.com (CC BY 4.0). Map: OpenFreeMap, © OpenStreetMap contributors. " +
                    "Forecasts are model output, not observations. Not for navigation.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (editing) {
        EditSpotDialog(vm, spot, onClose = { editing = false }, onDeleted = { editing = false; onBack() },
            onMove = { editing = false; onMove() }, onSetBearing = { editing = false; onSetBearing() })
    }
}

/** Headline conditions for the current hour from the chosen model. */
@Composable
private fun Hero(vm: MainViewModel, spot: Spot, data: SpotConditions) {
    val f = data.forecast
    val i = indexForEpoch(f.times, f.utcOffsetSec, System.currentTimeMillis())
    val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
    SectionCard(null) {
        if (i < 0 || model == null) {
            Text("No forecast for the current hour.")
            return@SectionCard
        }
        val speed = model.speedKn.getOrNull(i)
        val gust = model.gustKn.getOrNull(i)
        val dir = model.dirDeg.getOrNull(i)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("NOW · ${model.model.label.uppercase()}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(fmtKn(speed), fontSize = 64.sp, lineHeight = 64.sp, fontWeight = FontWeight.Bold, color = Color(windColor(speed)))
                    Text(" kn", Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Gusts ${fmtKn(gust)} kn" + (dir?.let { " · ${compass(it)} ${it.roundToInt()}°" } ?: ""),
                    style = MaterialTheme.typography.titleMedium)
                if (dir != null && spot.seaBearing != null) {
                    val r = shoreRating(dir, spot.seaBearing)
                    if (r.caution) {
                        Pill("${r.label} · blows out to sea", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                    } else {
                        Pill(r.label, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            CompassDial(dir, speed, spot.seaBearing)
        }
        val all = f.models.mapNotNull { it.speedKn.getOrNull(i) }
        agreement(all)?.let { a ->
            val (bg, fg) = when (a) {
                Agreement.GOOD -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                Agreement.FAIR -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                Agreement.POOR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(a.label, bg, fg)
                Text("${fmtKn(all.min())} to ${fmtKn(all.max())} kn across ${all.size} models",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val m = data.marine
        val mi = m?.let { indexForEpoch(it.times, f.utcOffsetSec, System.currentTimeMillis()) } ?: -1
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Air", fmtOne(f.airTempC.getOrNull(i)), "°C", Modifier.weight(1f))
            StatTile("Water", fmtOne(m?.seaTempC?.getOrNull(mi)), "°C", Modifier.weight(1f))
            StatTile("Waves", fmtOne(m?.waveHeightM?.getOrNull(mi)), "m", Modifier.weight(1f))
        }
    }
}

@Composable
private fun ModelChips(vm: MainViewModel, data: SpotConditions) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        data.forecast.models.forEach { m ->
            FilterChip(vm.primaryModel == m.model, { vm.primaryModel = m.model }, { Text(m.model.label) })
        }
    }
}

/** The quiver ranked for the current wind, from logged sessions. */
@Composable
private fun KiteSuggestions(vm: MainViewModel, data: SpotConditions) {
    val f = data.forecast
    val i = indexForEpoch(f.times, f.utcOffsetSec, System.currentTimeMillis())
    val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
    val speed = model?.speedKn?.getOrNull(i) ?: return
    if (vm.kites.isEmpty()) return
    SectionCard("Your kites at ${fmtKn(speed)} kn") {
        rankKites(vm.kites, vm.sessions, speed).forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(k.kite.name, Modifier.width(96.dp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ScoreBar(k.score, Modifier.weight(1f))
                Text(k.label, Modifier.width(112.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EditSpotDialog(
    vm: MainViewModel, spot: Spot, onClose: () -> Unit, onDeleted: () -> Unit, onMove: () -> Unit, onSetBearing: () -> Unit,
) {
    var name by remember { mutableStateOf(spot.name) }
    var bearing by remember { mutableStateOf(spot.seaBearing) }
    var notes by remember { mutableStateOf(spot.notes) }
    fun save() = vm.saveSpot(spot.copy(name = name.trim().ifBlank { spot.name }, seaBearing = bearing, notes = notes.trim()))

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit spot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Text("Location", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("%.4f, %.4f".format(spot.lat, spot.lon))
                        if (spot.approx) {
                            Text("Approximate", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                    // Keep any edits made so far, then hand over to the map.
                    OutlinedButton(onClick = { save(); onMove() }) { Text("Move on map") }
                }

                Text("Beach faces", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(bearing?.let { "${compass(it.toDouble())} · $it°" } ?: "Not set")
                        if (bearing != null) {
                            Text("Clear", Modifier.clickable { bearing = null }, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    OutlinedButton(onClick = { save(); onSetBearing() }) { Text("Set on map") }
                }

                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (hazards, rules, tide)") }, modifier = Modifier.fillMaxWidth())
                if (vm.isUserEdited(spot.id)) {
                    TextButton(onClick = { vm.deleteSpot(spot.id); onDeleted() }) {
                        Text(if (spot.id.startsWith("user-")) "Delete spot" else "Discard my edits", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { save(); onClose() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
