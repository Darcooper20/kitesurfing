package com.darcooper.kite.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darcooper.kite.domain.SPEED_UNITS
import com.darcooper.kite.work.Alerts
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

/** Units, alerts and backup. */
@Composable
fun SettingsScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = vm.settings
    var message by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<String?>(null) }

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.updateSettings(vm.settings.copy(alertsOn = true))
        else message = "Notifications are blocked for this app, so alerts stay off. Allow them in Android settings."
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) message = runCatching {
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(vm.backupJson().toByteArray()) }
            "Backup saved."
        }.getOrElse { "Could not save the backup: ${it.message}" }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) message = runCatching {
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(vm.sessionsCsvText().toByteArray()) }
            "Sessions exported."
        }.getOrElse { "Could not export: ${it.message}" }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
            .onSuccess { pendingImport = it }
            .onFailure { message = "Could not read that file: ${it.message}" }
    }

    var pendingSpots by remember { mutableStateOf<Triple<String, Int, List<com.darcooper.kite.data.ImportedPoint>>?>(null) }
    val openSpots = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            val (r, fresh) = vm.previewImport(text)
            vm.importStatus = null
            pendingSpots = Triple("${r.format}: ${r.points.size} kite places" +
                (if (r.skippedOtherSports > 0) " (${r.skippedOtherSports} for other sports left out)" else "") +
                ", ${r.points.size - fresh.size} already on your map.", fresh.size, fresh)
        }.onFailure { vm.importStatus = it.message ?: "Could not read that file." }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        SectionCard("Units") {
            Text("Wind", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SPEED_UNITS.forEach { u -> FilterChip(s.speedUnit == u, { vm.updateSettings(s.copy(speedUnit = u)) }, { Text(u) }) }
            }
            Text("Temperature", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("C", "F").forEach { u -> FilterChip(s.tempUnit == u, { vm.updateSettings(s.copy(tempUnit = u)) }, { Text("°$u") }) }
            }
            Text("Forecasts and readings follow these. Session logging, kite ranges and the map colour key stay in knots.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard("Rideable wind") {
            val range = vm.rideRange
            Text(
                if (range.learned) "Using ${range.lowKn.roundToInt()} to ${range.highKn.roundToInt()} kn, learned from your kites. The slider below applies only until kites have ranges."
                else "No kite has a fitted range yet (that takes ${com.darcooper.kite.domain.MIN_FIT_SESSIONS} sessions across 3 kn or more of wind), so ranking and alerts use this range, widened to any wind a logged session has shown to work.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("${s.minKn} to ${s.maxKn} kn", fontWeight = FontWeight.SemiBold)
            RangeSlider(
                s.minKn.toFloat()..s.maxKn.toFloat(),
                { r -> vm.updateSettings(s.copy(minKn = r.start.roundToInt(), maxKn = maxOf(r.endInclusive.roundToInt(), r.start.roundToInt() + 2))) },
                valueRange = 6f..45f,
            )
            Text("Shortest window worth going for: ${s.minHours} h", fontWeight = FontWeight.SemiBold)
            Slider(s.minHours.toFloat(), { vm.updateSettings(s.copy(minHours = it.roundToInt())) }, valueRange = 1f..5f, steps = 3)
            Text("Rank spots within ${s.rankRadiusKm} km", fontWeight = FontWeight.SemiBold)
            Slider(s.rankRadiusKm.toFloat(), { vm.updateSettings(s.copy(rankRadiusKm = (it / 10).roundToInt() * 10)) }, valueRange = 20f..500f)
        }

        SectionCard("Alerts") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tell me when a favourite is rideable", fontWeight = FontWeight.SemiBold)
                    Text("Checks starred spots about every 3 hours for a window in the next 48 hours: wind in range, daylight, " +
                        "no thunderstorm, not blowing out to sea. One alert per spot per day.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(s.alertsOn, { on ->
                    if (on && Build.VERSION.SDK_INT >= 33 && !Alerts.canNotify(ctx)) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else vm.updateSettings(s.copy(alertsOn = on))
                })
            }
            OutlinedButton(onClick = {
                message = "Checking…"
                scope.launch {
                    message = runCatching { Alerts.check(ctx, notify = false) }.fold(
                        { found ->
                            if (vm.favourites.isEmpty()) "Star at least one spot first."
                            else if (found.isEmpty()) "No rideable window at your starred spots in the next 48 hours."
                            else found.take(4).joinToString("\n") { "${it.spot.name}: ${it.whenText}, ${it.windText}" }
                        },
                        { "Check failed: ${it.message ?: it.javaClass.simpleName}" },
                    )
                }
            }) { Text("Check now") }
            Text("Android decides when background checks run and may delay them to save battery, so an alert can arrive late or not at all. " +
                "It is a forecast, not a measurement. The home screen widget (long-press the home screen, Widgets, Kite) refreshes on the same check.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        UpdateCard(vm)

        SectionCard("More spots") {
            Text("Three ways to add spots beyond the built-in list. Imported spots are marked approximate until you check them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { vm.loadOsmRegions() }, enabled = !vm.regionsLoading, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.regionsLoading) "Loading…" else "Get OpenStreetMap spots for my regions")
            }
            OutlinedButton(onClick = { openSpots.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Import spots from a file") }
            Text("Files: GPX, KML, GeoJSON, or CSV with name, lat and lon columns. From any map app you can also Share a place to Kite to add it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            vm.importStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
        }

        SectionCard("Backup") {
            Text("${vm.sessions.size} sessions, ${vm.kites.size} kites, ${vm.userSpots.size} of your own or edited spots.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { saveBackup.launch("kite-backup-${LocalDate.now()}.json") }, modifier = Modifier.weight(1f)) { Text("Save backup") }
                OutlinedButton(onClick = { openBackup.launch(arrayOf("application/json", "text/plain", "*/*")) }, modifier = Modifier.weight(1f)) { Text("Restore") }
            }
            OutlinedButton(onClick = { saveCsv.launch("kite-sessions-${LocalDate.now()}.csv") }, modifier = Modifier.fillMaxWidth()) { Text("Export sessions as CSV") }
            Text("Everything lives only on this phone. Save a backup to Drive or email it to yourself before changing phones or uninstalling.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        message?.let { Banner(it) }
        Spacer(Modifier.height(16.dp))
    }

    pendingSpots?.let { (summary, n, fresh) ->
        AlertDialog(
            onDismissRequest = { pendingSpots = null },
            title = { Text(if (n > 0) "Add $n spots?" else "Nothing new") },
            text = { Text(summary + (if (n > 0) "\n\nOnly import data you are allowed to use. Each spot is marked approximate: check the pin and set the beach direction before relying on it." else "")) },
            confirmButton = {
                TextButton(enabled = n > 0, onClick = { vm.importStatus = "Imported ${vm.importPoints(fresh, "a file")} spots."; pendingSpots = null }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { pendingSpots = null }) { Text("Cancel") } },
        )
    }

    pendingImport?.let { text ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Restore this backup?") },
            text = { Text("Its sessions, kites and spots are merged into what is here. Items that exist in both are replaced by the backup's copy. Nothing else is deleted.") },
            confirmButton = { TextButton(onClick = { message = vm.importBackup(text); pendingImport = null }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }
}

/** Version, update check and the one-tap update. */
@Composable
fun UpdateCard(vm: MainViewModel) {
    val ctx = LocalContext.current
    val installed = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    SectionCard("App update") {
        val u = vm.update
        if (u != null) {
            Text("Version ${u.versionName} is available. You have $installed.", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            if (u.notes.isNotBlank()) Text(u.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { vm.installUpdate(ctx) }, enabled = !vm.updateBusy, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.updateBusy) "Downloading…" else "Update now" + (if (u.sizeBytes > 0) " (${u.sizeBytes / 1_000_000} MB)" else ""))
            }
        } else {
            Text("Version $installed", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { vm.checkForUpdate(ctx, manual = true) }, modifier = Modifier.fillMaxWidth()) { Text("Check for updates") }
        }
        vm.updateStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
        Text("Kite checks when it opens. Android asks you to confirm each update, and the first time asks you to allow installs from Kite. Your spots and sessions are kept.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
