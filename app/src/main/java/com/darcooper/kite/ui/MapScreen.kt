package com.darcooper.kite.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.shoreRating
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darcooper.kite.data.Spot
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** Free vector tiles from OpenFreeMap (OpenStreetMap data). No API key needed. */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val SRC = "spots"
private const val LAYER_CIRCLE = "spots-circle"
private const val LAYER_LABEL = "spots-label"

// Port Phillip Bay, used until a GPS fix arrives.
private val DEFAULT_CENTRE = Triple(-37.95, 144.95, 8.5)

private fun hasLocationPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private const val BADGE_PX = 132

/** Badge image id for a wind reading. Direction is bucketed to 10 degrees to limit images. */
private fun badgeId(w: NowWind?): String {
    val kn = w?.speedKn?.roundToInt() ?: return "badge-none"
    val dir = w.dirDeg?.let { (it / 10).roundToInt() * 10 % 360 }
    return "badge-$kn-${dir ?: "x"}"
}

/** Builds the marker features and makes sure every badge image they use exists in the style. */
private fun toFeatures(style: Style?, spots: List<Spot>, now: Map<String, NowWind>): FeatureCollection =
    FeatureCollection.fromFeatures(spots.map { s ->
        val w = now[s.id]
        val id = badgeId(w)
        if (style != null && style.getImage(id) == null) {
            val dir = w?.dirDeg?.let { (it / 10).roundToInt() * 10 % 360 }
            style.addImage(id, windBadgeBitmap(w?.speedKn?.roundToInt(), dir, BADGE_PX))
        }
        Feature.fromGeometry(Point.fromLngLat(s.lon, s.lat)).apply {
            addStringProperty("id", s.id)
            addStringProperty("name", s.name)
            addStringProperty("icon", id)
        }
    })

@SuppressLint("MissingPermission")
private fun enableLocation(ctx: Context, map: MapLibreMap, style: Style, follow: Boolean) {
    val lc = map.locationComponent
    lc.activateLocationComponent(LocationComponentActivationOptions.builder(ctx, style).build())
    lc.isLocationComponentEnabled = true
    lc.renderMode = RenderMode.COMPASS
    lc.cameraMode = if (follow) CameraMode.TRACKING else CameraMode.NONE
}

