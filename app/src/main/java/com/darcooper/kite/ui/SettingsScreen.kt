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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import com.darcooper.kite.data.Net
import com.darcooper.kite.domain.CLOCK_FMT
import com.darcooper.kite.domain.ON_NOW_MAX_KM
import com.darcooper.kite.domain.ON_NOW_MIN_LIGHT_SEC
import com.darcooper.kite.domain.SPEED_UNITS
import com.darcooper.kite.work.Alerts
import com.darcooper.kite.work.Backups
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

private fun openNotificationSettings(ctx: android.content.Context) {
    runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }
}

const val ON_NOW_SWITCH_TAG = "onNowSwitch"
const val ALERTS_SWITCH_TAG = "alertsSwitch"

/** Units, alerts and backup. */
@Composable
fun SettingsScreen(
    vm: MainViewModel,
    checkWindows: suspend (android.content.Context) -> List<com.darcooper.kite.work.SpotWindow> = { Alerts.check(it, notify = false) },
    checkOnNow: suspend (android.content.Context) -> List<com.darcooper.kite.domain.NowVerdict> = { Alerts.checkNow(it, notify = false) },
) {
    val ctx = LocalContext.current
    val s = vm.settings
    val alerts = vm.alertsJob
    // Turning the phone also takes the page down, but that is not leaving it.
    DisposableEffect(Unit) {
        onDispose { if ((ctx as? android.app.Activity)?.isChangingConfigurations != true) { vm.alertsJob.left(); vm.backupJob.left() } }
    }

    // Which of the two alert switches is waiting for Android's answer about notifications.
    var askedForNow by rememberSaveable { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.updateSettings(if (askedForNow) vm.settings.copy(onNowOn = true) else vm.settings.copy(alertsOn = true))
        else {
            alerts.message = "Notifications are blocked for this app. Allow them in Android's settings."
            // Refused for good: Android no longer asks, so its settings page is the only way left.
            if (Build.VERSION.SDK_INT >= 33 && (ctx as? android.app.Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false) openNotificationSettings(ctx)
        }
    }
    /** Turns an alert switch on or off; turning one on asks Android for leave to notify first when that is still needed. */
    fun setAlert(forNow: Boolean, on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= 33 && !Alerts.canNotify(ctx)) {
            askedForNow = forNow
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else vm.updateSettings(if (forNow) vm.settings.copy(onNowOn = on) else vm.settings.copy(alertsOn = on))
    }
    val openSpots = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val files = ctx.applicationContext.contentResolver
        if (uri != null) vm.readSpots { files.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        // The offer at the top of every tab leads here. Settled once per visit, so that an update found by hand does not make the card jump away.
        val updateFirst = rememberSaveable { vm.update != null }
        if (updateFirst) UpdateCard(vm)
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
                if (range.learned) "Using ${range.lowKn.roundToInt()} to ${range.highKn.roundToInt()} kn, learned from your sessions. A limit that no session has felt yet stays where the slider puts it. A spot with ${com.darcooper.kite.domain.MIN_FIT_SESSIONS} sessions on a kite goes by what worked there."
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
            val small = MaterialTheme.typography.bodySmall
            val dim = MaterialTheme.colorScheme.onSurfaceVariant
            SwitchRow("Tell me when a favourite is rideable", "About every 3 hours, looks for a window in the forecast of your starred spots, up to 48 hours ahead.",
                s.alertsOn, Modifier.testTag(ALERTS_SWITCH_TAG)) { setAlert(forNow = false, on = it) }
            SwitchRow("Tell me when it is on now", "Every ${Alerts.NOW_EVERY_MIN} minutes in daylight, reads the weather stations within ${ON_NOW_MAX_KM.roundToInt()} km of your starred spots.",
                s.onNowOn, Modifier.testTag(ON_NOW_SWITCH_TAG)) { setAlert(forNow = true, on = it) }
            // Looked at again each minute and on every return: it can be changed in Android's settings, and a restored backup brings the switches but not the permission.
            val blocked = remember(vm.nowMs, s.alertsOn, s.onNowOn, alerts.message) { (s.alertsOn || s.onNowOn) && !Alerts.canNotify(ctx) }
            if (blocked) Banner("Android blocks notifications from Kite, so no alert can appear.", action = "Allow", onAction = {
                if (Build.VERSION.SDK_INT >= 33) { askedForNow = s.onNowOn; askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) } else openNotificationSettings(ctx)
            })
            // The button can stand at the foot of the screen: what a tap brings is then moved into view, once.
            val seen = remember { BringIntoViewRequester() }
            var show by remember { mutableStateOf(false) }
            LaunchedEffect(show, alerts.busy, alerts.message) { if (show) { seen.bringIntoView(); if (!alerts.busy) show = false } }
            OutlinedButton(enabled = !alerts.busy, onClick = {
                show = true
                val app = ctx.applicationContext
                if (vm.favourites.isEmpty()) alerts.message = "Star at least one spot first."
                else vm.work(alerts) {
                    val words = checkWords(runCatching { checkWindows(app) }, runCatching { checkOnNow(app) })
                    // The answer stays on the page, so it says when it was.
                    alerts.message = "Checked at ${java.time.Instant.ofEpochMilli(vm.nowMs).atZone(java.time.ZoneId.systemDefault()).format(CLOCK_FMT)}.\n$words"
                }
            }) { Text("Check now") }
            if (alerts.busy) Banner("Checking…", Modifier.bringIntoViewRequester(seen)) else alerts.message?.let { Banner(it, Modifier.bringIntoViewRequester(seen)) }
            Text("Both want wind in your range from a direction that works, daylight, no thunderstorm forecast and the tide above the spot's limit. One alert per spot per day.", style = small, color = dim)
            Text("Android may delay background checks to save battery, so an alert can come late or not at all. A station is not the beach: the wind there can differ, " +
                "and less so once five of your sessions at the spot have been set against the same station. " +
                "Reading stations uses mobile data all day: in Australia every check downloads the Bureau's latest readings for the whole state.", style = small, color = dim)
        }

        if (!updateFirst) UpdateCard(vm)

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

        BackupCard(vm)
        Spacer(Modifier.height(16.dp))
    }

    vm.foundSpots?.let { (summary, fresh) ->
        AlertDialog(
            onDismissRequest = { vm.foundSpots = null },
            title = { Text(if (fresh.isNotEmpty()) "Add ${counted(fresh.size, "spot")}?" else "Nothing new") },
            text = { Text(summary + (if (fresh.isNotEmpty()) "\n\nOnly import data you are allowed to use. Each spot is marked approximate: check the pin and set the beach direction before relying on it." else "")) },
            confirmButton = {
                TextButton(enabled = fresh.isNotEmpty(), onClick = {
                    // Taken before it is used: a second tap can come before the screen has drawn itself again.
                    if (vm.foundSpots != null) { vm.foundSpots = null; vm.importStatus = "Imported ${counted(vm.importPoints(fresh, "a file"), "spot")}." }
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { vm.foundSpots = null }) { Text("Cancel") } },
        )
    }
}

