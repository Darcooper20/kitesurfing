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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Close
import com.darcooper.kite.domain.ForecastKind
import com.darcooper.kite.domain.directionMarks
import com.darcooper.kite.domain.forecastLine
import com.darcooper.kite.domain.hourEpochs
import com.darcooper.kite.domain.lineSummary
import com.darcooper.kite.domain.nightSpans
import com.darcooper.kite.domain.readoutAt
import com.darcooper.kite.domain.readoutWords
import com.darcooper.kite.domain.summaryWords
import com.darcooper.kite.domain.Agreement
import com.darcooper.kite.domain.agreement
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.compassNames
import com.darcooper.kite.domain.compassToDeg
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.STORM_CLEAR_H
import com.darcooper.kite.domain.aheadWords
import com.darcooper.kite.domain.clockChange
import com.darcooper.kite.domain.dayLabel
import com.darcooper.kite.domain.hoursKnown
import com.darcooper.kite.domain.RideAnswer
import com.darcooper.kite.domain.RideState
import com.darcooper.kite.domain.rideAnswer
import com.darcooper.kite.domain.stormAhead
import com.darcooper.kite.domain.rideWindows
import com.darcooper.kite.domain.wetsuitFor
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.ALL_SECTORS
import com.darcooper.kite.domain.MIN_FIT_SESSIONS
import com.darcooper.kite.domain.dirNote
import com.darcooper.kite.domain.firstHour
import com.darcooper.kite.domain.kiteFor
import com.darcooper.kite.domain.directionKnown
import com.darcooper.kite.domain.maskFromBeach
import com.darcooper.kite.domain.maskText
import com.darcooper.kite.domain.riddenSectors
import com.darcooper.kite.domain.riddenText
import com.darcooper.kite.domain.riddenTide
import com.darcooper.kite.domain.riddenTideText
import com.darcooper.kite.domain.tideReachM
import com.darcooper.kite.domain.stationSource
import com.darcooper.kite.domain.windColor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotScreen(
    vm: MainViewModel, spot: Spot, onBack: () -> Unit, onLog: () -> Unit, onStart: () -> Unit = {},
    onMove: () -> Unit = {}, onSetBearing: () -> Unit = {},
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(spot.id, spot.lat, spot.lon) { vm.openPast(spot) }
    LaunchedEffect(spot.id, spot.lat, spot.lon, vm.refreshKey) {
        vm.loadConditions(spot)
        vm.loadObservations(spot)
        vm.loadTides(spot)
    }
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
                    IconButton(onClick = { vm.tick(); vm.loadConditions(spot, force = true); vm.loadObservations(spot, force = true); vm.loadStationHistory(spot, force = true) }) { Icon(Icons.Filled.Refresh, "Refresh") }
                    IconButton(onClick = { editing = true }) { Icon(Icons.Filled.Edit, "Edit spot") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                null, LoadState.Loading -> {
                    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text("  Loading forecast…")
                    }
                    SetUpNotice(spot, onMove, onSetBearing)
                }
                is LoadState.Failed -> {
                    Banner("Could not load the forecast: ${state.message}", action = "Retry", onAction = { vm.loadConditions(spot, force = true) })
                    SetUpNotice(spot, onMove, onSetBearing)
                }
                is LoadState.Ready -> {
                    if (state.offline != null && state.offline != "Refreshing…") {
                        Banner(
                            "Showing the forecast saved ${fmtAge(vm.nowMs - state.data.fetchedAtMs)}. " +
                                "Refresh failed: ${state.offline}",
                            action = "Retry", onAction = { vm.loadConditions(spot, force = true) },
                        )
                    }
                    val age = vm.nowMs - state.data.fetchedAtMs
                    if (state.offline == "Refreshing…" && age > SAY_AGE_MS) Banner("This forecast was loaded ${fmtAge(age)}. A newer one is loading.")
                    // From the answer down to the details: can I ride, what the wind does, when, with what, and only then how good the forecast is.
                    val rides = rides(vm, spot, state.data)
                    Hero(vm, spot, state, rides)
                    SetUpNotice(spot, onMove, onSetBearing)
                    ModelChips(vm, state.data)
                    ActualVsForecastCard(vm, spot, state.data, vm.nowMs)
                    if (rides != null) Windows(vm, spot, state.data, rides)
                    KiteSuggestions(vm, state.data, spot)
                    if (vm.active == null) {
                        Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Start session here") }
                        androidx.compose.material3.OutlinedButton(onClick = onLog, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text("  Log a past session here")
                        }
                    } else {
                        Button(onClick = onLog, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text("  Log a session here")
                        }
                    }
                    Measured(vm, spot, state.data)
                    ModelCheckCard(vm, spot)
                    AheadCard(vm, spot)
                    val f = state.data.forecast
                    val main = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
                    val nowIdx = indexForEpoch(f.times, f.utcOffsetSec, vm.nowMs)
                    if (main != null) {
                        SectionCard("14-day outlook", trailing = "${main.model.label} · daytime ${Units.speed}") {
                            OutlookStrip(dailyOutlook(f.times, main.speedKn, main.dirDeg, nowIdx))
                            Text("Typical daytime wind, with the strongest hour below. Past about 5 days treat it as a trend, not a plan.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    SectionCard("Forecast", trailing = "${Units.speed} · swipe →") {
                        ForecastGrid(spot, state.data, vm.primaryModel, vm.nowMs)
                        val rain = if ((f.rainPct + f.rainMm).any { it != null }) " Rain under $RAIN_SHOWN_PCT% or $RAIN_SHOWN_MM mm is left empty." else ""
                        Text("Hourly for 3 days, then every 3 hours. Empty wind cells are past that model's range.$rain",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ClockNote(f, vm.nowMs, f.times.size - nowIdx)
                    }
                    val table = vm.tides[spot.id]
                    if (table != null) {
                        SectionCard("Tide, next 48 h", trailing = "m above low water (MLLW)") {
                            TableTideChart(table, f.utcOffsetSec, nowMs = vm.nowMs)
                            Text(
                                "Official NOAA predictions for ${table.stationName}, ${fmtKm(table.distanceKm)} away. " +
                                    "The curve between highs and lows is filled in. Weather can shift real levels.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else if (state.data.marine?.let { indexForEpoch(it.times, f.utcOffsetSec, vm.nowMs) >= 0 } == true) {
                        SectionCard("Tide, next 48 h", trailing = "m above mean sea level") {
                            TideChart(state.data, vm.nowMs)
                            Text(
                                "From an 8 km ocean model. Timing and height can be well off inside bays and inlets. " +
                                    "Check official tide tables where it matters.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            // It is about the place and not the forecast, so it is there without one too.
            if (state != null && state != LoadState.Loading) SeasonCard(vm, spot)
            if (spot.notes.isNotBlank()) SectionCard("Notes") { Text(spot.notes) }
            Text(
                "Weather and marine data: Open-Meteo.com (CC BY 4.0). Station readings: aviationweather.gov, NOAA NDBC and the " +
                    "Australian Bureau of Meteorology (its data is for personal use only). " +
                    "US tides: NOAA CO-OPS. Map: OpenFreeMap, © OpenStreetMap contributors. " +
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

/** Says when the clocks change within the next [hours], because the forecast is told on today's clock throughout. */
@Composable
private fun ClockNote(f: com.darcooper.kite.data.Forecast, nowMs: Long, hours: Int) {
    clockChange(f.zone, nowMs, nowMs + hours * 3_600_000L)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
}

/** What is still a guess about a spot, in one notice, with the buttons that settle it. Nothing once it is all set. */
@Composable
private fun SetUpNotice(spot: Spot, onMove: () -> Unit, onSetBearing: () -> Unit) {
    val noDirection = !spot.directionKnown
    when {
        spot.approx && noDirection -> Banner("Approximate location, not surveyed, and no beach direction yet, so offshore wind is not ruled out.",
            action = "Move", onAction = onMove, action2 = "Set direction", onAction2 = onSetBearing)
        spot.approx -> Banner(if (spot.seaBearing != null) "Location and beach direction are estimates, not surveyed. Check them on the map." else "Approximate location, not surveyed.",
            action = "Move", onAction = onMove)
        noDirection -> Banner("Set which way the beach faces to get onshore and offshore warnings.", action = "Set direction", onAction = onSetBearing)
    }
}

/** A forecast older than this says so while a newer one loads. */
private const val SAY_AGE_MS = 2 * 3_600_000L

/** Hours ahead that the answer at the top and the list of windows look at. */
private const val AHEAD_H = 120

/** What the chosen forecast says about riding here, worked out once so that the answer and the list below it cannot disagree. */
private class Rides(
    val now: Int, val model: com.darcooper.kite.data.ModelSeries, val outlook: Brief, val range: com.darcooper.kite.domain.RideRange,
    val windows: List<com.darcooper.kite.domain.RideWindow>, val answer: RideAnswer,
)

@Composable
private fun rides(vm: MainViewModel, spot: Spot, data: SpotConditions): Rides? {
    val f = data.forecast
    val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull() ?: return null
    val now = indexForEpoch(f.times, f.utcOffsetSec, vm.nowMs)
    if (now < 0) return null
    val range = vm.rangeAt(spot.id); val kites = vm.kites; val sessions = vm.sessions; val unit = Units.speed; val minHours = vm.settings.minHours
    val nowMs = vm.nowMs
    return remember(data, spot, model, nowMs, range, kites, sessions, unit, minHours) {
        // Sea level by forecast hour. The marine forecast is shorter, so later hours have none and are not ruled out.
        val levels = data.marine?.let { m -> val byTime = m.times.zip(m.seaLevelM).toMap(); f.times.map { byTime[it] } } ?: emptyList()
        val b = Brief(f.times, f.utcOffsetSec, model.speedKn, model.gustKn, model.dirDeg, f.isDay, f.weatherCode, seaLevelM = levels)
        val wins = rideWindows(spot, b, range, firstHour(spot, b, nowMs), now + AHEAD_H, minHours)
        Rides(now, model, b, range, wins, rideAnswer(spot, b, nowMs, wins, range, unit, minHours, AHEAD_H) { kn, peak ->
            kiteFor(kites, sessions, kn, peak, spot.id)?.name
        })
    }
}

/** The nearest station's reading when it does not bear out the [answer] from the forecast, in words. */
private fun measuredOtherwise(vm: MainViewModel, spot: Spot, r: Rides): String? {
    val obs = vm.observations[spot.id] ?: return null
    val riding = r.answer.state == RideState.NOW
    // Storms and the tide come from the forecast, so they only count against a reading that would otherwise say go.
    val v = com.darcooper.kite.domain.onNowVerdict(spot, obs, r.range, vm.sessions, vm.nowMs / 1000, if (riding) null else r.outlook, Units.speed)
    return when {
        riding && v.kind == com.darcooper.kite.domain.NowKind.OFF -> "But measured: ${v.finding}."
        !riding && v.kind == com.darcooper.kite.domain.NowKind.ON -> "But measured: ${v.finding}. That is in your range."
        else -> null
    }
}

/** The answer, then the conditions for the current hour from the chosen model. */
@Composable
private fun Hero(vm: MainViewModel, spot: Spot, state: LoadState.Ready, rides: Rides?) {
    val data = state.data
    val f = data.forecast
    val i = indexForEpoch(f.times, f.utcOffsetSec, vm.nowMs)
    val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
    SectionCard(null) {
        if (i < 0 || model == null || rides == null) {
            Text("No forecast for the current hour.")
            return@SectionCard
        }
        val a = rides.answer
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = when (a.state) {
                RideState.NOW -> Color(TINT_GO)
                RideState.LATER -> MaterialTheme.colorScheme.onSurface
                RideState.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
            })
            Text(a.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            measuredOtherwise(vm, spot, rides)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary) }
        }
        val storm = stormAhead(f.times, f.weatherCode, i)
        storm?.let { (text, today) ->
            Pill(text, if (today) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
                if (today) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer)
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
                    Text(" ${Units.speed}", Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Gusts ${fmtKn(gust)} ${Units.speed}" + (dir?.let { " · ${compass(it)} ${it.roundToInt()}°" } ?: ""),
                    style = MaterialTheme.typography.titleMedium)
                dirNote(dir, spot.seaBearing, spot.dirMask)?.let { note ->
                    val listed = spot.dirMask?.let { it and ALL_SECTORS != 0 } == true
                    if (note.caution) {
                        // With a list the note already says why; without one the warning is that the wind blows out to sea.
                        Pill(if (listed) note.text else "${note.text} · blows out to sea",
                            MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                    } else {
                        Pill(note.text, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            CompassDial(dir, speed, spot.seaBearing, dirMask = spot.dirMask)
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
                Text("${fmtKn(all.min())} to ${fmtKn(all.max())} ${Units.speed} across ${all.size} models",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val m = data.marine
        val mi = m?.let { indexForEpoch(it.times, f.utcOffsetSec, vm.nowMs) } ?: -1
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Air", fmtTemp(f.airTempC.getOrNull(i)), "°${Units.temp}", Modifier.weight(1f))
            StatTile("Water", fmtTemp(m?.seaTempC?.getOrNull(mi)), "°${Units.temp}", Modifier.weight(1f))
            StatTile("Waves", fmtOne(m?.waveHeightM?.getOrNull(mi)), "m", Modifier.weight(1f))
        }
        if (state.seaLoading && mi < 0) {
            Text("Water, waves and tide are loading.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (data.seaFailed && mi < 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Water, waves and tide did not load.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                androidx.compose.material3.TextButton(onClick = { vm.loadConditions(spot) }) { Text("Try again") }
            }
        }
        val water = m?.seaTempC?.getOrNull(mi)
        val chill = com.darcooper.kite.domain.windChillStep(water, f.airTempC.getOrNull(i), speed)
        wetsuitFor(water?.minus(chill))?.let {
            Text("Wetsuit guide: $it. " + (if (chill >= 0.5) "Stepped up for cold air and wind. Rough guide." else "Rough, from water temperature."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Rain that matters in the next 12 hours. A storm is said at the top and says enough.
        val ahead = (i..minOf(i + 12, f.times.size - 1))
        val rain = ahead.mapNotNull { f.rainPct.getOrNull(it) }.maxOrNull()
        if (storm == null && rain != null && rain >= 50) {
            val mm = ahead.sumOf { f.rainMm.getOrNull(it) ?: 0.0 }
            Pill("Rain likely in the next 12 h (${rain.roundToInt()}%" + (if (mm >= 0.1) ", about ${fmtMm(mm)} mm" else "") + ")",
                MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        }
        // Rain totals by day, from the hourly amounts.
        val days = com.darcooper.kite.domain.dailyRain(f.times, f.rainMm, f.times[i].take(10), 3)
        if (days.isNotEmpty()) {
            Text("Rain: " + days.joinToString(" · ") { (d, mm) -> "$d ${if (mm < 0.1) "dry" else fmtMm(mm) + " mm"}" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Readings from the nearest weather stations, set against the forecast for this hour. */
/** What to keep in mind about the nearest station's reading, by the kind of station it is. */
fun stationCaveat(stationId: String): String = when {
    stationId.startsWith(com.darcooper.kite.data.Bom.PREFIX) ->
        "Bureau of Meteorology stations report every 10 to 30 minutes. This one is not on your beach, so the wind there can still differ."
    stationId.startsWith(com.darcooper.kite.data.Ndbc.PREFIX) ->
        "NOAA coastal stations and buoys report every 6 to 60 minutes. This one is not on your beach, so the wind there can still differ."
    else -> "Airports sit inland and report every 30 to 60 minutes, so beach wind can differ, most of all in a sea breeze."
}

@Composable
fun Measured(vm: MainViewModel, spot: Spot, data: SpotConditions) {
    val obs = vm.observations[spot.id]
    val failed = vm.stationsFailed[spot.id]
    if (obs == null && failed == null) return
    SectionCard("Measured nearby", trailing = "weather stations") {
        val bureau = vm.bureauNote?.takeIf { com.darcooper.kite.data.Bom.covers(spot.lat, spot.lon) }
        if (failed != null) {
            Text("The weather stations did not load: ${failed.trimEnd('.')}. Refresh to try again.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else if (bureau != null) {
            Text("Bureau of Meteorology stations did not load ($bureau), so only airports are shown. Refresh to try again in a few minutes.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (obs.isNullOrEmpty()) {
            if (failed == null) Text("No station has reported within about 150 km in the last 3 hours.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val f = data.forecast
        val i = indexForEpoch(f.times, f.utcOffsetSec, vm.nowMs)
        val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
        val forecastKn = model?.speedKn?.getOrNull(i)
        obs.forEach { o ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WindBadge(o.windKn, o.dirDeg, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text("${fmtKn(o.windKn)} ${Units.speed}" + (o.gustKn?.let { ", gusts ${fmtKn(it)}" } ?: "") +
                        (o.dirDeg?.let { " · ${compass(it)}" } ?: " · variable"), fontWeight = FontWeight.SemiBold)
                    Text("${o.stationName} · ${stationSource(o.stationId)} · ${fmtKm(o.distanceKm)} away · ${fmtAge(vm.nowMs - o.epochSec * 1000)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val near = obs.first()
        val diff = if (forecastKn != null && near.windKn != null) near.windKn - forecastKn else null
        Text(
            (diff?.let {
                // Decided in knots: two metres a second is four knots.
                if (kotlin.math.abs(it) < 2.5) "The nearest station matches the forecast. "
                else "The nearest station reads ${fmtKn(kotlin.math.abs(it))} ${Units.speed} ${if (it > 0) "above" else "below"} the forecast. "
            } ?: "") + stationCaveat(near.stationId) +
                (com.darcooper.kite.domain.spotOffset(vm.sessions, spot.id, com.darcooper.kite.domain.stationRef(near.stationId))?.let {
                    " Your own readings here have run ${fmtOne(kotlin.math.abs(it.offsetKn))} kn ${if (it.offsetKn >= 0) "above" else "below"} the station over ${it.sessions} sessions" +
                        (if (it.usable) "." else ", too small or too scattered to apply.")
                } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The standard forecast view: the wind forecast for today and up to 4 days after as a line, with
 * the wind measured at the nearest station drawn over it as far as now. Hours that have passed
 * show the forecast as it stood before them wherever one was kept, so the two can be compared.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ActualVsForecastCard(vm: MainViewModel, spot: Spot, data: SpotConditions, nowMs: Long = System.currentTimeMillis()) {
    val obs = vm.observations[spot.id]
    androidx.compose.runtime.LaunchedEffect(spot.id, obs?.firstOrNull()?.stationId, vm.refreshKey) { if (!obs.isNullOrEmpty()) vm.loadStationHistory(spot) }
    val hist = vm.stationHistory[spot.id]
    val f = data.forecast
    val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull() ?: return
    var days by remember { mutableStateOf(1) }
    val unit = Units.speed
    val nowSec = nowMs / 1000
    val startSec = com.darcooper.kite.domain.localDayStart(nowSec, f.utcOffsetSec)
    val endSec = startSec + days * 86_400L
    val kept = vm.keptForecasts[spot.id]
    val latest = remember(f, model.model) { com.darcooper.kite.domain.forecastSamples(f.times, f.utcOffsetSec, model.speedKn, model.gustKn, model.dirDeg) }
    val line = remember(latest, kept, model.model, startSec, endSec, nowSec) { forecastLine(latest, kept, model.model, startSec, endSec, nowSec) }
    val actual = hist?.samples ?: emptyList()
    val night = remember(f, startSec, endSec) {
        nightSpans(hourEpochs(f.times, f.utcOffsetSec).mapIndexedNotNull { i, t -> t?.let { it to f.isDay.getOrNull(i) } }, startSec, endSec)
    }
    val marks = remember(line, actual, startSec, endSec, nowSec) { directionMarks(line, actual, startSec, endSec, nowSec, f.utcOffsetSec) }
    var selected by remember(spot.id, days, model.model) { mutableStateOf<Long?>(null) }
    val readout = selected?.let { readoutAt(line, actual, it) }
    val range = vm.rangeAt(spot.id)
    SectionCard("Wind: forecast and actual", trailing = model.model.label) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1 to "1-Day", 3 to "3-Day", 5 to "5-Day").forEach { (d, label) -> FilterChip(days == d, { days = d }, { Text(label) }) }
        }
        // What the chart says at the time touched. The row keeps its height so the chart does not jump.
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (readout == null) {
                Text("Tap or drag on the chart to read a time.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val (time, words) = readoutWords(readout, unit, f.utcOffsetSec)
                Column(Modifier.weight(1f)) {
                    Text(time, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(words, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { selected = null }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Clear the reading", modifier = Modifier.size(18.dp))
                }
            }
        }
        WindCompareChart(
            line, actual, startSec, endSec, nowSec, f.utcOffsetSec, unit,
            night = night, marks = marks, bandKn = range.lowKn..range.highKn, readout = readout,
            onSelect = { t -> selected = readoutAt(line, actual, t)?.timeSec },
        )
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (line.any { it.kind == ForecastKind.LATEST }) {
                LegendMark(LegendStyle.SOLID, if (line.any { it.kind == ForecastKind.LATEST && it.sample.gustKn != null }) "Forecast (dots: gusts)" else "Forecast")
            }
            if (line.any { it.kind == ForecastKind.EARLIER }) LegendMark(LegendStyle.DASHED, "Forecast as it stood")
            if (line.any { it.kind == ForecastKind.MODEL_NOW }) LegendMark(LegendStyle.FAINT, "Model now, with hindsight")
            if (actual.any { it.epochSec in startSec..endSec }) LegendMark(LegendStyle.MEASURED, "Measured (dots: gusts)")
            LegendMark(LegendStyle.BAND, "Your range, ${fmtKn(range.lowKn)} to ${fmtKn(range.highKn)} $unit")
        }
        if (hist == null) {
            val historyFailed = vm.historyFailed[spot.id]
            Text(
                when {
                    obs.isNullOrEmpty() && vm.stationsFailed[spot.id] != null -> "The weather stations did not load, so only the forecast is drawn."
                    obs == null -> "Looking for a weather station nearby to draw the measured wind."
                    obs.isEmpty() -> "No weather station is reporting near this spot, so only the forecast is drawn."
                    historyFailed != null -> "The station's earlier readings did not load: ${historyFailed.trimEnd('.')}. Refresh to try again."
                    else -> "Loading the station's readings…"
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val sum = lineSummary(line, hist.samples, startSec, nowSec)
        val last = hist.samples.lastOrNull()
        Text(
            "Measured at ${hist.station.stationName}, ${fmtKm(hist.station.distanceKm)} from the spot" +
                (last?.let { ", last report ${fmtAge(nowMs - it.epochSec * 1000)}" } ?: "") + ". " +
                (sum?.let { summaryWords(it, unit, f.utcOffsetSec, startSec) } ?: "Not enough reports today to compare yet.") +
                " The station is not on the beach, so part of any gap is the distance, not the forecast.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private enum class LegendStyle { SOLID, DASHED, FAINT, MEASURED, BAND }

/** A legend entry drawn the way its line is drawn on the chart. */
@Composable
private fun LegendMark(style: LegendStyle, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        androidx.compose.foundation.Canvas(Modifier.width(18.dp).height(8.dp)) {
            val a = androidx.compose.ui.geometry.Offset(0f, size.height / 2)
            val b = androidx.compose.ui.geometry.Offset(size.width, size.height / 2)
            when (style) {
                LegendStyle.SOLID -> drawLine(FORECAST_BLUE, a, b, strokeWidth = 2.8.dp.toPx())
                LegendStyle.DASHED -> drawLine(FORECAST_BLUE, a, b, strokeWidth = 2.4.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
                LegendStyle.FAINT -> drawLine(FORECAST_BLUE.copy(alpha = 0.45f), a, b, strokeWidth = 1.6.dp.toPx())
                LegendStyle.MEASURED -> drawLine(MEASURED_GREY, a, b, strokeWidth = 2.dp.toPx())
                LegendStyle.BAND -> {
                    drawRect(RANGE_GREEN.copy(alpha = 0.25f))
                    drawLine(RANGE_GREEN.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f))
                    drawLine(RANGE_GREEN.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height))
                }
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Each model against the nearest station over the last week, loaded on request. */
@Composable
fun ModelCheckCard(vm: MainViewModel, spot: Spot) {
    val r = vm.modelChecks[spot.id]
    val status = vm.modelCheckStatus[spot.id]
    // The Bureau keeps 72 hours of a station's readings; the other services keep a week or more.
    val days = (r?.station ?: vm.observations[spot.id]?.firstOrNull())
        ?.let { minOf(com.darcooper.kite.data.OpenMeteo.CHECK_DAYS, com.darcooper.kite.data.Stations.historyHours(it.stationId) / 24) }
        ?: com.darcooper.kite.data.OpenMeteo.CHECK_DAYS
    SectionCard("Model check", trailing = "last $days days") {
        if (r == null) {
            Text("See which forecast model has been closest to the nearest station over the last $days days.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.OutlinedButton(onClick = { vm.loadModelCheck(spot) }, enabled = status != "Checking…") {
                Text(if (status == "Checking…") "Checking…" else "Check the models")
            }
            if (status != null && status != "Checking…") Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            return@SectionCard
        }
        Text("Against ${r.station.stationName}, ${fmtKm(r.station.distanceKm)} from the spot, over ${r.obsHours} h of readings.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        r.checks.forEachIndexed { n, c ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.model.label, Modifier.width(64.dp), fontWeight = if (n == 0) FontWeight.Bold else FontWeight.Normal)
                Column(Modifier.weight(1f)) {
                    Text(com.darcooper.kite.domain.biasText(c.windyBiasKn ?: c.biasKn) + (if (c.windyBiasKn != null) " in wind over 10 kn" else " overall") +
                        " · off by ${fmtOne(c.maeKn)} kn on average", style = MaterialTheme.typography.bodyMedium)
                    if (c.byQuarter.isNotEmpty()) {
                        Text(c.byQuarter.entries.joinToString(" · ") { (q, b) -> "$q: " + com.darcooper.kite.domain.biasText(b).removePrefix("reads ") },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (n == 0) Pill("closest", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        Text("Models are compared at the station, not the beach. The past values are each model's most recent runs, so this shows short-range bias, not how good a 5-day forecast is. ${if (days <= 3) "Three days are" else "A week is"} a small sample: one weather pattern can dominate it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The next rideable windows at this spot, from the chosen model. */
@Composable
private fun Windows(vm: MainViewModel, spot: Spot, data: SpotConditions, rides: Rides) {
    val f = data.forecast
    val model = rides.model
    val range = rides.range
    val tideChecked = spot.minTideM != null && rides.outlook.seaLevelM.drop(rides.now).any { it != null }
    val wins = rides.windows.take(4)
    val list = spot.dirMask?.takeIf { it and ALL_SECTORS != 0 }
    // Only the calls of the best match were looked back at, and after a month that says little about new ones.
    val lookedAt = vm.aheads[spot.id]?.takenMs?.takeIf { model.model == com.darcooper.kite.data.WindModel.BEST && vm.nowMs - it < 30 * 86_400_000L }
    val odds = if (lookedAt != null) aheadOddsFor(vm, spot) else null
    SectionCard("When to ride", trailing = "${fmtKn(range.lowKn)} to ${fmtKn(range.highKn)} ${Units.speed}") {
        if (wins.isEmpty()) {
            Text("No rideable window in ${aheadWords(hoursKnown(rides.outlook, rides.now, AHEAD_H))} on ${model.model.label}.")
        }
        wins.forEach { w ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WindBadge(w.avgKn, w.avgDir, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text("${dayLabel(f.times[w.start])}, ${w.clock(f.times)}", fontWeight = FontWeight.SemiBold)
                    val kite = kiteFor(vm.kites, vm.sessions, w.avgKn, w.peakKn, spot.id)
                    val lead = (w.start - rides.now + 12) / 24
                    val lately = odds?.firstOrNull { it.daysAhead == lead && it.called >= com.darcooper.kite.domain.MIN_CALLS }
                    Text((listOf(w.windText(Units.speed)) + w.notes + listOfNotNull(kite?.let { "take the ${it.name}" },
                        lately?.let { "${counted(lead, "day")} ahead: ${it.came} of ${it.called} such calls came true" })).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ScoreBar(w.score, Modifier.width(56.dp))
            }
        }
        Text(
            (if (range.learned) "Range learned from your sessions. " else "Range from Settings until a kite has $MIN_FIT_SESSIONS sessions across 3 kn or more of wind. ") +
                "Daylight only, none within $STORM_CLEAR_H h before a thunderstorm, rain lowers the score" + (if (tideChecked) ", tide above %+.1f m".format(spot.minTideM) 
                else if (spot.minTideM != null) (if (data.seaFailed) ", tide not checked (the sea data did not load)" else ", tide not checked (no sea level forecast here)") else "") + when {
                    list != null -> ", wind from ${maskText(list)} only."
                    spot.seaBearing != null -> ", no wind blowing out to sea, and a low score for wind just off the land."
                    else -> ". Beach direction not set, so offshore wind is not ruled out."
                },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ClockNote(f, vm.nowMs, AHEAD_H)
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
private fun KiteSuggestions(vm: MainViewModel, data: SpotConditions, spot: Spot? = null) {
    val f = data.forecast
    val i = indexForEpoch(f.times, f.utcOffsetSec, vm.nowMs)
    val model = f.models.firstOrNull { it.model == vm.primaryModel } ?: f.models.firstOrNull()
    val speed = model?.speedKn?.getOrNull(i) ?: return
    if (vm.kites.isEmpty()) return
    SectionCard("Your kites at ${fmtKn(speed)} ${Units.speed}") {
        val ranked = rankKites(vm.kites, vm.sessions, speed, spotId = spot?.id)
        ranked.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(k.kite.name, Modifier.width(96.dp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ScoreBar(k.score, Modifier.weight(1f))
                Text(k.label + if (k.range.atSpot) " ●" else "", Modifier.width(112.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (spot != null && ranked.any { it.score != null }) {
            val n = ranked.count { it.range.atSpot }
            Text(
                if (n > 0) "● learned from your sessions at this spot. The rest use sessions from every spot until a kite has 3 here."
                else "From your sessions at every spot. A kite gets its own range here after 3 sessions at this spot.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EditSpotDialog(
    vm: MainViewModel, spot: Spot, onClose: () -> Unit, onDeleted: () -> Unit, onMove: () -> Unit, onSetBearing: () -> Unit,
) {
    // Kept across a turn of the phone.
    var name by rememberSaveable { mutableStateOf(spot.name) }
    var bearing by rememberSaveable { mutableStateOf(spot.seaBearing) }
    var notes by rememberSaveable { mutableStateOf(spot.notes) }
    var minTide by rememberSaveable { mutableStateOf(spot.minTideM) }
    // The ticked wind directions, one bit per compass sector. Nothing ticked means the spot has no list.
    var dirMask by rememberSaveable { mutableStateOf((spot.dirMask ?: 0) and ALL_SECTORS) }
    val ridden = remember(vm.sessions, spot.id) { riddenSectors(vm.sessions, spot.id) }
    fun save() = vm.saveSpot(spot.copy(name = name.trim().ifBlank { spot.name }, seaBearing = bearing, notes = notes.trim(), minTideM = minTide,
        dirMask = dirMask.takeIf { it != 0 }))

    AlertDialog(
        onDismissRequest = onClose, properties = FORM_DIALOG,
        title = { Text("Edit spot") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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

                Text("Wind directions that work", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DirectionRose(dirMask, { dirMask = dirMask xor (1 shl it) }, bearing, ridden.keys, Modifier.align(Alignment.CenterHorizontally))
                Text(
                    when {
                        dirMask != 0 -> "Works in: ${maskText(dirMask)}"
                        bearing != null -> "No list. The beach direction decides: wind that blows out to sea is ruled out."
                        else -> "No list and no beach direction: no wind direction is ruled out."
                    },
                )
                if (ridden.isNotEmpty()) {
                    Text("Ridden here: ${riddenText(ridden)}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = bearing != null, onClick = { bearing?.let { dirMask = maskFromBeach(it) } }) { Text("From beach") }
                    OutlinedButton(enabled = ridden.isNotEmpty(), onClick = { dirMask = ridden.keys.fold(0) { m, i -> m or (1 shl i) } }) { Text("Use ridden") }
                    TextButton(enabled = dirMask != 0, onClick = { dirMask = 0 }) { Text("Clear list") }
                }
                Text("Tap the directions the wind can blow from for a session here. With a list, only those count for ride windows, alerts and the map, even one that blows out to sea. The middle shows the sea (blue) and the land (sand); white dots are directions you have ridden here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Text("Tide needed", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(minTide?.let { "Above %+.1f m".format(it) } ?: "Any tide", Modifier.width(108.dp))
                    // Off at the far left, then from the lowest tide to the highest in steps of 0.1 m.
                    val reach = (tideReachM((vm.conditions[spot.id] as? LoadState.Ready)?.data?.marine?.seaLevelM.orEmpty(), spot.minTideM) * 10).roundToInt()
                    androidx.compose.material3.Slider(
                        (minTide?.let { (it * 10).roundToInt() + reach + 1 } ?: 0).toFloat(),
                        { val q = it.roundToInt(); minTide = if (q == 0) null else (q - reach - 1) / 10.0 },
                        valueRange = 0f..(2 * reach + 1f), steps = 2 * reach, modifier = Modifier.weight(1f),
                    )
                }
                LaunchedEffect(spot.id) { vm.fillSeaLevels(spot.id) }
                val tides = remember(vm.sessions, spot.id) { riddenTide(vm.sessions, spot.id) }
                if (tides != null) {
                    Text(riddenTideText(tides) + " Lower than that is untested, not necessarily too shallow.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { minTide = tides.limitM }) { Text("Use the lowest, %+.1f m".format(tides.limitM)) }
                }
                Text("Hours with the forecast sea level below this are left out of ride windows. Levels are relative to mean sea level and come from a model, not a tide gauge" + (if (tides == null) ". Kite notes the level of each session you log here, which shows what has worked." else "."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (hazards, rules, tide)") }, modifier = Modifier.fillMaxWidth())
                if (vm.isUserEdited(spot.id)) {
                    val own = spot.id.startsWith("user-")
                    var asking by rememberSaveable { mutableStateOf(false) }
                    TextButton(onClick = { asking = true }) { Text(if (own) "Delete spot" else "Discard my edits", color = MaterialTheme.colorScheme.error) }
                    if (asking) ConfirmDialog(
                        if (own) "Delete this spot?" else "Discard your edits?",
                        if (own) "Its place, beach direction, wind directions, tide limit and notes go. Sessions logged here stay in the list."
                        else "The spot goes back to the way it came: its name, place, beach direction, wind directions, tide limit and notes.",
                        yes = if (own) "Delete it" else "Discard them", no = if (own) "Keep it" else "Keep them",
                        onYes = { vm.deleteSpot(spot.id); onDeleted() }, onNo = { asking = false },
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { save(); onClose() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
