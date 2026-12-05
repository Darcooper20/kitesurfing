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
import androidx.compose.material3.Card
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Kite
import com.darcooper.kite.domain.KiteRange
import com.darcooper.kite.domain.learnRange
import com.darcooper.kite.domain.rankKites
import kotlin.math.roundToInt

@Composable
fun KitesScreen(vm: MainViewModel) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        Text("Your kites", style = MaterialTheme.typography.titleLarge)
        if (vm.kites.isEmpty()) Text("Add the kites you own. Ranges appear as you log sessions.")
        vm.kites.forEach { KiteCard(vm, it) }
        AddKite(vm)
        if (vm.kites.isNotEmpty()) WhichKite(vm)
        Text(
            "How ranges are learned: with 3 or more sessions spread over at least 3 kn, a straight line is fitted " +
                "through wind against how the kite felt. \"Usable\" runs from underpowered to powered up. With fewer " +
                "sessions the range is simply the span of sessions that felt acceptable. Expect it to shift as you " +
                "log more, and to be wrong if the wind numbers are forecast guesses.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun KiteCard(vm: MainViewModel, kite: Kite) {
    val r = learnRange(kite.id, vm.sessions)
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(kite.name, style = MaterialTheme.typography.titleMedium)
                when (r.method) {
                    KiteRange.Method.INSUFFICIENT -> Text(
                        if (r.sessions == 0) "No sessions logged yet."
                        else "${r.sessions} session(s), none felt usable yet. Log more."
                    )
                    else -> {
                        Text("Usable ${r.lowKn!!.roundToInt()} to ${r.highKn!!.roundToInt()} kn, ideal about ${r.sweetKn!!.roundToInt()} kn")
                        Text(
                            if (r.method == KiteRange.Method.FIT) "Fitted from ${r.sessions} sessions"
                            else "Rough: span of ${r.sessions} session(s), not enough spread to fit yet",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            IconButton(onClick = { vm.deleteKite(kite.id) }) { Icon(Icons.Filled.Delete, "Delete kite") }
        }
    }
}

@Composable
private fun AddKite(vm: MainViewModel) {
    var size by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val v = size.toDoubleOrNull()?.takeIf { it in 1.0..25.0 }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add a kite", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    size, { size = it }, label = { Text("Size m²") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                )
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.weight(2f))
            }
            Button(
                enabled = v != null,
                onClick = {
                    val label = kiteLabel(v!!)
                    vm.addKite(if (name.isBlank()) label else "$label ${name.trim()}", v)
                    size = ""; name = ""
                },
            ) { Text("Add") }
        }
    }
}

@Composable
private fun WhichKite(vm: MainViewModel) {
    var wind by remember { mutableFloatStateOf(20f) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Which kite at ${wind.roundToInt()} kn?", style = MaterialTheme.typography.titleMedium)
            Slider(wind, { wind = it }, valueRange = 8f..45f)
            rankKites(vm.kites, vm.sessions, wind.roundToInt().toDouble()).forEachIndexed { i, k ->
                Text("${i + 1}. ${k.kite.name}: ${k.label}" + (k.score?.let { " ($it/100)" } ?: ""))
            }
        }
    }
}
