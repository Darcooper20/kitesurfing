package com.darcooper.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.ALL_SECTORS
import com.darcooper.kite.domain.AheadOdds
import com.darcooper.kite.domain.MIN_CALLS
import com.darcooper.kite.domain.MonthOdds
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.aheadOdds
import com.darcooper.kite.domain.bestSeason
import com.darcooper.kite.domain.maskText
import com.darcooper.kite.domain.monthOdds
import com.darcooper.kite.domain.pastDays
import com.darcooper.kite.domain.trustedDays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneOffset
import kotlin.math.roundToInt

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Set against a year of measurements at 17 windy beaches and piers, 11 were within half and double: see README. */
private const val MODEL_WIND = "Model wind over the water for an area some 9 km wide, not measured. At one beach the true number of days can be half this or double: " +
    "trust the pattern of the months more than the number. Gusts, storms and tide are not in it."

private fun utcDate(sec: Long): LocalDate = Instant.ofEpochSecond(sec).atOffset(ZoneOffset.UTC).toLocalDate()
private val PastWind.lastYear: Int get() = utcDate(startSec + (hours - 1) * 3600L).year

/** "15 to 30 kn by daylight ...", with what is known about the directions: what a day needs to count. */
private fun needs(spot: Spot, range: RideRange, minHours: Int): String {
    val list = spot.dirMask?.takeIf { it and ALL_SECTORS != 0 }
    return "A day counts with $minHours h or more in a row of ${fmtKn(range.lowKn)} to ${fmtKn(range.highKn)} ${Units.speed} by daylight" + when {
        list != null -> ", from ${maskText(list)}."
        spot.seaBearing != null -> ", not blowing out to sea."
        else -> ". The beach direction is not set, so wind blowing out to sea counts too."
    }
}

/** How many days of each month had rideable wind here over the last years, loaded on a tap and then kept. */
@Composable
fun SeasonCard(vm: MainViewModel, spot: Spot) {
    val wind = vm.seasons[spot.id]
    val range = vm.rangeAt(spot.id)
    val note = MaterialTheme.typography.bodySmall
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    SectionCard("Best months", trailing = wind?.let { "${utcDate(it.startSec).year} to ${it.lastYear}" }) {
        if (wind == null) {
            Text("Which months to go: how many days of each had wind in your range here over the last 5 years.", style = note, color = faint)
            OutlinedButton(onClick = { vm.loadSeasons(listOf(spot)) }, enabled = vm.seasonStatus == null) { Text(vm.seasonStatus ?: "Look back 5 years") }
            vm.seasonFailed?.takeIf { it.first.id == spot.id }?.let { Text("Could not load: ${it.second}", style = note, color = MaterialTheme.colorScheme.error) }
            return@SectionCard
        }
        val minHours = vm.settings.minHours
        val odds by produceState<List<MonthOdds>?>(null, wind, spot, range, minHours) { value = withContext(Dispatchers.Default) { monthOdds(pastDays(wind, spot, range, minHours)) } }
        var month by rememberSaveable { mutableIntStateOf(Instant.ofEpochMilli(vm.nowMs).atOffset(ZoneOffset.UTC).monthValue) }
        val all = odds ?: return@SectionCard Text("Counting the days…", style = note, color = faint)
        Text(seasonText(all), fontWeight = FontWeight.SemiBold)
        MonthBars(all, month) { month = it }
        all.firstOrNull { it.month == month }?.let { Text(monthText(it), style = MaterialTheme.typography.bodyMedium) }
        Text(needs(spot, range, minHours) + " $MODEL_WIND", style = note, color = faint)
    }
}

/**
 * The starred spots side by side by month, for choosing where to go when. A tap on a month puts
 * its best spot first. [searched]: only those whose name fits a search are in [starred].
 */
