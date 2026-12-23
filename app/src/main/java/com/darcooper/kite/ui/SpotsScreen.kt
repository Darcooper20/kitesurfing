package com.darcooper.kite.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Spot
import androidx.compose.material3.FilterChip
import com.darcooper.kite.data.Brief
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.RideWindow
import com.darcooper.kite.domain.firstHour
import com.darcooper.kite.domain.goScore
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.kiteFor
import com.darcooper.kite.domain.rideWindows
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.shoreRating

private const val MONTHS_MODE = 3

/** Every spot as a list: favourites first, then nearest (or by name without a GPS fix). */
@Composable
fun SpotsScreen(vm: MainViewModel, initialMode: Int = 0, onOpenSpot: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    // 0 nearest, 1 best today, 2 best tomorrow, 3 best months.
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    val favs = vm.favourites
    val byDistance = vm.spots
        .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
        .sortedWith(
            compareByDescending<Spot> { it.id in favs }
                .thenBy { vm.distanceTo(it) ?: Double.MAX_VALUE }
                .thenBy { it.name }
        )
    // Ranking looks at favourites and at spots within reach; without a GPS fix, favourites only.
    val candidates = byDistance.filter { s -> s.id in favs || (vm.distanceTo(s)?.let { it <= vm.settings.rankRadiusKm } ?: false) }
    val range = vm.rideRange
    val now = vm.nowMs
    val ranked: Map<String, Ranked> = if (mode == 0 || mode == MONTHS_MODE) emptyMap() else candidates.mapNotNull { s ->
        val b = vm.briefs[s.id] ?: return@mapNotNull null
        bestWindow(s, b, vm.rangeAt(s.id), now, dayOffset = mode - 1, minHours = vm.settings.minHours)
            ?.let { w -> s.id to Ranked(w, b, goScore(w, vm.distanceTo(s))) }
    }.toMap()
    val sorted = if (mode == 0) byDistance else
        candidates.sortedWith(compareByDescending<Spot> { ranked[it.id]?.score ?: -1 }.thenBy { vm.distanceTo(it) ?: Double.MAX_VALUE })
    LaunchedEffect(mode, candidates.map { it.id }, vm.refreshKey) { if (mode != 0 && mode != MONTHS_MODE) vm.loadBriefs(candidates) }
    // Wind for the top of the list; more loads as the cache fills on later visits.
    LaunchedEffect(sorted.take(40).map { it.id }, vm.refreshKey) { vm.refreshNow(sorted) }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            query, { query = it },
            placeholder = { Text("Search spots") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Nearest", "Best today", "Best tomorrow", "Best months").forEachIndexed { i, l ->
                FilterChip(mode == i, { mode = i }, { Text(l) })
            }
        }
        if (mode == MONTHS_MODE) {
            MonthsList(vm, byDistance.filter { it.id in favs }.sortedBy { it.name }, searched = query.isNotBlank(), onOpenSpot)
            return@Column
        }
        if (mode != 0) {
            Text(
                vm.rankStatus ?: when {
                    candidates.isEmpty() -> "Nothing to rank yet. Star some spots, or open the map to get a GPS fix."
                    ranked.isEmpty() && candidates.any { vm.briefs[it.id] != null } ->
                        "No spot has a rideable window for ${fmtKn(range.lowKn)} to ${fmtKn(range.highKn)} ${Units.speed}."
                    else -> "Ranked for ${fmtKn(range.lowKn)} to ${fmtKn(range.highKn)} ${Units.speed}" +
                        (if (range.learned) " (learned from your kites)" else " (from Settings)") +
                        ", less 1 point per 5 km of travel. Spots with no beach direction are not checked for offshore wind."
                },
                Modifier.padding(top = 4.dp, start = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (mode == 0 && vm.myLocation == null) {
            Text("No GPS fix yet, so spots are sorted by name. Open the map to get one.",
                Modifier.padding(top = 8.dp, start = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        vm.nowFailed?.takeIf { mode == 0 && sorted.any { vm.windNow(it) == null } }?.let {
            Text("The current wind did not load: ${it.trimEnd('.')}. Kite tries again by itself.",
                Modifier.padding(top = 8.dp, start = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Spacer(Modifier.height(4.dp)) }
            items(sorted, key = { it.id }) { s -> SpotRow(vm, s, onOpenSpot, ranked[s.id], ranking = mode != 0) }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SpotRow(vm: MainViewModel, spot: Spot, onOpen: (String) -> Unit, rank: Ranked? = null, ranking: Boolean = false) {
    if (ranking) {
        RankedRow(vm, spot, onOpen, rank)
        return
    }
    val w = vm.windNow(spot)
    val fav = spot.id in vm.favourites
    Surface(
        Modifier.fillMaxWidth().clickable { onOpen(spot.id) },
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            WindBadge(w?.speedKn, w?.dirDeg)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(spot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val rating = com.darcooper.kite.domain.dirNote(w?.dirDeg, spot.seaBearing, spot.dirMask)
                val bits = listOfNotNull(
                    w?.speedKn?.let { "${fmtKn(it)} ${Units.speed}, gusts ${fmtKn(w.gustKn)}" + (w.dirDeg?.let { d -> " ${compass(d)}" } ?: "") },
                    rating?.text,
                    vm.distanceTo(spot)?.let(::fmtKm),
                )
                Text(
                    bits.ifEmpty { listOf(if (spot.approx) "Approximate location" else "Tap for forecast") }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (rating?.caution == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    // Two lines: a warning about the wind direction must not be cut off.
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { vm.toggleFavourite(spot.id) }) {
                Icon(
                    if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, "Favourite",
                    tint = if (fav) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

/** A spot's best window on the chosen day and its rank value. */
class Ranked(val window: RideWindow, val brief: Brief, val score: Int)

/** The highest scoring window on the day [dayOffset] days after today, in the spot's own time. */
fun bestWindow(spot: Spot, b: Brief, range: RideRange, nowMs: Long, dayOffset: Int, minHours: Int): RideWindow? {
    val today = b.shown.getOrNull(indexForEpoch(b.times, b.utcOffsetSec, nowMs))?.take(10) ?: return null
    val day = java.time.LocalDate.parse(today).plusDays(dayOffset.toLong()).toString()
    val first = b.shown.indexOfFirst { it.startsWith(day) }
    if (first < 0) return null
    val last = b.shown.indexOfLast { it.startsWith(day) }
    return rideWindows(spot, b, range, maxOf(first, firstHour(spot, b, nowMs)), last + 1, minHours, nowMs).maxByOrNull { goScore(it, null) }
}

@Composable
private fun RankedRow(vm: MainViewModel, spot: Spot, onOpen: (String) -> Unit, rank: Ranked?) {
    Surface(
        Modifier.fillMaxWidth().clickable { onOpen(spot.id) },
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            WindBadge(rank?.window?.avgKn, rank?.window?.avgDir)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(spot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val w = rank?.window
                Text(
                    when {
                        vm.briefs[spot.id] == null -> "Loading…"
                        w == null -> "No rideable window"
                        else -> (listOf(w.clock(rank.brief.shown), w.windText(Units.speed)) + w.notes + listOfNotNull(
                            "tide not checked".takeIf { com.darcooper.kite.domain.tideUnknown(spot, rank.brief, w) },
                            kiteFor(vm.kites, vm.sessions, w.avgKn, w.peakKn, spot.id)?.name,
                            vm.distanceTo(spot)?.let(::fmtKm),
                        )).joinToString(" · ")
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Room for all of it: a thunderstorm near the window must not be cut off.
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            if (rank != null) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(rank.score.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    ScoreBar(rank.score, Modifier.width(44.dp))
                }
            }
        }
    }
}
