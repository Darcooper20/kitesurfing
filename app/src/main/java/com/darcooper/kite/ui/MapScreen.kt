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
import org.maplibre.android.style.layers.CircleLayer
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

private fun toFeatures(spots: List<Spot>): FeatureCollection =
    FeatureCollection.fromFeatures(spots.map { s ->
        Feature.fromGeometry(Point.fromLngLat(s.lon, s.lat)).apply {
            addStringProperty("id", s.id)
            addStringProperty("name", s.name)
            addStringProperty("src", s.source)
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
fun MapScreen(vm: MainViewModel, onOpenSpot: (String) -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val spots = vm.spots
    val openSpot by rememberUpdatedState(onOpenSpot)

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var granted by remember { mutableStateOf(hasLocationPermission(ctx)) }
    var newSpotAt by remember { mutableStateOf<LatLng?>(null) }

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
                    st.addSource(GeoJsonSource(SRC, toFeatures(emptyList())))
                    st.addLayer(
                        CircleLayer(LAYER_CIRCLE, SRC).withProperties(
                            PropertyFactory.circleRadius(7f),
                            PropertyFactory.circleColor(
                                Expression.match(
                                    Expression.get("src"),
                                    Expression.literal(Spot.SOURCE_USER), Expression.color(Color.parseColor("#E65100")),
                                    Expression.literal(Spot.SOURCE_OSM), Expression.color(Color.parseColor("#2E7D32")),
                                    Expression.color(Color.parseColor("#0B6E99")),
                                )
                            ),
                            PropertyFactory.circleStrokeColor(Color.WHITE),
                            PropertyFactory.circleStrokeWidth(2f),
                        )
                    )
                    st.addLayer(
                        SymbolLayer(LAYER_LABEL, SRC).withProperties(
                            PropertyFactory.textField(Expression.get("name")),
                            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                            PropertyFactory.textSize(12f),
                            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                            PropertyFactory.textOffset(arrayOf(0f, 0.9f)),
                            PropertyFactory.textHaloColor(Color.WHITE),
                            PropertyFactory.textHaloWidth(1.5f),
                            PropertyFactory.textOptional(true),
                        )
                    )
                    style = st
                }
                m.addOnMapClickListener { p ->
                    val pt: PointF = m.projection.toScreenLocation(p)
                    // A finger is fatter than a 7 px dot, so search a box around the tap.
                    val box = RectF(pt.x - 28, pt.y - 28, pt.x + 28, pt.y + 28)
                    val hit = m.queryRenderedFeatures(box, LAYER_CIRCLE).firstOrNull()
                    hit?.getStringProperty("id")?.let { openSpot(it) }
                    hit != null
                }
                m.addOnMapLongClickListener { p -> newSpotAt = p; true }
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

    LaunchedEffect(style, spots) {
        style?.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(toFeatures(spots))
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
                tonalElevation = 3.dp,
                shadowElevation = 3.dp,
                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
            ) { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
        }

        Column(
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