@Composable
fun MonthsList(vm: MainViewModel, starred: List<Spot>, searched: Boolean, onOpenSpot: (String) -> Unit) {
    LaunchedEffect(starred.map { it.id }) { starred.forEach(vm::openPast) }
    val note = MaterialTheme.typography.bodySmall
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    val pad = Modifier.padding(horizontal = 4.dp)
    if (starred.isEmpty()) {
        Text(if (searched) "None of your starred spots has that in its name." else "Star the spots you would travel to. Their months are then compared here.", pad.padding(top = 8.dp), style = note, color = faint)
        return
    }
    val missing = starred.filter { it.id !in vm.seasons }
    val given = starred.mapNotNull { s -> vm.seasons[s.id]?.let { Triple(s, it, vm.rangeAt(s.id)) } }
    val minHours = vm.settings.minHours
    val odds by produceState(emptyMap<String, List<MonthOdds>>(), given, minHours) {
        value = withContext(Dispatchers.Default) { given.associate { (s, w, r) -> s.id to monthOdds(pastDays(w, s, r, minHours)) } }
    }
    var month by rememberSaveable { mutableIntStateOf(Instant.ofEpochMilli(vm.nowMs).atOffset(ZoneOffset.UTC).monthValue) }
    fun daysIn(s: Spot, m: Int) = odds[s.id]?.firstOrNull { it.month == m }
    val sorted = starred.sortedWith(compareByDescending<Spot> { daysIn(it, month)?.share ?: -1.0 }.thenBy { it.name })
    Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (given.isNotEmpty()) {
            Text("Rideable days a month, ${given.minOf { utcDate(it.second.startSec).year }} to ${given.maxOf { it.second.lastYear }}. Tap a month to see its best spots first.", pad, style = note, color = faint)
            Row(Modifier.padding(horizontal = 10.dp)) {
                MONTHS.forEachIndexed { i, name ->
                    val on = month == i + 1
                    Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable { month = i + 1 }.semantics { contentDescription = "Sort by $name"; selected = on }, contentAlignment = Alignment.Center) {
                        Text(name.take(1), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else faint)
                    }
                }
            }
        }
        if (missing.isNotEmpty()) {
            if (given.isEmpty()) Text("Which months to go where: how many days of each month had wind in your range at your starred spots over the last 5 years.", pad, style = note, color = faint)
            OutlinedButton(onClick = { vm.loadSeasons(missing) }, enabled = vm.seasonStatus == null) { Text(vm.seasonStatus ?: "Look back 5 years for ${counted(missing.size, "spot")}") }
            vm.seasonFailed?.let { (s, why) -> Text("${s.name} could not be loaded: $why", pad, style = note, color = MaterialTheme.colorScheme.error) }
        }
        sorted.forEach { s -> key(s.id) { MonthsRow(s, odds[s.id], s in missing) { onOpenSpot(s.id) } } }
        if (given.isNotEmpty()) Text("A day counts with $minHours h or more in a row of wind in your range by daylight, from a direction that works there, where that is known. $MODEL_WIND", pad, style = note, color = faint)
    }
}

@Composable
private fun MonthsRow(spot: Spot, odds: List<MonthOdds>?, missing: Boolean, onOpen: () -> Unit) {
    val byMonth = odds?.associateBy { it.month }
    Surface(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onOpen).semantics {
            if (byMonth != null) contentDescription = "${spot.name}, rideable days a month: " + byMonth.values.joinToString { "${MONTHS[it.month - 1]} ${it.daysAMonth}" }
        },
        color = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(spot.name, fontWeight = FontWeight.SemiBold)
            if (byMonth == null) Text(if (missing) "Not loaded yet." else "Counting the days…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Row(Modifier.clearAndSetSemantics {}) {
                (1..12).forEach { m ->
                    val o = byMonth[m]
                    val fill = lerp(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.primary, o?.share?.toFloat() ?: 0f)
                    Box(Modifier.weight(1f).padding(1.dp).height(30.dp).clip(RoundedCornerShape(4.dp)).background(fill), contentAlignment = Alignment.Center) {
                        // Whichever stands out more: black and white are equally readable at a luminance of 0.18.
                        Text(o?.daysAMonth?.toString() ?: "–", style = MaterialTheme.typography.labelMedium, color = if (fill.luminance() > 0.18f) Color.Black else Color.White)
                    }
                }
            }
        }
    }
}

private fun fromTo(a: Int, b: Int) = if (a == b) "$a" else "$a to $b"

private fun seasonText(odds: List<MonthOdds>): String {
    val s = bestSeason(odds) ?: return "Hardly ever rideable: at best about ${odds.maxOfOrNull { it.daysAMonth } ?: 0} days a month."
    val days = "about ${fromTo(s.least, s.most)} rideable days a month."
    return when (s.months.size) {
        12 -> "Much the same all year: $days"
        1 -> "Best in ${MONTHS[s.months[0] - 1]}: about ${s.most} rideable days."
        else -> "Best from ${MONTHS[s.months.first() - 1]} to ${MONTHS[s.months.last() - 1]}: $days"
    }
}

private fun monthText(o: MonthOdds): String {
    val length = Month.of(o.month).length(false)
    val least = (o.leastYear * length).roundToInt(); val most = (o.mostYear * length).roundToInt()
    return "${MONTHS[o.month - 1]}: about ${o.daysAMonth} of $length days" + (if (least != most) ", $least to $most in single years." else ".") +
        (if (o.hours != null && o.kn != null) " Then ${o.hours.roundToInt()} h at ${fmtKn(o.kn)} ${Units.speed} on average." else "") +
        (if (o.wrongWay >= 0.1) " On ${(o.wrongWay * 100).roundToInt()}% of its days the wind was strong enough, but from a direction that does not work here." else "")
}

