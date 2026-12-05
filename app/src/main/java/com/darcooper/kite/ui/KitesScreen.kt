package com.darcooper.kite.ui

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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
            rankKites(vm.kites, vm.sessions, wind.roundToInt().toDouble(), board).forEach { KiteCard(vm, it, wind, board) }
        }
        AddKite(vm)
        Text(
            "Bars show the usable range, the black tick is the ideal wind, and each dot is a logged session " +
                "(blue underpowered, green ideal, red overpowered). With 3 or more sessions spread over at least 3 kn " +
                "a line is fitted; before that the range is just the span of sessions that felt fine. The ± figure is " +
                "the statistical error on the ideal wind and shrinks as sessions agree. Ranges are always in knots. It will shift " +
                "as you log more, and it is only as accurate as the wind numbers you record.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun KiteCard(vm: MainViewModel, k: KiteSuitability, wind: Float, board: String? = null) {
    val r = k.range
    val all = vm.sessions.filter { it.kiteId == k.kite.id }
    // Mirrors learnRange: a board with too few sessions falls back to every session.
    val onBoard = board?.let { b -> all.filter { it.board == b } }
    val mine = onBoard?.takeIf { it.size >= 3 } ?: all
    SectionCard(null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(k.kite.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (k.predictedPower != null) {
                Pill(k.label, powerColor(k.predictedPower.roundToInt().coerceIn(-2, 2)), Color.Black)
            }
            IconButton(onClick = { vm.deleteKite(k.kite.id) }) {
                Icon(Icons.Filled.Delete, "Delete kite", tint = MaterialTheme.colorScheme.outline)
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

@Composable
private fun AddKite(vm: MainViewModel) {
    var size by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val v = size.toDoubleOrNull()?.takeIf { it in 1.0..25.0 }
    SectionCard("Add a kite") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                size, { size = it }, label = { Text("m²") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
            )
            OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.weight(2f))
        }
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
