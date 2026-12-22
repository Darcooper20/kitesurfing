package com.darcooper.kite.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Kite
import com.darcooper.kite.domain.KiteRange
import com.darcooper.kite.domain.KiteSuitability
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.windColor
import kotlin.math.roundToInt

@Composable
fun KitesScreen(vm: MainViewModel) {
    var wind by rememberSaveable { mutableFloatStateOf(20f) }
    var board by rememberSaveable { mutableStateOf<String?>(null) }
    val boardsUsed = vm.sessions.map { it.board }.filter { it.isNotBlank() }.distinct()
    var spotId by rememberSaveable { mutableStateOf<String?>(null) }
    // Spots with sessions, busiest first, named as they are now (or as logged if since deleted).
    val spotsUsed = vm.sessions.filter { it.spotId != null }.groupBy { it.spotId!! }.entries.sortedByDescending { it.value.size }
        .map { (id, ss) -> Triple(id, vm.spots.firstOrNull { it.id == id }?.name ?: ss.first().spotName.ifBlank { "Spot" }, ss.size) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        if (vm.kites.isEmpty()) {
            Text("Your quiver", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("Add the kites you own. As you log sessions, each one gets a wind range learned from how it actually felt.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            SectionCard(null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("Which kite at ", style = MaterialTheme.typography.titleMedium)
                    Text("${wind.roundToInt()}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                        color = Color(windColor(wind.toDouble())))
                    Text(" kn?", style = MaterialTheme.typography.titleMedium)
                }
                Slider(wind, { wind = it }, valueRange = 8f..45f)
            }
            // Best match for the chosen wind first.
            if (boardsUsed.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(board == null, { board = null }, { Text("All boards") })
                    boardsUsed.forEach { b -> FilterChip(board == b, { board = b }, { Text(b) }) }
                }
            }
            if (spotsUsed.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(spotId == null, { spotId = null }, { Text("All spots") })
                    spotsUsed.forEach { (id, name, n) -> FilterChip(spotId == id, { spotId = id }, { Text("$name ($n)") }) }
                }
            }
            rankKites(vm.kites, vm.sessions, wind.roundToInt().toDouble(), board, spotId).forEach { KiteCard(vm, it, wind, board, spotId) }
        }
        AddKite(vm)
        Text(
            "Bars show the usable range, the black tick is the ideal wind, and each dot is a logged session " +
                "(blue underpowered, green ideal, red overpowered). With 3 or more sessions spread over at least 3 kn " +
                "a line is fitted; before that the range is just the span of sessions that felt fine. The ± figure is " +
                "the statistical error on the ideal wind and shrinks as sessions agree. Pick a spot to see a kite's range " +
                "from sessions there alone, once it has 3; spot pages and ride suggestions use that range automatically. Ranges are always in knots. It will shift " +
                "as you log more, and it is only as accurate as the wind numbers you record.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun KiteCard(vm: MainViewModel, k: KiteSuitability, wind: Float, board: String? = null, spotId: String? = null) {
    val r = k.range
    val all = vm.sessions.filter { it.kiteId == k.kite.id }
    val onBoard = board?.let { b -> all.filter { it.board == b } }
    // The same sessions the range was learned from, so the dots match the bar.
    val mine = com.darcooper.kite.domain.rangeSessions(k.kite.id, vm.sessions, board, spotId).first
    val here = spotId?.let { id -> all.count { it.spotId == id } }
    var editing by rememberSaveable(k.kite.id) { mutableStateOf(false) }
    if (editing) EditKiteDialog(vm, k.kite) { editing = false }
    SectionCard(null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(k.kite.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (k.predictedPower != null) {
                Pill(k.label, powerColor(k.predictedPower.roundToInt().coerceIn(-2, 2)), Color.Black)
            }
            IconButton(onClick = { editing = true }) {
                Icon(Icons.Filled.Edit, "Edit ${k.kite.name}", tint = MaterialTheme.colorScheme.outline)
            }
        }
        RangeBar(r, mine, markerKn = wind)
        Text(
            when (r.method) {
                KiteRange.Method.INSUFFICIENT ->
                    if (r.sessions == 0) "No sessions yet. Log one to start learning this kite."
                    else "${r.sessions} session(s) logged, none felt usable yet."
                KiteRange.Method.FIT ->
                    "Usable ${r.lowKn!!.roundToInt()} to ${r.highKn!!.roundToInt()} kn · ideal ${r.sweetKn!!.roundToInt()}" +
                        (r.plusMinusKn?.let { " ± ${"%.1f".format(it)}" } ?: "") + " kn · ${r.sessions} sessions · ${r.confidence.lowercase()} confidence"
                KiteRange.Method.OBSERVED ->
                    "About ${r.lowKn!!.roundToInt()} to ${r.highKn!!.roundToInt()} kn · rough, from ${r.sessions} session(s)"
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (spotId != null && here != null) {
            Text(
                if (r.atSpot) "From this kite's $here sessions at this spot only."
                else "Only $here session(s) with this kite at this spot, so this uses every spot. It needs 3.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        if (board != null && onBoard != null && onBoard.size < 3) {
            Text("Only ${onBoard.size} session(s) on a ${board.lowercase()}, so this uses all boards.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        val discounted = mine.count { it.gusty || it.windSource == "model" }
        if (discounted > 0) {
            Text("$discounted session(s) count for less: gusty wind or wind copied from the forecast.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Corrects a kite's size or name. It keeps its id, and with it the sessions its range is learned from. Deleting it is here too. */
@Composable
private fun EditKiteDialog(vm: MainViewModel, kite: Kite, onClose: () -> Unit) {
    // Names are made as "9 m Rebel", the size and then the name. One that is not is shown and kept as it is.
    val label = kiteLabel(kite.sizeM2)
    val made = kite.name == label || kite.name.startsWith("$label ")
    var size by rememberSaveable { mutableStateOf(label.removeSuffix(" m")) }
    var name by rememberSaveable { mutableStateOf(if (made) kite.name.removePrefix(label).trim() else kite.name) }
    var sure by rememberSaveable { mutableStateOf(false) }
    val v = kiteSize(size)
    AlertDialog(
        onDismissRequest = onClose, properties = FORM_DIALOG,
        title = { Text("Edit kite") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KiteFields(size, { size = it }, name, { name = it })
                // There is no way back, so one tap is not enough.
                TextButton(onClick = { if (sure) { vm.deleteKite(kite.id); onClose() } else sure = true }) {
                    Text(if (sure) "Tap again to delete this kite" else "Delete kite", color = MaterialTheme.colorScheme.error)
                }
                if (sure) Text(
                    when (val n = vm.sessions.count { it.kiteId == kite.id }) {
                        0 -> "It has no sessions."
                        1 -> "Its session stays in the list, but what the app learned from it goes. Adding the kite again does not bring it back."
                        else -> "Its $n sessions stay in the list, but the wind range learned from them goes. Adding the kite again does not bring it back."
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = v != null, onClick = {
                val named = if (made) "${kiteLabel(v!!)} ${name.trim()}".trim() else name.trim().ifBlank { kiteLabel(v!!) }
                vm.putKite(kite.copy(name = named, sizeM2 = v!!)); onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun KiteFields(size: String, onSize: (String) -> Unit, name: String, onName: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            size, onSize, label = { Text("m²") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(name, onName, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.weight(2f))
    }
}

@Composable
private fun AddKite(vm: MainViewModel) {
    var size by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    val v = kiteSize(size)
    SectionCard("Add a kite") {
        KiteFields(size, { size = it }, name, { name = it })
        Button(
            enabled = v != null,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val label = kiteLabel(v!!)
                vm.addKite(if (name.isBlank()) label else "$label ${name.trim()}", v)
                size = ""; name = ""
            },
        ) { Text("Add kite") }
    }
}
