package com.darcooper.kite.ui

import androidx.compose.foundation.clickable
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
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.shoreRating

/** Every spot as a list: favourites first, then nearest (or by name without a GPS fix). */
@Composable
fun SpotsScreen(vm: MainViewModel, onOpenSpot: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val favs = vm.favourites
    val sorted = vm.spots
        .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
        .sortedWith(
            compareByDescending<Spot> { it.id in favs }
                .thenBy { vm.distanceTo(it) ?: Double.MAX_VALUE }
                .thenBy { it.name }
        )
    // Wind for the top of the list; more loads as the cache fills on later visits.
    LaunchedEffect(sorted.take(40).map { it.id }) { vm.refreshNow(sorted) }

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
        if (vm.myLocation == null) {
            Text("No GPS fix yet, so spots are sorted by name. Open the map to get one.",
                Modifier.padding(top = 8.dp, start = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Spacer(Modifier.height(4.dp)) }
            items(sorted, key = { it.id }) { s -> SpotRow(vm, s, onOpenSpot) }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SpotRow(vm: MainViewModel, spot: Spot, onOpen: (String) -> Unit) {
    val w = vm.nowWind[spot.id]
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
                val rating = w?.dirDeg?.let { d -> spot.seaBearing?.let { shoreRating(d, it) } }
                val bits = listOfNotNull(
                    w?.speedKn?.let { "${fmtKn(it)} kn, gusts ${fmtKn(w.gustKn)}" + (w.dirDeg?.let { d -> " ${compass(d)}" } ?: "") },
                    rating?.label,
                    vm.distanceTo(spot)?.let(::fmtKm),
                )
                Text(
                    bits.ifEmpty { listOf(if (spot.approx) "Approximate location" else "Tap for forecast") }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (rating?.caution == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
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