/** Rideable days of each month as columns, a full column being every day of it. A tap picks a month. */
@Composable
private fun MonthBars(odds: List<MonthOdds>, picked: Int, onPick: (Int) -> Unit) {
    val hue = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(124.dp)) {
        odds.forEach { o ->
            val on = o.month == picked
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).clickable { onPick(o.month) }.semantics {
                    contentDescription = "${MONTHS[o.month - 1]}, about ${o.daysAMonth} of ${Month.of(o.month).length(false)} days"; selected = on
                },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom,
            ) {
                val ink = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                val weight = if (on) FontWeight.Bold else FontWeight.Normal
                Text("${o.daysAMonth}", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelMedium, color = ink, fontWeight = weight)
                if (o.daysAMonth > 0) Box(Modifier.padding(top = 2.dp).width(18.dp).height((80 * o.share).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                    .background(if (on) hue else hue.copy(alpha = 0.55f)))
                Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
                Text(MONTHS[o.month - 1].take(1), Modifier.padding(vertical = 2.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.labelMedium, color = ink, fontWeight = weight)
            }
        }
    }
}

/** What came of forecasts made days ahead, counted anew when what it depends on changes. Null until then, and where nothing was loaded. */
@Composable
fun aheadOddsFor(vm: MainViewModel, spot: Spot): List<AheadOdds>? {
    val kept = vm.aheads[spot.id]
    val range = vm.rangeAt(spot.id)
    val minHours = vm.settings.minHours
    val odds by produceState<List<AheadOdds>?>(null, kept, spot, range, minHours) {
        value = kept?.let { withContext(Dispatchers.Default) { aheadOdds(it.last, it.ahead, spot, range, minHours) } }
    }
    return odds
}

/** How often forecasts made days ahead came true here lately, loaded on a tap and then kept. */
@Composable
fun AheadCard(vm: MainViewModel, spot: Spot) {
    val kept = vm.aheads[spot.id]
    val status = vm.aheadStatus[spot.id]
    val note = MaterialTheme.typography.bodySmall
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    @Composable fun load(label: String) {
        OutlinedButton(onClick = { vm.loadAhead(spot) }, enabled = status != LOADING) { Text(if (status == LOADING) LOADING else label) }
        if (status != null && status != LOADING) Text(status, style = note, color = MaterialTheme.colorScheme.error)
    }
    SectionCard("How far ahead", trailing = "last 3 months") {
        if (kept == null) {
            Text("How far ahead to believe the forecast here: how often days called rideable came true, 1 to 7 days ahead.", style = note, color = faint)
            load("Check the last 3 months")
            return@SectionCard
        }
        val all = aheadOddsFor(vm, spot) ?: return@SectionCard Text("Counting the days…", style = note, color = faint)
        Text(trustText(all), fontWeight = FontWeight.SemiBold)
        if (all.isNotEmpty()) {
            val head = MaterialTheme.typography.labelSmall
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Made", Modifier.width(48.dp), style = head, color = faint)
                Text("Called rideable, came true", Modifier.weight(1f), style = head, color = faint)
                Text("Not called", Modifier.width(44.dp), style = head, color = faint, textAlign = TextAlign.End)
                Text("Off by", Modifier.width(48.dp), style = head, color = faint, textAlign = TextAlign.End)
            }
            all.forEach { AheadRow(it) }
        }
        Text(needs(spot, vm.rangeAt(spot.id), vm.settings.minHours) + " Forecasts of the Best model, set against its own last word for each day, not a measurement: the wind on the beach can be further off.", style = note, color = faint)
        val days = (vm.nowMs - kept.takenMs) / 86_400_000L
        if (days >= 14) { Text("Checked $days days ago.", style = note, color = faint); load("Check again") } else if (status != null) load("Check again")
    }
}

private fun trustText(odds: List<AheadOdds>): String = when (val n = trustedDays(odds)) {
    null -> if (odds.isEmpty()) "There is nothing here to judge." else "Too few days were called rideable to judge."
    0 -> odds.first().let { "Even the day before, only ${it.came} of ${it.called} days called rideable came true." }
    1 -> "The day before, at least 7 of 10 days called rideable came true." + if ((odds.getOrNull(1)?.called ?: 0) >= MIN_CALLS) " Further ahead, fewer." else ""
    else -> "Up to $n days ahead, at least 7 of 10 days called rideable came true."
}

@Composable
private fun AheadRow(o: AheadOdds) {
    val hue = MaterialTheme.colorScheme.primary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(counted(o.daysAhead, "day"), Modifier.width(48.dp), style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(hue.copy(alpha = 0.2f))) {
            if (o.called >= MIN_CALLS) Box(Modifier.fillMaxWidth(o.came / o.called.toFloat()).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(hue))
        }
        Text(if (o.called == 0) "none" else "${o.came} of ${o.called}", Modifier.width(60.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
        Text("${o.missed}", Modifier.width(44.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
        Text("${fmtKn(o.missKn)} ${Units.speed}", Modifier.width(48.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}