@Composable
fun MapScreen(vm: MainViewModel, onOpenSpot: (String) -> Unit, onLogAt: (String) -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val spots = vm.spots
    val openSpot by rememberUpdatedState(onOpenSpot)

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var granted by remember { mutableStateOf(hasLocationPermission(ctx)) }
    var newSpotAt by remember { mutableStateOf<LatLng?>(null) }
    var peekId by remember { mutableStateOf<String?>(null) }
    // Bumped whenever the camera settles, to refresh wind for the spots now in view.
    var idleTick by remember { mutableStateOf(0) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r.values.any { it }
    }
    LaunchedEffect(Unit) {
        if (!granted) {
            permission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    val mapView = remember {
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { m ->
                val (lat, lon, zoom) = vm.camera ?: DEFAULT_CENTRE
                m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()
                m.setStyle(Style.Builder().fromUri(STYLE_URL)) { st ->
                    st.addSource(GeoJsonSource(SRC, toFeatures(null, emptyList(), emptyMap())))
                    st.addLayer(
                        SymbolLayer(LAYER_CIRCLE, SRC).withProperties(
                            PropertyFactory.iconImage(Expression.get("icon")),
                            PropertyFactory.iconSize(0.36f),
                            PropertyFactory.iconAllowOverlap(true),
                            PropertyFactory.iconIgnorePlacement(true),
                        )
                    )
                    st.addLayer(
                        SymbolLayer(LAYER_LABEL, SRC).withProperties(
                            PropertyFactory.textField(Expression.get("name")),
                            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                            PropertyFactory.textSize(12f),
                            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                            PropertyFactory.textOffset(arrayOf(0f, 1.5f)),
                            PropertyFactory.textHaloColor(Color.WHITE),
                            PropertyFactory.textHaloWidth(1.5f),
                            PropertyFactory.textOptional(true),
                        ).apply { minZoom = 8f }
                    )
                    style = st
                }
                m.addOnMapClickListener { p ->
                    val pt: PointF = m.projection.toScreenLocation(p)
                    // A finger is fatter than a 7 px dot, so search a box around the tap.
                    val box = RectF(pt.x - 28, pt.y - 28, pt.x + 28, pt.y + 28)
                    val hit = m.queryRenderedFeatures(box, LAYER_CIRCLE).firstOrNull()
                    peekId = hit?.getStringProperty("id")
                    hit != null
                }
                m.addOnMapLongClickListener { p -> newSpotAt = p; true }
                m.addOnCameraIdleListener { idleTick++ }
                map = m
            }
        }
    }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            map?.cameraPosition?.let { c ->
                c.target?.let { t -> vm.camera = Triple(t.latitude, t.longitude, c.zoom) }
            }
            // Leaving the tab while resumed: wind the view down in order before destroying it.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    val nowSnapshot = vm.nowWind.toMap()
    LaunchedEffect(style, spots, nowSnapshot) {
        style?.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(toFeatures(style, spots, nowSnapshot))
    }
    LaunchedEffect(map, spots, idleTick) {
        val m = map ?: return@LaunchedEffect
        val b = m.projection.visibleRegion.latLngBounds
        val centre = b.center
        m.locationComponent.takeIf { it.isLocationComponentActivated }?.lastKnownLocation
            ?.let { vm.myLocation = it.latitude to it.longitude }
        // Only spots on screen, nearest the centre first, so one request covers what is visible.
        vm.refreshNow(
            spots.filter { b.contains(LatLng(it.lat, it.lon)) }
                .sortedBy { (it.lat - centre.latitude).let { d -> d * d } + (it.lon - centre.longitude).let { d -> d * d } }
        )
    }
    LaunchedEffect(style, granted) {
        val m = map
        val st = style
        // Follow the GPS only on first open; afterwards keep wherever the user left the map.
        if (m != null && st != null && granted) enableLocation(ctx, m, st, follow = vm.camera == null)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        vm.osmStatus?.let {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 4.dp,
                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
            ) { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge) }
        }

        val peek = peekId?.let { id -> spots.firstOrNull { it.id == id } }
        if (peek != null) {
            SpotPeek(
                vm, peek,
                onOpen = { openSpot(peek.id) },
                onLog = { onLogAt(peek.id) },
                onClose = { peekId = null },
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
            )
        }

        if (peek == null) Column(
            Modifier.align(Alignment.BottomEnd).padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExtendedFloatingActionButton(
                onClick = {
                    map?.projection?.visibleRegion?.latLngBounds?.let { b ->
                        vm.loadOsm(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
                    }
                },
                icon = { Icon(Icons.Filled.TravelExplore, contentDescription = null) },
                text = { Text("Find spots here") },
            )
            FloatingActionButton(onClick = {
                val m = map
                val st = style
                if (!granted) {
                    permission.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    )
                } else if (m != null && st != null) {
                    enableLocation(ctx, m, st, follow = true)
                    m.locationComponent.lastKnownLocation?.let { l ->
                        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(l.latitude, l.longitude), 11.0))
                    }
                }
            }) { Icon(Icons.Filled.MyLocation, contentDescription = "My location") }
        }
    }

    newSpotAt?.let { at ->
        var name by remember(at) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newSpotAt = null },
            title = { Text("Add a spot here") },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text("Spot name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val s = vm.newSpot(name.trim(), at.latitude, at.longitude)
                        newSpotAt = null
                        openSpot(s.id)
                    },
                ) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { newSpotAt = null }) { Text("Cancel") } },
        )
    }
}

/** Summary card shown over the map when a spot is tapped. */
@Composable
fun SpotPeek(vm: MainViewModel, spot: Spot, onOpen: () -> Unit, onLog: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val w = vm.nowWind[spot.id]
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WindBadge(w?.speedKn, w?.dirDeg, 56.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(spot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (w?.speedKn == null) "Loading wind…"
                        else "${fmtKn(w.speedKn)} kn, gusts ${fmtKn(w.gustKn)}" + (w.dirDeg?.let { " · ${compass(it)}" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val rating = w?.dirDeg?.let { d -> spot.seaBearing?.let { shoreRating(d, it) } }
                    val bits = listOfNotNull(
                        vm.distanceTo(spot)?.let(::fmtKm),
                        rating?.label,
                        w?.speedKn?.let { kn ->
                            rankKites(vm.kites, vm.sessions, kn).firstOrNull { it.score != null && it.score >= 50 }
                                ?.let { "Take the ${it.kite.name}" }
                        },
                    )
                    if (bits.isNotEmpty()) {
                        Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = if (rating?.caution == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            }
            Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Forecast") }
                OutlinedButton(onClick = onLog, modifier = Modifier.weight(1f)) { Text("Log session") }
            }
        }
    }
}
