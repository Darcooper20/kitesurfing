package com.darcooper.kite.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.epochForLocalHour
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.localHourOf
import com.darcooper.kite.domain.powerChoices
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToInt

private val WHEN_FMT = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm")

@Composable
fun SessionsScreen(vm: MainViewModel, onLog: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (vm.sessions.isEmpty()) {
            Text(
                "No sessions yet. Log one after each ride with the kite you used, the wind, and how it felt. " +
                    "The Kites tab then learns your real wind range for each kite.",
                Modifier.padding(24.dp),
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Spacer(Modifier.height(4.dp)) }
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
private fun SessionRow(vm: MainViewModel, s: Session) {
    val kite = vm.kites.firstOrNull { it.id == s.kiteId }?.name ?: "Deleted kite"
    val feel = powerChoices.firstOrNull { it.first == s.power }?.second ?: ""
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$kite: $feel", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${s.windKn.roundToInt()} kn" + (s.gustKn?.let { ", gusts ${it.roundToInt()}" } ?: "") +
                        (s.dirDeg?.let { " ${compass(it.toDouble())}" } ?: "") +
                        if (s.windSource == "model") " (forecast)" else ""
                )
                Text(
                    listOf(s.spotName, WHEN_FMT.format(Instant.ofEpochMilli(s.epochMs).atZone(ZoneId.systemDefault())))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (s.notes.isNotBlank()) Text(s.notes, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = { vm.deleteSession(s.id) }) { Icon(Icons.Filled.Delete, "Delete session") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogSessionScreen(vm: MainViewModel, spot: Spot?, onClose: () -> Unit) {
    // With a spot, times are in the spot's zone and wind can be prefilled from its forecast.
    LaunchedEffect(spot?.id) { spot?.let { vm.loadConditions(it) } }
    val forecast = (spot?.let { vm.conditions[it.id] } as? LoadState.Ready)?.data?.forecast
    val now = remember { System.currentTimeMillis() }
    val offsetSec = forecast?.utcOffsetSec ?: (TimeZone.getDefault().getOffset(now) / 1000)

    var spotName by remember { mutableStateOf(spot?.name ?: "") }
    var daysAgo by remember { mutableIntStateOf(0) }
    var hour by remember(offsetSec) { mutableIntStateOf(localHourOf(now, offsetSec)) }
    var kiteId by remember { mutableStateOf(vm.kites.singleOrNull()?.id) }
    var wind by remember { mutableStateOf("") }
    var gust by remember { mutableStateOf("") }
    var dir by remember { mutableStateOf<Int?>(null) }
    var power by remember { mutableStateOf<Int?>(null) }
    var notes by remember { mutableStateOf("") }
    // True while the wind fields still hold untouched forecast values.
    var fromModel by remember { mutableStateOf(false) }
    var userTyped by remember { mutableStateOf(false) }

    val epoch = epochForLocalHour(now, offsetSec, daysAgo, hour)

    // Prefill from the forecast for the chosen hour until the user types their own numbers.
    LaunchedEffect(forecast, epoch) {
        if (forecast == null || userTyped) return@LaunchedEffect
        val i = indexForEpoch(forecast.times, forecast.utcOffsetSec, epoch)
        val best = forecast.models.firstOrNull()
        val s = best?.speedKn?.getOrNull(i)
        if (i >= 0 && s != null) {
            wind = s.roundToInt().toString()
            gust = best.gustKn.getOrNull(i)?.roundToInt()?.toString() ?: ""
            dir = best.dirDeg.getOrNull(i)?.roundToInt()
            fromModel = true
        }
    }

    val windV = wind.toDoubleOrNull()?.takeIf { it in 1.0..80.0 }
    val gustV = gust.toDoubleOrNull()
    val canSave = kiteId != null && windV != null && power != null && epoch <= now + 3_600_000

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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                spotName, { spotName = it }, label = { Text("Spot") }, singleLine = true,
                readOnly = spot != null, modifier = Modifier.fillMaxWidth(),
            )

            Text("When", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Today", "Yesterday", "2 days ago").forEachIndexed { i, label ->
                    FilterChip(daysAgo == i, { daysAgo = i }, { Text(label) })
                }
            }
            Text("Around %02d:00".format(hour))
            Slider(hour.toFloat(), { hour = it.roundToInt() }, valueRange = 5f..21f, steps = 15)

            Text("Kite", style = MaterialTheme.typography.titleSmall)
            if (vm.kites.isEmpty()) {
                QuickAddKite(vm)
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.kites.forEach { k -> FilterChip(kiteId == k.id, { kiteId = k.id }, { Text(k.name) }) }
                }
            }

            Text("Wind", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    wind, { wind = it; userTyped = true; fromModel = false }, label = { Text("Average kn") },
                    singleLine = true, isError = wind.isNotEmpty() && windV == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    gust, { gust = it; userTyped = true; fromModel = false }, label = { Text("Gust kn") },
                    singleLine = true, isError = gust.isNotEmpty() && gustV == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                )
            }
            Text(
                when {
                    fromModel -> "Filled from the forecast for that hour" + (dir?.let { " (${compass(it.toDouble())})" } ?: "") +
                        ". Replace with what you measured if you can: learned ranges are only as good as these numbers."
                    spot == null -> "Enter the wind you measured or saw on a local station."
                    else -> "Enter the wind you measured, or wait for the forecast to load."
                },
                style = MaterialTheme.typography.bodySmall,
            )

            Text("How did the kite feel?", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                powerChoices.forEach { (v, label) -> FilterChip(power == v, { power = v }, { Text(label) }) }
            }

            OutlinedTextField(notes, { notes = it }, label = { Text("Notes (board, water state)") }, modifier = Modifier.fillMaxWidth())

            Button(
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    vm.addSession(
                        Session(
                            id = UUID.randomUUID().toString(),
                            epochMs = epoch,
                            spotId = spot?.id,
                            spotName = spotName.trim(),
                            kiteId = kiteId!!,
                            windKn = windV!!,
                            gustKn = gustV,
                            dirDeg = dir,
                            power = power!!,
                            notes = notes.trim(),
                            windSource = if (fromModel) "model" else "manual",
                        )
                    )
                    onClose()
                },
            ) { Text("Save session") }
            Spacer(Modifier.height(16.dp))
        }
    }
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
