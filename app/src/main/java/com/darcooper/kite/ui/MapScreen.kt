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
import androidx.compose.foundation.layout.widthIn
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
import com.darcooper.kite.domain.kiteFor
import com.darcooper.kite.domain.shoreRating
import com.darcooper.kite.domain.stationKind
import com.darcooper.kite.domain.stationSource
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.FilterChip
import com.darcooper.kite.data.MapMarker
import com.darcooper.kite.domain.Wash
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import org.maplibre.android.geometry.LatLngBounds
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

/** Used when the street map cannot be reached, so that spots, badges and wind still show. It has no lettering: that comes from the same server. */
private const val PLAIN_STYLE =
    """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#1B3A4B"}}]}"""
private const val SRC = "spots"
private const val LAYER_CIRCLE = "spots-circle"
private const val LAYER_LABEL = "spots-label"
private const val WIND_SRC = "wind"
private const val WIND_LAYER = "wind-wash"
private const val SHADOW_SRC = "shadow"
private const val SHADOW_LAYER = "shadow-wash"
private const val SAT_SRC = "satellite"
private const val SAT_LAYER = "satellite-raster"
private const val RADAR_SRC = "radar"
private const val RADAR_LAYER = "radar-raster"
private const val CLUSTER_LAYER = "spots-cluster"
private const val CLUSTER_COUNT = "spots-cluster-count"
private const val STATION_SRC = "stations"
private const val STATION_LAYER = "stations-icon"
private const val MARK_SRC = "marks"
private const val MARK_LAYER = "marks-icon"
private const val PROBE_SRC = "probe"
private const val PROBE_LAYER = "probe-ring"
/** The first of the app's own markers to be drawn. The colour layers go under it, or they would dull the markers. */
private const val LOWEST_MARKERS = STATION_LAYER

/**
 * Satellite imagery: Esri World Imagery. Esri asks for attribution, which the map shows while
 * the layer is on. Its terms for use outside Esri's own software are not clear cut, so this is
 * for personal use only; swap the URL if that ever needs to change.
 */
private const val SAT_TILES = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"

/** Spots closer together than this on screen merge into one count bubble when zoomed out. */
private const val CLUSTER_MAX_ZOOM = 7

// Port Phillip Bay, used until a GPS fix arrives.
private val DEFAULT_CENTRE = Triple(-37.95, 144.95, 8.5)

private fun hasLocationPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** Sizes on the screen in dp, the same on every phone. */
private const val BADGE_DP = 40
private const val STATION_DP = 36
private const val MARK_DP = 30

/** A map icon of [dp] on this phone's screen. It carries the screen's density, which is how the map knows its size. */
fun mapIcon(ctx: Context, dp: Int, draw: (Int) -> android.graphics.Bitmap): android.graphics.Bitmap {
    val m = ctx.resources.displayMetrics
    return draw((dp * m.density).roundToInt()).apply { density = m.densityDpi }
}

/** Badge image id for a wind reading. Direction is bucketed to 10 degrees to limit images. */
private fun badgeId(w: NowWind?, tint: Int?): String {
    val kn = w?.speedKn?.roundToInt() ?: return "badge-none"
    val dir = w.dirDeg?.let { (it / 10).roundToInt() * 10 % 360 }
    return "badge-$kn-${dir ?: "x"}-${Units.speed}-${tint ?: "w"}"
}

/** Badge colours when badges show suitability: go, marginal, no, and blowing out to sea. */
const val TINT_GO = 0xFF3DDC84.toInt()
const val TINT_MAYBE = 0xFFF6C445.toInt()
const val TINT_NO = 0xFF7A8690.toInt()
const val TINT_DANGER = 0xFFE8453C.toInt()

/**
 * Colour for a spot's badge from the rider's own wind range and the directions that work at the
 * spot. With [atSec] also from whether it is light there then, and with the spot's own [outlook]
 * from thunderstorms, rain and the spot's tide limit, by the rules of its page.
 */
fun rideTint(w: NowWind?, spot: Spot, range: com.darcooper.kite.domain.RideRange, atSec: Long? = null, outlook: com.darcooper.kite.data.Brief? = null): Int? {
    val kn = w?.speedKn ?: return null
    // Red for wind that blows out to sea, unless the spot's own list says that direction works here.
    val offshore = w.dirDeg != null && spot.seaBearing != null && shoreRating(w.dirDeg, spot.seaBearing).caution &&
        com.darcooper.kite.domain.directionWorks(w.dirDeg, spot.seaBearing, spot.dirMask) != true
    if (offshore && kn >= range.lowKn * 0.6) return TINT_DANGER
    if (atSec != null && com.darcooper.kite.domain.besidesWind(spot, outlook, atSec * 1000, atSec * 1000)?.second == true) return TINT_NO
    val isDay = atSec?.let { if (com.darcooper.kite.domain.daylightLeftSec(spot.lat, spot.lon, it) >= com.darcooper.kite.domain.MIN_LIGHT_MIN * 60) 1 else 0 }
    val code = if (atSec == null) null else outlook?.run { weatherCode.getOrNull(com.darcooper.kite.domain.indexForEpoch(times, utcOffsetSec, atSec * 1000)) }
    val score = com.darcooper.kite.domain.hourScore(kn, w.gustKn, w.dirDeg, spot.seaBearing, isDay, code, range, spot.dirMask)
    return when {
        score >= 70 -> TINT_GO
        score > 0 -> TINT_MAYBE
        else -> TINT_NO
    }
}

