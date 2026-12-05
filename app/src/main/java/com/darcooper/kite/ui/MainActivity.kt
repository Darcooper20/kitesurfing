package com.darcooper.kite.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        MapLibre.getInstance(this)
        setContent { KiteTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

private enum class Tab(val label: String) { MAP("Map"), SPOTS("Spots"), SESSIONS("Sessions"), KITES("Kites") }

@Composable
private fun App(vm: MainViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var openSpotId by rememberSaveable { mutableStateOf<String?>(null) }
    // Null: not logging. Empty string: logging without a spot. Otherwise the spot id.
    var loggingFor by rememberSaveable { mutableStateOf<String?>(null) }
    var movingSpotId by rememberSaveable { mutableStateOf<String?>(null) }
    var bearingSpotId by rememberSaveable { mutableStateOf<String?>(null) }

    val openSpot = openSpotId?.let { id -> vm.spots.firstOrNull { it.id == id } }

    if (loggingFor != null) {
        val spot = vm.spots.firstOrNull { it.id == loggingFor }
        BackHandler { loggingFor = null }
        LogSessionScreen(vm, spot, onClose = { loggingFor = null })
        return
    }
    val movingSpot = movingSpotId?.let { id -> vm.spots.firstOrNull { it.id == id } }
    if (movingSpot != null) {
        BackHandler { movingSpotId = null }
        MapScreen(
            vm, onOpenSpot = {}, onLogAt = {}, pick = movingSpot,
            onPicked = { lat, lon ->
                // A position chosen by eye on the map is no longer "approximate".
                vm.saveSpot(movingSpot.copy(lat = lat, lon = lon, approx = false))
                movingSpotId = null
            },
            onPickCancel = { movingSpotId = null },
        )
        return
    }
    val bearingSpot = bearingSpotId?.let { id -> vm.spots.firstOrNull { it.id == id } }
    if (bearingSpot != null) {
        BackHandler { bearingSpotId = null }
        MapScreen(
            vm, onOpenSpot = {}, onLogAt = {}, pick = bearingSpot, pickBearing = true,
            onBearingPicked = { deg -> vm.saveSpot(bearingSpot.copy(seaBearing = deg)); bearingSpotId = null },
            onPickCancel = { bearingSpotId = null },
        )
        return
    }
    if (openSpot != null) {
        BackHandler { openSpotId = null }
        SpotScreen(vm, openSpot, onBack = { openSpotId = null }, onLog = { loggingFor = openSpot.id },
            onMove = { movingSpotId = openSpot.id }, onSetBearing = { bearingSpotId = openSpot.id })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = {
                            Icon(
                                when (t) {
                                    Tab.MAP -> Icons.Filled.Map
                                    Tab.SPOTS -> Icons.Filled.Place
                                    Tab.SESSIONS -> Icons.Filled.History
                                    Tab.KITES -> Icons.Filled.Air
                                },
                                contentDescription = null,
                            )
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.MAP -> MapScreen(vm, onOpenSpot = { openSpotId = it }, onLogAt = { loggingFor = it })
                Tab.SPOTS -> SpotsScreen(vm, onOpenSpot = { openSpotId = it })
                Tab.SESSIONS -> SessionsScreen(vm, onLog = { loggingFor = "" })
                Tab.KITES -> KitesScreen(vm)
            }
        }
    }
}
