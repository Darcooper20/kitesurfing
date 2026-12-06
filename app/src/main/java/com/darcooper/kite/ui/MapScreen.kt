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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Remove
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.ImageSource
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
private const val WIND_SRC = "wind"
private const val WIND_LAYER = "wind-wash"
private const val SHADOW_SRC = "shadow"
private const val SHADOW_LAYER = "shadow-wash"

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
    return "badge-$kn-${dir ?: "x"}-${Units.speed}"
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

/**
 * The map. Normally it shows spots and the wind layer. With [pick] set it becomes a location
 * picker: the map is dragged under a fixed crosshair and [onPicked] gets the centre. With
 * [pickBearing] as well, the map is held still on the spot and an arrow is turned to face the sea.
 */
@Composable
fun MapScreen(
    vm: MainViewModel,
    onOpenSpot: (String) -> Unit,
    onLogAt: (String) -> Unit,
    pick: Spot? = null,
    onPicked: (Double, Double) -> Unit = { _, _ -> },
    onPickCancel: () -> Unit = {},
    pickBearing: Boolean = false,
    onBearingPicked: (Int) -> Unit = {},
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val spots = vm.spots
    val openSpot by rememberUpdatedState(onOpenSpot)
    val picking = pick != null

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var granted by remember { mutableStateOf(hasLocationPermission(ctx)) }
    var newSpotAt by remember { mutableStateOf<LatLng?>(null) }
    var peekId by remember { mutableStateOf<String?>(null) }
    // True while a new spot is being placed under the crosshair.
    var adding by remember { mutableStateOf(false) }
    // Bumped whenever the camera settles, to refresh what depends on the visible area.
    var idleTick by remember { mutableStateOf(0) }
    var moving by remember { mutableStateOf(false) }
    var screenField by remember { mutableStateOf<ScreenField?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r.values.any { it }
    }
    LaunchedEffect(Unit) {
        if (!granted && !picking) {
            permission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    val mapView = remember {
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { m ->
                val (lat, lon, zoom) = pick?.let { Triple(it.lat, it.lon, 14.0) } ?: vm.camera ?: DEFAULT_CENTRE
                m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()
                if (pickBearing) {
                    // The arrow is turned by dragging, so the map itself must hold still, north up.
                    m.uiSettings.setAllGesturesEnabled(false)
                    m.uiSettings.isCompassEnabled = false
                }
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
                    if (picking) return@addOnMapClickListener false
                    val pt: PointF = m.projection.toScreenLocation(p)
                    // A finger is fatter than a marker, so search a box around the tap.
                    val box = RectF(pt.x - 28, pt.y - 28, pt.x + 28, pt.y + 28)
                    val hit = m.queryRenderedFeatures(box, LAYER_CIRCLE).firstOrNull()
                    peekId = hit?.getStringProperty("id")
                    hit != null
                }
                m.addOnMapLongClickListener { p -> if (!picking) newSpotAt = p; true }
                m.addOnCameraMoveStartedListener { moving = true }
                m.addOnCameraIdleListener { moving = false; idleTick++ }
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
            if (!picking) map?.cameraPosition?.let { c ->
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
    LaunchedEffect(map, spots, idleTick, vm.windLayerOn) {
        val m = map ?: return@LaunchedEffect
        val b = m.projection.visibleRegion.latLngBounds
        val centre = b.center
        m.locationComponent.takeIf { it.isLocationComponentActivated }?.lastKnownLocation
            ?.let { vm.myLocation = it.latitude to it.longitude }
        if (picking) return@LaunchedEffect
        // Only spots on screen, nearest the centre first, so one request covers what is visible.
        vm.refreshNow(
            spots.filter { b.contains(LatLng(it.lat, it.lon)) }
                .sortedBy { (it.lat - centre.latitude).let { d -> d * d } + (it.lon - centre.longitude).let { d -> d * d } }
        )
        vm.loadWindGrid(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
    }
    // Wind shadow follows the map, the wind layer's hour and any direction set by hand.
    LaunchedEffect(map, idleTick, vm.shadowOn, vm.shadowManualDir, vm.windField) {
        val m = map ?: return@LaunchedEffect
        if (picking) return@LaunchedEffect
        val b = m.projection.visibleRegion.latLngBounds
        vm.loadShadow(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast, m.cameraPosition.zoom)
    }
    val shadow = if (vm.shadowOn && !picking) vm.shadow else null
    LaunchedEffect(style, shadow) {
        val st = style ?: return@LaunchedEffect
        if (shadow == null) {
            st.getLayer(SHADOW_LAYER)?.setProperties(PropertyFactory.visibility(Property.NONE))
            return@LaunchedEffect
        }
        val g = shadow.grid
        val quad = LatLngQuad(LatLng(g.north, g.west), LatLng(g.north, g.east), LatLng(g.south, g.east), LatLng(g.south, g.west))
        val bmp = shadowBitmap(shadow.mask)
        val src = st.getSourceAs<ImageSource>(SHADOW_SRC)
        if (src == null) {
            st.addSource(ImageSource(SHADOW_SRC, quad, bmp))
            st.addLayerBelow(RasterLayer(SHADOW_LAYER, SHADOW_SRC), LAYER_CIRCLE)
        } else {
            src.setImage(bmp)
            src.setCoordinates(quad)
            st.getLayer(SHADOW_LAYER)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
        }
    }
    var suggested by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pick?.id, pickBearing) {
        if (pickBearing && pick != null && pick.seaBearing == null) suggested = vm.shoreFixFor(pick.lat, pick.lon)?.seaBearing
    }

    // Wind layer: a colour wash inside the map (under the markers) plus streaks drawn on top.
    val field = if (vm.windLayerOn && !picking) vm.windField else null
    LaunchedEffect(style, field) {
        val st = style ?: return@LaunchedEffect
        if (field == null) {
            st.getLayer(WIND_LAYER)?.setProperties(PropertyFactory.visibility(Property.NONE))
            return@LaunchedEffect
        }
        val g = field.grid
        val quad = LatLngQuad(
            LatLng(g.north, g.west), LatLng(g.north, g.east), LatLng(g.south, g.east), LatLng(g.south, g.west),
        )
        val bmp = windFieldBitmap(field)
        val src = st.getSourceAs<ImageSource>(WIND_SRC)
        if (src == null) {
            st.addSource(ImageSource(WIND_SRC, quad, bmp))
            st.addLayerBelow(RasterLayer(WIND_LAYER, WIND_SRC), LAYER_CIRCLE)
        } else {
            src.setImage(bmp)
            src.setCoordinates(quad)
            st.getLayer(WIND_LAYER)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
        }
    }
    LaunchedEffect(map, field, idleTick) {
        val m = map
        screenField = if (m == null || field == null || m.width <= 0f) null else {
            val w = m.width; val h = m.height
            ScreenField.build(field, m.cameraPosition.bearing) { fx, fy ->
                val ll = m.projection.fromScreenLocation(PointF(fx * w, fy * h))
                ll.latitude to ll.longitude
            }
        }
    }

    LaunchedEffect(style, granted) {
        val m = map
        val st = style
        // Follow the GPS only on first open; afterwards keep wherever the user left the map.
        if (m != null && st != null && granted) enableLocation(ctx, m, st, follow = vm.camera == null && !picking)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // Streaks are in screen space, so they are hidden while the map is being dragged.
        val sf = screenField
        if (sf != null && !moving) WindParticles(sf, Modifier.fillMaxSize())

        if (pickBearing) {
            BearingOverlay(
                name = pick!!.name,
                initial = pick.seaBearing,
                suggested = suggested,
                onZoom = { by -> map?.animateCamera(CameraUpdateFactory.zoomBy(by)) },
                onSet = onBearingPicked,
                onCancel = onPickCancel,
            )
            return@Box
        }
        if (picking) {
            PickOverlay(
                name = pick!!.name,
                onSet = { map?.cameraPosition?.target?.let { onPicked(it.latitude, it.longitude) } },
                onCancel = onPickCancel,
            )
            return@Box
        }

        if (adding) {
            PickOverlay(
                name = "", title = "Add a spot",
                hint = "Drag and zoom the map until the crosshair is on the launch, then name it.",
                setLabel = "Add spot here",
                onSet = { map?.cameraPosition?.target?.let { newSpotAt = it }; adding = false },
                onCancel = { adding = false },
            )
            return@Box
        }

        Column(Modifier.align(Alignment.TopStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.windLayerOn) WindLegend()
            vm.osmStatus?.let {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp) {
                    Text(it, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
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
        } else {
            Column(Modifier.align(Alignment.BottomCenter).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.align(Alignment.End), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallFloatingActionButton(
                        onClick = { vm.windLayerOn = !vm.windLayerOn; idleTick++ },
                        containerColor = if (vm.windLayerOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (vm.windLayerOn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    ) { Icon(Icons.Filled.Air, contentDescription = "Wind layer") }
                    SmallFloatingActionButton(onClick = { peekId = null; adding = true }) {
                        Icon(Icons.Filled.AddLocationAlt, contentDescription = "Add a spot")
                    }
                    SmallFloatingActionButton(
                        onClick = { vm.shadowOn = !vm.shadowOn },
                        containerColor = if (vm.shadowOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (vm.shadowOn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    ) { Icon(Icons.Filled.Terrain, contentDescription = "Wind shadow") }
                    SmallFloatingActionButton(
                        onClick = {
                            map?.projection?.visibleRegion?.latLngBounds?.let { b ->
                                vm.loadOsm(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
                            }
                        },
                    ) { Icon(Icons.Filled.TravelExplore, contentDescription = "Find OpenStreetMap spots here") }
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
                if (vm.shadowOn) ShadowBar(vm)
                if (vm.windLayerOn) WindTimeBar(vm.windHoursAhead, { vm.windHoursAhead = it }, vm.windLayerStatus)
            }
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

/** Crosshair and controls shown while a spot is being repositioned. */
@Composable
fun PickOverlay(
    name: String, onSet: () -> Unit, onCancel: () -> Unit,
    title: String = "Move $name",
    hint: String = "Drag and zoom the map until the crosshair is on the launch.",
    setLabel: String = "Set location",
) {
    Box(Modifier.fillMaxSize()) {
        val ring = MaterialTheme.colorScheme.primary
        Canvas(Modifier.align(Alignment.Center).size(56.dp)) {
            val c = center
            val r = size.minDimension / 2
            drawCircle(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f), r * 0.62f, style = Stroke(5.dp.toPx()))
            drawCircle(ring, r * 0.62f, style = Stroke(2.5.dp.toPx()))
            listOf(Offset(0f, -1f), Offset(0f, 1f), Offset(-1f, 0f), Offset(1f, 0f)).forEach { d ->
                drawLine(ring, Offset(c.x + d.x * r * 0.3f, c.y + d.y * r * 0.3f), Offset(c.x + d.x * r, c.y + d.y * r), 2.5.dp.toPx())
            }
            drawCircle(ring, 2.5.dp.toPx())
        }
        Surface(
            Modifier.align(Alignment.TopCenter).padding(12.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hint, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(52.dp),
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) { Text("Cancel") }
            Button(onClick = onSet, modifier = Modifier.weight(1f).height(52.dp)) { Text(setLabel) }
        }
    }
}

/**
 * Sets which way a beach faces. The spot sits at the centre of a north-up map; dragging anywhere
 * swings the arrow round it, and the shaded half shows the side treated as sea.
 */
@Composable
fun BearingOverlay(
    name: String, initial: Int?, onZoom: (Double) -> Unit, onSet: (Int) -> Unit, onCancel: () -> Unit, suggested: Int? = null,
) {
    var bearing by remember { mutableStateOf(initial) }
    var touched by remember { mutableStateOf(false) }
    // A direction worked out from terrain data is offered until the arrow is dragged.
    LaunchedEffect(suggested) { if (suggested != null && bearing == null && !touched) bearing = (suggested / 5.0).roundToInt() * 5 % 360 }
    val usingSuggestion = suggested != null && !touched && initial == null
    val sea = androidx.compose.ui.graphics.Color(0xFF2979B8)
    val arrow = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                fun update(p: Offset) {
                    val dx = p.x - size.width / 2f
                    val dy = p.y - size.height / 2f
                    // Ignore touches right on the centre, where the angle is meaningless.
                    if (dx * dx + dy * dy < 24.dp.toPx() * 24.dp.toPx()) return
                    val deg = Math.toDegrees(kotlin.math.atan2(dx.toDouble(), -dy.toDouble()))
                    bearing = (((deg + 360) % 360 / 5).roundToInt() * 5) % 360
                    touched = true
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    update(down.position)
                    do {
                        val e = awaitPointerEvent()
                        e.changes.firstOrNull()?.let { update(it.position); it.consume() }
                    } while (e.changes.any { it.pressed })
                }
            }
        ) {
            val c = center
            val r = 120.dp.toPx()
            val b = bearing
            if (b != null) {
                // Compose angles start at 3 o'clock; bearings start at 12.
                drawArc(sea.copy(alpha = 0.28f), b - 180f, 180f, true, Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(r * 2, r * 2))
                val a = Math.toRadians(b - 90.0)
                val tip = Offset(c.x + (r * kotlin.math.cos(a)).toFloat(), c.y + (r * kotlin.math.sin(a)).toFloat())
                drawLine(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f), c, tip, 8.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(arrow, c, tip, 4.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f), 17.dp.toPx(), tip)
                drawCircle(arrow, 14.dp.toPx(), tip)
            }
            drawCircle(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f), r, style = Stroke(1.5.dp.toPx()))
            drawCircle(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f), 8.dp.toPx())
            drawCircle(androidx.compose.ui.graphics.Color.White, 5.dp.toPx())
        }
        Surface(
            Modifier.align(Alignment.TopCenter).padding(12.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Which way does $name face?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (usingSuggestion) "Suggested from terrain data. Check it against the map and drag the arrow if it is off."
                        else "Drag the arrow so it points straight out to sea. The blue half is the water.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Text(bearing?.let { "${compass(it.toDouble())}\n$it°" } ?: "–", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallFloatingActionButton(onClick = { onZoom(1.0) }) { Icon(Icons.Filled.Add, "Zoom in") }
            SmallFloatingActionButton(onClick = { onZoom(-1.0) }) { Icon(Icons.Filled.Remove, "Zoom out") }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(52.dp),
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) { Text("Cancel") }
            Button(onClick = { bearing?.let(onSet) }, enabled = bearing != null, modifier = Modifier.weight(1f).height(52.dp)) { Text("Set direction") }
        }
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
                        else "${fmtKn(w.speedKn)} ${Units.speed}, gusts ${fmtKn(w.gustKn)}" + (w.dirDeg?.let { " · ${compass(it)}" } ?: ""),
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

/** Shaded picture of sheltered water: stronger shelter is darker. Land is left clear. */
fun shadowBitmap(mask: com.darcooper.kite.domain.ShadowMask): android.graphics.Bitmap {
    val px = IntArray(mask.w * mask.h) { i ->
        val s = mask.strength[i]
        if (s <= 0f) 0 else {
            val a = (40 + 150 * s).toInt().coerceIn(0, 255)
            // Premultiplied purple, readable over blue water and over the wind colours.
            (a shl 24) or ((0x5A * a / 255) shl 16) or ((0x1E * a / 255) shl 8) or (0x82 * a / 255)
        }
    }
    return android.graphics.Bitmap.createBitmap(px, mask.w, mask.h, android.graphics.Bitmap.Config.ARGB_8888)
}

/** Direction control and status for the wind shadow layer. */
@Composable
fun ShadowBar(vm: MainViewModel, modifier: Modifier = Modifier) {
    val manual = vm.shadowManualDir
    val shown = vm.shadow?.windFromDeg
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Wind shadow" + ((manual ?: shown)?.let { " · from ${compass(it.toDouble())} $it°" } ?: ""),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                    Text(
                        vm.shadowStatus ?: if (manual == null) "Following the wind layer. Purple water is sheltered by high ground upwind."
                        else "Direction set by hand. Purple water is sheltered by high ground upwind.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    )
                }
                TextButton(onClick = { vm.shadowManualDir = if (manual == null) (shown ?: 180) else null }) {
                    Text(if (manual == null) "Set by hand" else "Follow wind")
                }
            }
            if (manual != null) {
                androidx.compose.material3.Slider(
                    manual.toFloat(), { vm.shadowManualDir = ((it / 5).roundToInt() * 5) % 360 }, valueRange = 0f..355f,
                )
            }
            Text("Estimate from ground height only. Buildings, trees and gusts rolling off hills are not modelled.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