/** Builds the marker features and makes sure every badge image they use exists in the style. */
private fun toFeatures(
    ctx: Context, style: Style?, spots: List<Spot>, now: Map<String, NowWind>, tintFor: ((Spot, NowWind?) -> Int?)? = null,
): FeatureCollection =
    FeatureCollection.fromFeatures(spots.map { s ->
        val w = now[s.id]
        val tint = tintFor?.invoke(s, w)
        val id = badgeId(w, tint)
        if (style != null && style.getImage(id) == null) {
            val dir = w?.dirDeg?.let { (it / 10).roundToInt() * 10 % 360 }
            style.addImage(id, mapIcon(ctx, BADGE_DP) { px -> windBadgeBitmap(w?.speedKn?.roundToInt(), dir, px, tint) })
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
    /** Set while the map is only being used to choose a spot: the text of the banner. Tapping a spot then offers one button, which calls [onLogAt]. */
    chooseFor: String? = null,
    onChooseCancel: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val spots = vm.spots
    val openSpot by rememberUpdatedState(onOpenSpot)
    val picking = pick != null

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var granted by remember { mutableStateOf(hasLocationPermission(ctx)) }
    var newSpotAt by rememberSaveable { mutableStateOf<LatLng?>(null) }
    var peekId by remember { mutableStateOf<String?>(null) }
    // True while a new spot is being placed under the crosshair.
    var adding by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<MainViewModel.Probe?>(null) }
    var stationPeek by remember { mutableStateOf<com.darcooper.kite.data.Observation?>(null) }
    var markerPeek by remember { mutableStateOf<com.darcooper.kite.data.MapMarker?>(null) }
    var offlineStatus by remember { mutableStateOf<String?>(null) }
    val vmNow by rememberUpdatedState(vm)
    // Bumped whenever the camera settles, to refresh what depends on the visible area.
    var idleTick by remember { mutableStateOf(0) }
    var moving by remember { mutableStateOf(false) }
    var screenField by remember { mutableStateOf<ScreenField?>(null) }

    // True when the street map could not be loaded and the plain background stands in for it.
    var plain by remember { mutableStateOf(false) }
    var askedByButton by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r.values.any { it }
        // After two refusals Android answers no without asking, and the button would seem broken.
        if (!granted && askedByButton) android.widget.Toast.makeText(ctx, "Location is off for Kite. You can allow it in Android's app settings.", android.widget.Toast.LENGTH_LONG).show()
        askedByButton = false
    }
    LaunchedEffect(Unit) {
        if (!granted && !picking && !vm.settings.askedLocation) {
            vm.updateSettings(vm.settings.copy(askedLocation = true))
            permission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    var retryStreets by remember { mutableStateOf({}) }
    val mapView = remember {
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { m ->
                val (lat, lon, zoom) = pick?.let { Triple(it.lat, it.lon, 14.0) } ?: vm.mapStart ?: DEFAULT_CENTRE
                m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()
                // Their place is under the time bar, where nobody can read them: MapCredit says it instead.
                m.uiSettings.isLogoEnabled = false
                m.uiSettings.isAttributionEnabled = false
                if (pickBearing) {
                    // The arrow is turned by dragging, so the map itself must hold still, north up.
                    m.uiSettings.setAllGesturesEnabled(false)
                    m.uiSettings.isCompassEnabled = false
                }
                fun install(st: Style, lettering: Boolean) {
                    // Satellite goes in first so everything else draws over it.
                    st.addSource(RasterSource(SAT_SRC, TileSet("2.1.0", SAT_TILES).apply { maxZoom = 19f }, 256))
                    st.addLayer(RasterLayer(SAT_LAYER, SAT_SRC).withProperties(PropertyFactory.visibility(Property.NONE)))

                    st.addSource(GeoJsonSource(STATION_SRC, FeatureCollection.fromFeatures(emptyList())))
                    st.addLayer(
                        SymbolLayer(STATION_LAYER, STATION_SRC).withProperties(
                            PropertyFactory.iconImage(Expression.get("icon")),
                            PropertyFactory.iconAllowOverlap(true),
                            PropertyFactory.iconIgnorePlacement(true),
                        )
                    )
                    MapMarker.TYPES.forEach { (type, _) -> st.addImage("mark-$type", mapIcon(ctx, MARK_DP) { px -> markerBitmap(type, px) }) }
                    st.addSource(GeoJsonSource(MARK_SRC, FeatureCollection.fromFeatures(emptyList())))
                    st.addLayer(
                        SymbolLayer(MARK_LAYER, MARK_SRC).withProperties(
                            PropertyFactory.iconImage(Expression.get("icon")),
                            PropertyFactory.iconAllowOverlap(true),
                            PropertyFactory.iconIgnorePlacement(true),
                        ).apply { minZoom = 9f }
                    )
                    st.addSource(GeoJsonSource(PROBE_SRC, FeatureCollection.fromFeatures(emptyList())))
                    st.addLayer(
                        CircleLayer(PROBE_LAYER, PROBE_SRC).withProperties(
                            PropertyFactory.circleRadius(7f),
                            PropertyFactory.circleColor(Color.TRANSPARENT),
                            PropertyFactory.circleStrokeColor(Color.WHITE),
                            PropertyFactory.circleStrokeWidth(3f),
                        )
                    )

                    // Spots merge into count bubbles when the map is zoomed far out.
                    st.addSource(
                        GeoJsonSource(
                            SRC, FeatureCollection.fromFeatures(emptyList()),
                            GeoJsonOptions().withCluster(true).withClusterMaxZoom(CLUSTER_MAX_ZOOM).withClusterRadius(42),
                        )
                    )
                    st.addLayer(
                        CircleLayer(CLUSTER_LAYER, SRC).withProperties(
                            PropertyFactory.circleRadius(17f),
                            PropertyFactory.circleColor(Color.parseColor("#12222E")),
                            PropertyFactory.circleStrokeColor(Color.parseColor("#4FC3F7")),
                            PropertyFactory.circleStrokeWidth(2.5f),
                        ).apply { setFilter(Expression.has("point_count")) }
                    )
                    // A missing font would hold back the badges of the same source, so without the server there is no text at all.
                    if (lettering) st.addLayer(
                        SymbolLayer(CLUSTER_COUNT, SRC).withProperties(
                            PropertyFactory.textField(Expression.toString(Expression.get("point_count"))),
                            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                            PropertyFactory.textSize(13f),
                            PropertyFactory.textColor(Color.WHITE),
                            PropertyFactory.textAllowOverlap(true),
                            PropertyFactory.textIgnorePlacement(true),
                        ).apply { setFilter(Expression.has("point_count")) }
                    )
                    st.addLayer(
                        SymbolLayer(LAYER_CIRCLE, SRC).withProperties(
                            PropertyFactory.iconImage(Expression.get("icon")),
                            PropertyFactory.iconAllowOverlap(true),
                            PropertyFactory.iconIgnorePlacement(true),
                        ).apply { setFilter(Expression.not(Expression.has("point_count"))) }
                    )
                    if (lettering) st.addLayer(
                        SymbolLayer(LAYER_LABEL, SRC).withProperties(
                            PropertyFactory.textField(Expression.get("name")),
                            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                            PropertyFactory.textSize(12f),
                            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                            PropertyFactory.textOffset(arrayOf(0f, 1.7f)),
                            PropertyFactory.textHaloColor(Color.WHITE),
                            PropertyFactory.textHaloWidth(1.5f),
                            PropertyFactory.textOptional(true),
                        ).apply { minZoom = 8f; setFilter(Expression.not(Expression.has("point_count"))) }
                    )
                    style = st
                }
                m.setStyle(Style.Builder().fromUri(STYLE_URL)) { install(it, lettering = true) }
                addOnDidFailLoadingMapListener {
                    // Handed on, because the map library is still in the middle of reporting this.
                    post { if (style == null && !isDestroyed) { plain = true; m.setStyle(Style.Builder().fromJson(PLAIN_STYLE)) { install(it, lettering = false) } } }
                }
                retryStreets = { style = null; plain = false; m.setStyle(Style.Builder().fromUri(STYLE_URL)) { install(it, lettering = true) } }
                m.addOnMapClickListener { p ->
                    if (picking) return@addOnMapClickListener false
                    val pt: PointF = m.projection.toScreenLocation(p)
                    // A finger is fatter than a marker, so search a box around the tap.
                    val near = 12 * ctx.resources.displayMetrics.density
                    val box = RectF(pt.x - near, pt.y - near, pt.x + near, pt.y + near)
                    val hit = m.queryRenderedFeatures(box, LAYER_CIRCLE).firstOrNull()
                    peekId = hit?.getStringProperty("id")
                    stationPeek = null; markerPeek = null; probe = null; layersOpen = false
                    if (hit != null) return@addOnMapClickListener true
                    // A count bubble: zoom in until it breaks apart.
                    if (m.queryRenderedFeatures(box, CLUSTER_LAYER).isNotEmpty()) {
                        m.animateCamera(CameraUpdateFactory.newLatLngZoom(p, m.cameraPosition.zoom + 2))
                        return@addOnMapClickListener true
                    }
                    m.queryRenderedFeatures(box, MARK_LAYER).firstOrNull()?.getStringProperty("id")?.let { id ->
                        markerPeek = vmNow.markers.firstOrNull { it.id == id }
                        return@addOnMapClickListener true
                    }
                    m.queryRenderedFeatures(box, STATION_LAYER).firstOrNull()?.getStringProperty("id")?.let { id ->
                        stationPeek = vmNow.stations.firstOrNull { it.stationId == id }
                        return@addOnMapClickListener true
                    }
                    // Open water or land: read the wind layer at that point.
                    probe = if (vmNow.windLayerOn) vmNow.probe(p.latitude, p.longitude) else null
                    probe != null
                }
                m.addOnMapLongClickListener { p -> if (!picking) newSpotAt = p; true }
                m.addOnCameraMoveStartedListener { moving = true }
                m.addOnCameraIdleListener { moving = false; idleTick++ }
                map = m
            }
        }
    }

    DisposableEffect(lifecycle) {
        fun keepCamera() {
            if (!picking) map?.cameraPosition?.let { c -> c.target?.let { t -> vm.camera = Triple(t.latitude, t.longitude, c.zoom) } }
        }
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                // Android may end the app any time from here on.
                Lifecycle.Event.ON_STOP -> { keepCamera(); mapView.onStop() }
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            keepCamera()
            // Leaving the tab while resumed: wind the view down in order before destroying it.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Badges follow the time slider: with the wind layer on and a future hour chosen they show
    // the forecast for that hour. Otherwise the current wind.
    val hoursAhead = vm.windHoursAhead
    val later = vm.windLayerOn && hoursAhead > 0
    val current = vm.windsNow()
    val nowSnapshot by remember(current, later, spots) {
        androidx.compose.runtime.derivedStateOf { badgeWinds(current, spots, if (later) vm::windAhead else null) }
    }
    val byRideable = vm.badgesByRideable
    val shownSec = if (later) vm.windEpochHour * 3600 else vm.nowMs / 1000
    val outlooks = vm.briefs.toMap()
    LaunchedEffect(style, spots, nowSnapshot, outlooks, byRideable, vm.rideRange, vm.kites, vm.sessions, Units.speed, vm.refreshKey, hoursAhead) {
        val tint: ((Spot, NowWind?) -> Int?)? = if (byRideable) { s, w -> rideTint(w, s, vm.rangeAt(s.id), shownSec, outlooks[s.id]) } else null
        style?.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(toFeatures(ctx, style, spots, nowSnapshot, tint))
    }
    val stations = if (vm.stationsOn && !picking) vm.stations else emptyList()
    LaunchedEffect(style, stations, Units.speed) {
        val st = style ?: return@LaunchedEffect
        st.getSourceAs<GeoJsonSource>(STATION_SRC)?.setGeoJson(FeatureCollection.fromFeatures(stations.map { o ->
            val kn = o.windKn?.roundToInt()
            val dir = o.dirDeg?.let { (it / 10).roundToInt() * 10 % 360 }
            val id = "station-$kn-${dir ?: "x"}-${Units.speed}"
            if (st.getImage(id) == null) st.addImage(id, mapIcon(ctx, STATION_DP) { px -> stationBadgeBitmap(kn, dir, px) })
            Feature.fromGeometry(Point.fromLngLat(o.lon, o.lat)).apply { addStringProperty("id", o.stationId); addStringProperty("icon", id) }
        }))
    }
    val marks = vm.markers
    LaunchedEffect(style, marks) {
        style?.getSourceAs<GeoJsonSource>(MARK_SRC)?.setGeoJson(FeatureCollection.fromFeatures(marks.map { k ->
            Feature.fromGeometry(Point.fromLngLat(k.lon, k.lat)).apply { addStringProperty("id", k.id); addStringProperty("icon", "mark-${k.type}") }
        }))
    }
    LaunchedEffect(style, probe) {
        style?.getSourceAs<GeoJsonSource>(PROBE_SRC)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(probe?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) }))
        )
    }
    // The reading follows the time slider.
    LaunchedEffect(vm.windField) { probe = probe?.let { vm.probe(it.lat, it.lon) } }
    // The imagery comes from another server, so it also stands in for a street map that did not load.
    val imagery = vm.satelliteOn || plain
    LaunchedEffect(style, imagery) {
        style?.getLayer(SAT_LAYER)?.setProperties(PropertyFactory.visibility(if (imagery) Property.VISIBLE else Property.NONE))
    }
    // Rain radar: the tile address changes with every picture, so the source is rebuilt.
    val radar = if (vm.radarOn) vm.radarFrame else null
    LaunchedEffect(style, radar?.tiles) {
        val st = style ?: return@LaunchedEffect
        st.getLayer(RADAR_LAYER)?.let { st.removeLayer(it) }
        st.getSource(RADAR_SRC)?.let { st.removeSource(it) }
        if (radar != null) {
            st.addSource(RasterSource(RADAR_SRC, TileSet("2.1.0", radar.tiles).apply { maxZoom = com.darcooper.kite.data.RainViewer.MAX_ZOOM.toFloat() }, 256))
            st.addLayerAbove(RasterLayer(RADAR_LAYER, RADAR_SRC).withProperties(PropertyFactory.rasterOpacity(0.7f)), SAT_LAYER)
        }
    }
    LaunchedEffect(idleTick, vm.radarOn, vm.refreshKey) { vm.loadRadar() }
    // Play: step the forecast forward until the end, then stop.
    LaunchedEffect(playing) {
        while (playing) {
            kotlinx.coroutines.delay(850)
            val i = WIND_STEPS.indexOfLast { it <= vm.windHoursAhead }
            if (i >= WIND_STEPS.lastIndex) { playing = false; vm.windHoursAhead = 0 } else vm.windHoursAhead = WIND_STEPS[i + 1]
        }
    }
    LaunchedEffect(map, spots, idleTick, vm.windLayerOn, vm.washMode, vm.stationsOn, vm.refreshKey) {
        val m = map ?: return@LaunchedEffect
        val b = m.projection.visibleRegion.latLngBounds
        m.locationComponent.takeIf { it.isLocationComponentActivated }?.lastKnownLocation
            ?.let { vm.myLocation = it.latitude to it.longitude }
        if (picking) return@LaunchedEffect
        vm.refreshNow(onScreen(spots, b))
        vm.loadWindGrid(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
        vm.loadStations(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast, m.cameraPosition.zoom)
    }
    // The forecast of the spots themselves, for a later hour and for the thunderstorms: of the one whose card is open first.
    LaunchedEffect(map, spots, idleTick, later, hoursAhead > 48, peekId, vm.refreshKey) {
        val m = map ?: return@LaunchedEffect
        if (!picking) vm.loadBriefs(spots.filter { it.id == peekId } + onScreen(spots, m.projection.visibleRegion.latLngBounds), if (later) hoursAhead else 0)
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
            st.addLayerBelow(RasterLayer(SHADOW_LAYER, SHADOW_SRC), LOWEST_MARKERS)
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
    val wash = if (vm.windLayerOn && !picking) vm.wash else null
    val washMode = vm.washMode
    LaunchedEffect(style, field, wash, washMode) {
        val st = style ?: return@LaunchedEffect
        if (field == null || wash == null) {
            st.getLayer(WIND_LAYER)?.setProperties(PropertyFactory.visibility(Property.NONE))
            return@LaunchedEffect
        }
        val g = wash.grid
        val quad = LatLngQuad(
            LatLng(g.north, g.west), LatLng(g.north, g.east), LatLng(g.south, g.east), LatLng(g.south, g.west),
        )
        val bmp = washBitmap(wash, washMode)
        val src = st.getSourceAs<ImageSource>(WIND_SRC)
        if (src == null) {
            st.addSource(ImageSource(WIND_SRC, quad, bmp))
            st.addLayerBelow(RasterLayer(WIND_LAYER, WIND_SRC), LOWEST_MARKERS)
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
                name = "", title = "Add a spot or marker",
                hint = "Drag and zoom the map until the crosshair is on the place.",
                setLabel = "Add here",
                onSet = { map?.cameraPosition?.target?.let { newSpotAt = it }; adding = false },
                onCancel = { adding = false },
            )
            return@Box
        }

        Column(Modifier.align(Alignment.TopStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (chooseFor != null) ChooseBanner(chooseFor, onChooseCancel)
            if (vm.windLayerOn) WindLegend(mode = vm.washMode)
            if (vm.radarOn) RadarNote(vm.radarFrame?.epochSec, vm.radarStatus, nowMs = vm.nowMs)
            if (vm.badgesByRideable) RideLegend()
            if (plain) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp) {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("The street map did not load. Spots and wind still work.", Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = retryStreets) { Text("Try again") }
                }
            }
            MapCredit(streets = !plain, imagery = imagery)
            vm.osmStatus?.let {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp) {
                    Text(it, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        val peek = peekId?.let { id -> spots.firstOrNull { it.id == id } }
        val bottom = Modifier.align(Alignment.BottomCenter).padding(12.dp)
        val timeBar: @Composable () -> Unit = {
            if (vm.windLayerOn) WindTimeBar(vm.windHoursAhead, { playing = false; vm.windHoursAhead = it }, vm.windLayerStatus,
                playing = playing, onPlay = { playing = !playing }, nowMs = vm.nowMs,
                far = remember(map, idleTick) { map?.cameraPosition?.target?.let { farFromPhone(it.longitude, vm.nowMs) } == true })
        }
        when {
            // The slider stays above the card, so the card can be watched while the time is moved. With the
            // phone held sideways the two keep to the right, clear of the legend.
            peek != null -> Column(Modifier.align(Alignment.BottomEnd).padding(12.dp).widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                timeBar()
                SpotPeek(
                    vm, peek,
                    onOpen = { openSpot(peek.id) },
                    onLog = { onLogAt(peek.id) },
                    onClose = { peekId = null },
                    hoursAhead = if (later) hoursAhead else 0,
                    forecast = if (later) nowSnapshot[peek.id] else null,
                    offTheMap = later && vm.ownWindAhead(peek) == null,
                    chooseLabel = if (chooseFor != null) "Use this spot" else null,
                )
            }
            stationPeek != null -> StationPeek(stationPeek!!, onClose = { stationPeek = null }, modifier = bottom)
            markerPeek != null -> MarkerPeek(
                markerPeek!!, onClose = { markerPeek = null },
                onDelete = { markerPeek?.let { vm.deleteMarker(it.id) }; markerPeek = null }, modifier = bottom,
            )
            layersOpen -> LayersPanel(
                vm, status = listOfNotNull(vm.osmStatus, offlineStatus).lastOrNull(),
                onClose = { layersOpen = false },
                onFindOsm = {
                    map?.projection?.visibleRegion?.latLngBounds?.let { b ->
                        vm.loadOsm(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
                    }
                },
                onSaveOffline = {
                    val m = map
                    if (m != null) {
                        if (m.cameraPosition.zoom < 9) offlineStatus = "Zoom in to a beach or bay first: the area on screen is too large to save."
                        else runCatching {
                            OfflineMaps.save(ctx, STYLE_URL, m.projection.visibleRegion.latLngBounds, m.cameraPosition.zoom) { offlineStatus = it }
                        }.onFailure { offlineStatus = "Offline maps are not available: ${it.message}" }
                    }
                },
                onClearOffline = { runCatching { OfflineMaps.clear(ctx) { offlineStatus = it } } },
                onRedraw = { idleTick++ },
                modifier = bottom,
            )
            // As wide as the screen even without the slider, or the buttons would stand in the middle.
            else -> Column(bottom.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.align(Alignment.End), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallFloatingActionButton(onClick = { probe = null; layersOpen = true }) {
                        Icon(Icons.Filled.Layers, contentDescription = "Map layers")
                    }
                    SmallFloatingActionButton(onClick = { peekId = null; probe = null; adding = true }) {
                        Icon(Icons.Filled.AddLocationAlt, contentDescription = "Add a spot or marker")
                    }
                    FloatingActionButton(onClick = {
                        val m = map
                        val st = style
                        if (!granted) {
                            askedByButton = true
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
                probe?.let { ProbeCard(it, vm.windHoursAhead, onClose = { probe = null }) }
                if (vm.shadowOn) ShadowBar(vm)
                timeBar()
            }
        }
    }

    newSpotAt?.let { at ->
        var name by rememberSaveable(at) { mutableStateOf("") }
        // "spot" or one of the marker types.
        var kind by rememberSaveable(at) { mutableStateOf("spot") }
        AlertDialog(
            onDismissRequest = { newSpotAt = null }, properties = FORM_DIALOG,
            title = { Text("Add to the map") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(kind == "spot", { kind = "spot" }, { Text("Kite spot") })
                        MapMarker.TYPES.forEach { (t, label) -> FilterChip(kind == t, { kind = t }, { Text(label) }) }
                    }
                    OutlinedTextField(name, { name = it }, singleLine = kind == "spot",
                        label = { Text(if (kind == "spot") "Spot name" else "Note (what and where)") })
                    if (kind != "spot") {
                        Text("Your own note, shown when zoomed in. Not an official zone: check local rules.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() || kind != "spot",
                    onClick = {
                        if (kind == "spot") {
                            val sp = vm.newSpot(name.trim(), at.latitude, at.longitude)
                            newSpotAt = null
                            openSpot(sp.id)
                        } else {
                            vm.addMarker(at.latitude, at.longitude, kind, name)
                            newSpotAt = null
                        }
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
fun SpotPeek(
    vm: MainViewModel, spot: Spot, onOpen: () -> Unit, onLog: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    /** Hours ahead the card describes. 0 means the current wind. */
    hoursAhead: Int = 0,
    /** The forecast for that hour, when [hoursAhead] is above 0. Null means there is none yet. */
    forecast: NowWind? = null,
    /** Whether [forecast] comes from the map's wind, not from the spot's own forecast. */
    offTheMap: Boolean = false,
    /** When set, the card offers this one button (calling [onLog]) instead of Forecast and Log session. */
    chooseLabel: String? = null,
) {
    val future = hoursAhead > 0
    val w = if (future) forecast else vm.windNow(spot)
    // A later hour is a full one, as it is for the wind.
    val at = if (future) (vm.nowMs / 3_600_000 + hoursAhead) * 3_600_000 else vm.nowMs
    val outlook = vm.briefs[spot.id]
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
                    if (future) {
                        Text(peekTimeLabel(hoursAhead, vm.nowMs, com.darcooper.kite.domain.spotZone(vm.nowWind[spot.id]?.utcOffsetSec, at)), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    Text(
                        if (w?.speedKn == null) (if (future) "No forecast here for this hour yet" else if (vm.nowFailed != null) "The current wind did not load." else "Loading wind…")
                        else "${fmtKn(w.speedKn)} ${Units.speed}, gusts ${fmtKn(w.gustKn)}" + (w.dirDeg?.let { " · ${compass(it)}" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (offTheMap && w?.speedKn != null) {
                        Text("Read off the map's wind, which is coarse on a coast. The spot's own forecast is not loaded yet.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // Not of use when a spot is only being chosen.
                    if (w?.speedKn != null && chooseLabel == null) com.darcooper.kite.domain.besidesWind(spot, outlook, at, vm.nowMs)?.let { (line, out) ->
                        Text(line, style = MaterialTheme.typography.bodySmall, color = if (out) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val rating = com.darcooper.kite.domain.dirNote(w?.dirDeg, spot.seaBearing, spot.dirMask)
                    val bits = listOfNotNull(
                        vm.distanceTo(spot)?.let(::fmtKm),
                        rating?.text,
                        // Not "take": which kite is right for a whole window is told on the spot's own page.
                        w?.speedKn?.takeIf { rideTint(w, spot, vm.rangeAt(spot.id), at / 1000, outlook).let { it == TINT_GO || it == TINT_MAYBE } }
                            ?.let { kiteFor(vm.kites, vm.sessions, it, spotId = spot.id) }?.let { "Suits your ${it.name}" },
                    )
                    if (bits.isNotEmpty()) {
                        Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = if (rating?.caution == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            }
            Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (chooseLabel != null) {
                    Button(onClick = onLog, modifier = Modifier.weight(1f)) { Text(chooseLabel) }
                } else {
                    Button(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Forecast") }
                    OutlinedButton(onClick = onLog, modifier = Modifier.weight(1f)) { Text("Log session") }
                }
            }
        }
    }
}

/** Shaded picture of sheltered water: stronger shelter is darker. Land is left clear. */
fun shadowBitmap(mask: com.darcooper.kite.domain.ShadowMask): android.graphics.Bitmap {
    val px = IntArray(mask.w * mask.h) { i ->
        val s = mask.strength[i]
        if (s <= 0f) 0 else {
            // Purple, readable over blue water and over the wind colours. Android multiplies it by the opacity itself.
            ((40 + 150 * s).toInt().coerceIn(0, 255) shl 24) or 0x5A1E82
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

/** Key for badges coloured by suitability. */
@Composable
fun RideLegend(modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(TINT_GO to "Go", TINT_MAYBE to "Marginal", TINT_NO to "No", TINT_DANGER to "Offshore").forEach { (c, l) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Canvas(Modifier.size(10.dp)) { drawCircle(androidx.compose.ui.graphics.Color(c)) }
                    Text(l, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/** The wind layer's reading at a tapped point. */
@Composable
fun ProbeCard(p: MainViewModel.Probe, hoursAhead: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            WindBadge(p.speedKn, p.dirDeg, 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${fmtKn(p.speedKn)} ${Units.speed} ${compass(p.dirDeg)}" + (p.gustKn?.let { " · gusts ${fmtKn(it)}" } ?: ""),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        if (hoursAhead == 0) "Forecast for now" else "Forecast +$hoursAhead h",
                        p.rainMm?.takeIf { it >= 0.1 }?.let { "rain %.1f mm/h".format(it) },
                        p.waveM?.let { "waves %.1f m".format(it) },
                        "%.3f, %.3f".format(p.lat, p.lon),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
        }
    }
}

/** A weather station's latest reading. */
@Composable
fun StationPeek(o: com.darcooper.kite.data.Observation, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 8.dp) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            WindBadge(o.windKn, o.dirDeg, 52.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(o.stationName + (if (stationSource(o.stationId) == o.stationId) " (${o.stationId})" else ""), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${fmtKn(o.windKn)} ${Units.speed}" + (o.gustKn?.let { ", gusts ${fmtKn(it)}" } ?: "") + (o.dirDeg?.let { " · ${compass(it)}" } ?: " · variable"))
                Text("Measured ${fmtAge(System.currentTimeMillis() - o.epochSec * 1000)}" + (o.tempC?.let { " · ${fmtTemp(it)} °${Units.temp}" } ?: "") + " · ${stationKind(o.stationId)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
        }
    }
}

/** One of the user's own markers. */
@Composable
fun MarkerPeek(k: MapMarker, onClose: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    var asking by rememberSaveable(k.id) { mutableStateOf(false) }
    if (asking) ConfirmDialog("Delete this marker?", "Its note goes with it.", yes = "Delete it", onYes = onDelete, onNo = { asking = false })
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 8.dp) {
        Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(MapMarker.label(k.type), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(k.note.ifBlank { "No note" }, style = MaterialTheme.typography.bodyMedium)
                Text("Your own marker", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { asking = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
        }
    }
}

/** Everything that can be switched on the map, in one place. */
@Composable
fun LayersPanel(
    vm: MainViewModel, status: String?, onClose: () -> Unit, onFindOsm: () -> Unit, onSaveOffline: () -> Unit,
    onClearOffline: () -> Unit, onRedraw: () -> Unit, modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 8.dp) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 12.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Map layers", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            }
            Text("Colour the map by", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!vm.windLayerOn, { vm.windLayerOn = false; onRedraw() }, { Text("Off") })
                Wash.entries.forEach { w ->
                    FilterChip(vm.windLayerOn && vm.washMode == w, { vm.windLayerOn = true; vm.washMode = w; onRedraw() }, { Text(w.label) })
                }
            }
            Text("Streaks always show average wind. Waves cover 7 days; the rest 13.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            @Composable
            fun row(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) = SwitchRow(title, sub, on, Modifier.padding(end = 8.dp), set)
            row("Rain radar", "Measured rain from the last few minutes, where radar exists. Not a forecast. Needs signal.", vm.radarOn) { vm.radarOn = it }
            row("Satellite", "Aerial imagery instead of the street map. Needs signal.", vm.satelliteOn) { vm.satelliteOn = it }
            row("Rideable badges", "Green, amber or grey for your wind range. Grey also in the dark, before a thunderstorm and when the tide is too low. Red when it blows out to sea.", vm.badgesByRideable) { vm.badgesByRideable = it }
            row("Weather stations", "Measured wind at airports and coastal stations, as square badges." +
                (vm.mapStationsFailed?.let { " They did not load here: ${it.trimEnd('.')}." } ?: ""), vm.stationsOn) { vm.stationsOn = it; onRedraw() }
            row("Wind shadow", "Water sheltered by high ground upwind. Experimental.", vm.shadowOn) { vm.shadowOn = it }
            Row(Modifier.padding(end = 8.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onFindOsm, modifier = Modifier.weight(1f)) { Text("Find OSM spots", maxLines = 1) }
                OutlinedButton(onClick = onSaveOffline, modifier = Modifier.weight(1f)) { Text("Save area offline", maxLines = 1) }
            }
            var clearing by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { clearing = true }) { Text("Delete saved offline areas") }
            if (clearing) ConfirmDialog("Delete all saved areas?", "They have to be downloaded again before the map works without a signal.",
                yes = "Delete them", no = "Keep them", onYes = { clearing = false; onClearOffline() }, onNo = { clearing = false })
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
        }
    }
}

/** When the radar picture was taken, with the credit RainViewer asks for. */
@Composable
fun RadarNote(epochSec: Long?, status: String?, modifier: Modifier = Modifier, nowMs: Long = System.currentTimeMillis()) {
    val text = when {
        epochSec != null -> {
            val mins = ((nowMs / 1000 - epochSec) / 60).coerceAtLeast(0)
            val at = java.time.Instant.ofEpochSecond(epochSec).atZone(java.time.ZoneId.systemDefault())
            "Radar %02d:%02d (%d min ago) · RainViewer".format(at.hour, at.minute, mins)
        }
        else -> status ?: "Radar · RainViewer"
    }
    Text(text, modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White)
}

/** Whose map this is. The free street map and the imagery both ask for it in plain sight. */
@Composable
fun MapCredit(streets: Boolean, imagery: Boolean) = Text(
    listOfNotNull(
        "© OpenStreetMap contributors · OpenFreeMap © OpenMapTiles".takeIf { streets },
        "Imagery: Powered by Esri. Sources: Esri, Maxar, Earthstar Geographics".takeIf { imagery },
    ).joinToString("\n"),
    Modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White,
)

/** Shown across the map while it is being used to choose a spot. */
@Composable
fun ChooseBanner(text: String, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

/**
 * "Forecast · Sat 14:00 (+26 h)": tells the reader the card is not showing the current wind. The hour is
 * the spot's own ([zone]), and "there" is added where that is not the hour on the phone.
 */
fun peekTimeLabel(
    hoursAhead: Int, nowMs: Long = System.currentTimeMillis(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), phone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
): String {
    val at = java.time.Instant.ofEpochMilli(nowMs + hoursAhead * 3_600_000L)
    val there = if (zone.rules.getOffset(at) != phone.rules.getOffset(at)) " there" else ""
    return "Forecast · ${hourLabel(hoursAhead, nowMs, zone, "EEE HH:mm")}$there (+$hoursAhead h)"
}

/** Only spots on screen, nearest the centre first, so one request covers what is visible. */
private fun onScreen(spots: List<Spot>, b: LatLngBounds): List<Spot> {
    val c = b.center
    return spots.filter { b.contains(LatLng(it.lat, it.lon)) }.sortedBy { s -> (s.lat - c.latitude).let { it * it } + (s.lon - c.longitude).let { it * it } }
}

/**
 * The wind each spot's badge shows: [now], or with [later] (a future hour is chosen) what that
 * gives for it. A spot it gives nothing for keeps no value, rather than showing the current wind
 * against a future time.
 */
fun badgeWinds(now: Map<String, NowWind>, spots: List<Spot>, later: ((Spot) -> NowWind?)?): Map<String, NowWind> {
    if (later == null) return now
    return spots.mapNotNull { s -> later(s)?.let { s.id to it } }.toMap()
}