/** What is on this phone, the backup that keeps itself up to date, and the way back. */
@Composable
fun BackupCard(vm: MainViewModel) {
    val ctx = LocalContext.current
    val job = vm.backupJob
    val app = ctx.applicationContext

    // The file can be in a cloud drive and slow to answer, so nothing here runs on the screen's own thread.
    fun work(what: suspend () -> Unit) = vm.work(job) { try { what() } finally { vm.readBackupPlace() } }
    fun keepIn(uri: android.net.Uri) = work { Backups.choose(app, uri)?.let { vm.foundBackup = it to uri } }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) keepIn(uri) }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) work {
            val csv = vm.sessionsCsvText()
            withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(csv.toByteArray()) } }
            job.message = "Sessions exported."
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work { vm.foundBackup = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } } to null }
    }

    SectionCard("Backup") {
        val small = MaterialTheme.typography.bodySmall
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        Text("${counted(vm.sessions.size, "session")}, ${counted(vm.kites.size, "kite")}, ${vm.userSpots.size} of your own or edited spots.", style = small, color = dim)
        val at = vm.backupPlace
        if (at == null) {
            Text("They live only on this phone. Choose a place once, for example Google Drive, and Kite keeps a backup there up to date by itself.", style = small, color = dim)
            Button(onClick = { choose.launch("kite-backup.json") }, enabled = !job.busy, modifier = Modifier.fillMaxWidth()) { Text("Choose where to keep a backup") }
        } else {
            Text("Kept up to date in ${at.name}.", fontWeight = FontWeight.SemiBold)
            at.error?.let { Text(it, style = small, color = MaterialTheme.colorScheme.error) }
            if (at.savedAtMs > 0) Text("Last saved ${fmtAge(vm.nowMs - at.savedAtMs)}. Kite saves after a change, when you leave the app.", style = small, color = dim)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { work { Backups.save(app, force = true) } }, enabled = !job.busy, modifier = Modifier.weight(1f)) { Text("Save now") }
                OutlinedButton(onClick = { Backups.stop(ctx); vm.readBackupPlace(); job.message = "Stopped. The file stays where it is." }, enabled = !job.busy, modifier = Modifier.weight(1f)) { Text("Stop") }
            }
        }
        if (job.busy) Text("One moment…", style = small, color = dim)
        job.message?.let { Text(it, style = small, color = MaterialTheme.colorScheme.tertiary) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openBackup.launch(arrayOf("application/json", "text/plain", "*/*")) }, enabled = !job.busy, modifier = Modifier.weight(1f)) { Text("Restore") }
            OutlinedButton(onClick = { saveCsv.launch("kite-sessions-${LocalDate.now()}.csv") }, enabled = !job.busy, modifier = Modifier.weight(1f)) { Text("Export CSV") }
        }
        Text("Android's own backup, if it is switched on in the phone's settings, includes them too.", style = small, color = dim)
    }

    vm.foundBackup?.let { (text, place) ->
        AlertDialog(
            onDismissRequest = { vm.foundBackup = null },
            title = { Text("Restore this backup?") },
            text = {
                Text((if (place != null) "The file you chose already holds a backup with things that are not on this phone. Kite does not write over it until they are restored.\n\n" else "") +
                    "Its sessions, kites and spots are merged into what is here. Items that exist in both are replaced by the backup's copy. Nothing else is deleted.")
            },
            confirmButton = {
                TextButton(onClick = {
                    if (vm.foundBackup != null) {
                        vm.foundBackup = null
                        val came = vm.importBackup(text)
                        if (place != null) keepIn(place)
                        job.message = came
                    }
                }) { Text(if (place != null) "Restore and keep" else "Restore") }
            },
            dismissButton = { TextButton(onClick = { vm.foundBackup = null }) { Text("Cancel") } },
        )
    }
}

/** Shows [MainViewModel.notice] until it is closed. */
@Composable
fun NoticeDialog(vm: MainViewModel) {
    vm.notice?.let {
        AlertDialog(onDismissRequest = vm::closeNotice, title = { Text("Your data") }, text = { Text(it) }, confirmButton = { TextButton(onClick = vm::closeNotice) { Text("OK") } })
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

/** What "Check now" found, in words: the forecast windows first, then what the stations say right now. */
fun checkWords(windows: Result<List<com.darcooper.kite.work.SpotWindow>>, now: Result<List<com.darcooper.kite.domain.NowVerdict>>): String {
    fun why(e: Throwable) = Net.words(e)
    val ahead = windows.fold(
        { found ->
            if (found.isEmpty()) "No rideable window at your starred spots in the next 48 hours."
            else found.take(4).joinToString("\n") { "${it.spot.name}: ${it.whenText}, ${it.lineText(Units.speed)}" }
        },
        { "The forecast could not be checked: ${why(it)}" },
    )
    val current = now.fold(
        { found -> found.joinToString("\n") { "${it.spot.name}: ${it.line}" } },
        { "Not checked: ${why(it)}" },
    )
    return if (current.isEmpty()) ahead else "$ahead\n\nRight now, by the nearest station:\n$current"
}
