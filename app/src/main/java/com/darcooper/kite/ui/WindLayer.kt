package com.darcooper.kite.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darcooper.kite.domain.WindField
import com.darcooper.kite.domain.windColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Opacity of the colour wash, 0..255. Low enough to keep the map readable underneath. */
private const val WASH_ALPHA = 0x8C

/** Colour image of one quantity for the map. Cells with no value, and dry cells for rain, stay clear. */
fun washBitmap(field: com.darcooper.kite.domain.ScalarField, mode: com.darcooper.kite.domain.Wash, scale: Int = 12): Bitmap {
    val g = field.grid
    val w = (g.nx - 1) * scale
    val h = (g.ny - 1) * scale
    val px = IntArray(w * h)
    for (y in 0 until h) {
        val lat = g.north - (y + 0.5) / h * (g.north - g.south)
        for (x in 0 until w) {
            val lon = g.west + (x + 0.5) / w * (g.east - g.west)
            val v = field.sample(lat, lon) ?: continue
            val c: Long = when (mode) {
                com.darcooper.kite.domain.Wash.RAIN -> com.darcooper.kite.domain.rainColor(v) ?: continue
                com.darcooper.kite.domain.Wash.WAVE -> com.darcooper.kite.domain.waveColor(v)
                else -> windColor(v)
            }
            // The plain colour. Android multiplies it by the opacity itself; doing it here as well would darken it twice.
            px[y * w + x] = (WASH_ALPHA shl 24) or (c.toInt() and 0xFFFFFF)
        }
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * Wind as seen on screen: velocity in dp per second (x right, y down) on a coarse lattice,
 * rebuilt whenever the camera settles. Null entries are outside the loaded field.
 */
class ScreenField(val cols: Int, val rows: Int, val vx: FloatArray, val vy: FloatArray, val known: BooleanArray) {
    fun at(fx: Float, fy: Float): Pair<Float, Float>? {
        val cx = (fx * (cols - 1)).coerceIn(0f, cols - 1.001f)
        val cy = (fy * (rows - 1)).coerceIn(0f, rows - 1.001f)
        val x0 = cx.toInt(); val y0 = cy.toInt()
        val i00 = y0 * cols + x0; val i10 = i00 + 1; val i01 = i00 + cols; val i11 = i01 + 1
        if (!known[i00] || !known[i10] || !known[i01] || !known[i11]) return null
        val tx = cx - x0; val ty = cy - y0
        fun mix(a: FloatArray) = (a[i00] * (1 - tx) + a[i10] * tx) * (1 - ty) + (a[i01] * (1 - tx) + a[i11] * tx) * ty
        return mix(vx) to mix(vy)
    }

    companion object {
        /** How fast streaks travel: dp per second for each knot of wind. */
        const val DP_PER_SEC_PER_KN = 10f

        /**
         * Samples [field] on a screen lattice. [toLatLon] maps a screen fraction (0..1, 0..1) to
         * latitude and longitude; [bearingDeg] is the map's rotation.
         */
        fun build(field: WindField, bearingDeg: Double, cols: Int = 14, rows: Int = 24, toLatLon: (Float, Float) -> Pair<Double, Double>): ScreenField {
            val vx = FloatArray(cols * rows); val vy = FloatArray(cols * rows); val known = BooleanArray(cols * rows)
            val b = Math.toRadians(bearingDeg)
            for (r in 0 until rows) for (c in 0 until cols) {
                val (lat, lon) = toLatLon(c / (cols - 1f), r / (rows - 1f))
                val uv = field.sample(lat, lon) ?: continue
                // East/north to screen right/down, then undo the map's rotation.
                val ex = uv.first; val sy = -uv.second
                val i = r * cols + c
                vx[i] = ((ex * cos(b) + sy * sin(b)) * DP_PER_SEC_PER_KN).toFloat()
                vy[i] = ((-ex * sin(b) + sy * cos(b)) * DP_PER_SEC_PER_KN).toFloat()
                known[i] = true
            }
            return ScreenField(cols, rows, vx, vy, known)
        }
    }
}

/** Positions and ages of the animated streaks, in screen fractions. */
class Particles(val n: Int = 420, seed: Int = 7) {
    private val rnd = Random(seed)
    val x = FloatArray(n) { rnd.nextFloat() }
    val y = FloatArray(n) { rnd.nextFloat() }
    val age = FloatArray(n) { rnd.nextFloat() * LIFE }

    /** Moves every streak along the wind for [dt] seconds; ones that leave or expire respawn. */
    fun step(field: ScreenField, dt: Float, widthDp: Float, heightDp: Float) {
        for (i in 0 until n) {
            val v = field.at(x[i], y[i])
            age[i] += dt
            if (v == null || age[i] > LIFE || x[i] !in 0f..1f || y[i] !in 0f..1f) {
                x[i] = rnd.nextFloat(); y[i] = rnd.nextFloat(); age[i] = 0f
                continue
            }
            x[i] += v.first * dt / widthDp
            y[i] += v.second * dt / heightDp
        }
    }

    companion object { const val LIFE = 2.6f }
}

/**
 * Animated streaks that travel downwind over the map. Their speed and length are proportional
 * to the wind speed: a 30 kn streak moves three times as fast as a 10 kn one. Touches pass straight through to the map below.
 */
@Composable
fun WindParticles(field: ScreenField, modifier: Modifier = Modifier, particles: Particles = remember { Particles() }, animate: Boolean = true) {
    var frame by remember { mutableLongStateOf(0L) }
    var size by remember { mutableStateOf(Offset.Zero) }
    // The loop runs for as long as the layer is shown. It reads the latest field each frame
    // rather than restarting when the field changes, so a new field never stalls the motion.
    val current by rememberUpdatedState(field)
    if (animate) {
        LaunchedEffect(Unit) {
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                    last = now
                    if (size.x > 0) particles.step(current, dt, size.x, size.y)
                    frame = now
                }
            }
        }
    }
    Canvas(modifier) {
        frame // redraw every frame
        val wDp = this.size.width / density
        val hDp = this.size.height / density
        size = Offset(wDp, hDp)
        val stroke = 1.8.dp.toPx()
        for (i in 0 until particles.n) {
            val v = field.at(particles.x[i], particles.y[i]) ?: continue
            val speed = sqrt(v.first * v.first + v.second * v.second)
            if (speed < 1f) continue
            // Fade in and out over the streak's life so respawns do not pop.
            val life = particles.age[i] / Particles.LIFE
            val fade = (if (life < 0.2f) life / 0.2f else if (life > 0.75f) (1 - life) / 0.25f else 1f).coerceIn(0f, 1f)
            val head = Offset(particles.x[i] * this.size.width, particles.y[i] * this.size.height)
            // The tail is where the streak was a moment ago. It fades out towards the tail and
            // ends in a bright head, so the direction of travel reads even in a still frame.
            // Length is capped so strong wind does not turn the map into a wall of lines; speed is not.
            val k = TRAIL_SEC * density * minOf(1f, MAX_TRAIL_DP / (speed * TRAIL_SEC))
            val tail = Offset(head.x - v.first * k, head.y - v.second * k)
            drawLine(
                Brush.linearGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.9f * fade)), tail, head),
                tail, head, stroke, StrokeCap.Round,
            )
            drawCircle(Color.White.copy(alpha = fade), stroke * 0.95f, head)
        }
    }
}

/** Seconds of travel a streak's tail covers: stronger wind gives a longer streak. */
private const val TRAIL_SEC = 0.26f
private const val MAX_TRAIL_DP = 46f

/** Colour key for the wind layer. */
@Composable
fun WindLegend(modifier: Modifier = Modifier, mode: com.darcooper.kite.domain.Wash = com.darcooper.kite.domain.Wash.WIND) {
    if (mode == com.darcooper.kite.domain.Wash.RAIN || mode == com.darcooper.kite.domain.Wash.WAVE) {
        val rain = mode == com.darcooper.kite.domain.Wash.RAIN
        val stops = if (rain) listOf(0.3, 1.0, 2.5, 6.0, 12.0) else listOf(0.2, 0.5, 0.8, 1.2, 2.0, 3.0, 5.0)
        val labels = if (rain) listOf("0.1", "0.5", "1.5", "4", "10 mm/h") else listOf("0", "0.3", "0.6", "1", "1.5", "2.5", "4 m")
        Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
            contentColor = MaterialTheme.colorScheme.onSurface) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(mode.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                stops.forEachIndexed { i, v ->
                    val c = if (rain) com.darcooper.kite.domain.rainColor(v)!! else com.darcooper.kite.domain.waveColor(v)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.width(22.dp).height(8.dp)) { drawRoundRect(Color(c), cornerRadius = CornerRadius(4.dp.toPx())) }
                        Text(labels[i], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
        return
    }
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            val dim = MaterialTheme.colorScheme.onSurfaceVariant
            Canvas(Modifier.width(150.dp).height(26.dp)) {
                val barH = 8.dp.toPx()
                val stops = (0..40 step 2).map { Color(windColor(it.toDouble())) }
                drawRoundRect(Brush.horizontalGradient(stops), size = androidx.compose.ui.geometry.Size(size.width, barH), cornerRadius = CornerRadius(barH / 2))
                val p = textPaint(dim.toArgb(), 9.5.dp.toPx())
                listOf(0, 10, 20, 30, 40).forEach { kn ->
                    val x = (kn / 40f * size.width).coerceIn(6.dp.toPx(), size.width - 8.dp.toPx())
                    drawLabel(if (kn == 40) "40 kn" else kn.toString(), if (kn == 40) x - 6.dp.toPx() else x, barH + 10.dp.toPx(), p)
                }
            }
        }
    }
}

/** When the hour that is [hoursAhead] of now starts, on the clock in [zone]. Hours are whole in Greenwich, as they are for the wind that is drawn. */
internal fun hourLabel(hoursAhead: Int, nowMs: Long, zone: ZoneId = ZoneId.systemDefault(), pattern: String = "EEE d MMM HH:mm"): String =
    DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH).format(Instant.ofEpochMilli((nowMs / 3_600_000 + hoursAhead) * 3_600_000).atZone(zone))

/**
 * True when the map at [lon] is so far east or west of the phone's zone that its clocks must read
 * something else. Judged by the sun, with two and a half hours to spare for borders and daylight saving.
 */
fun farFromPhone(lon: Double, nowMs: Long, phone: ZoneId = ZoneId.systemDefault()): Boolean {
    val day = 24 * 60L
    val apart = Math.floorMod(Math.round(lon * 4) - phone.rules.getOffset(Instant.ofEpochMilli(nowMs)).totalSeconds / 60, day)
    return minOf(apart, day - apart) > 150
}

/** Scrubs the wind layer forward in time. */
@Composable
fun WindTimeBar(
    hoursAhead: Int, onChange: (Int) -> Unit, status: String?, modifier: Modifier = Modifier,
    playing: Boolean = false, onPlay: (() -> Unit)? = null, nowMs: Long = System.currentTimeMillis(),
    /** The map shows a place with other clocks, so the bar says that the time is the phone's. */
    far: Boolean = false,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp) {
        Column {
        // Loading or a fault. It can be long, so it has the full width.
        if (status != null) Text(status, Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(start = if (onPlay != null) 2.dp else 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onPlay != null) {
                androidx.compose.material3.IconButton(onClick = onPlay) {
                    androidx.compose.material3.Icon(
                        if (playing) androidx.compose.material.icons.Icons.Filled.Pause else androidx.compose.material.icons.Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play the forecast",
                    )
                }
            }
            Column(Modifier.width(124.dp)) {
                Text(if (hoursAhead == 0) "Now" else hourLabel(hoursAhead, nowMs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(when {
                    hoursAhead == 0 -> "Current wind"
                    hoursAhead < 48 -> "+$hoursAhead h"
                    hoursAhead <= 120 -> "+${hoursAhead / 24} d ${hoursAhead % 24} h"
                    else -> "+${hoursAhead / 24} d" + if (far) " trend" else ", trend only"
                } + if (far && hoursAhead > 0) ", your time" else "", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            val pos = WIND_STEPS.indexOfLast { it <= hoursAhead }.coerceAtLeast(0)
            Slider(pos.toFloat(), { onChange(WIND_STEPS[it.roundToInt().coerceIn(0, WIND_STEPS.lastIndex)]) },
                valueRange = 0f..WIND_STEPS.lastIndex.toFloat(), modifier = Modifier.weight(1f))
        }
        }
    }
}

/**
 * The wind layer runs as far as the spot forecast. Fourteen UTC days are loaded and the current
 * day is already part used, so the last usable hour is 13 days ahead.
 */
const val MAX_HOURS_AHEAD = (com.darcooper.kite.data.OpenMeteo.FORECAST_DAYS - 1) * 24

/** Slider stops in hours ahead: every hour for two days, then every three hours. */
val WIND_STEPS: List<Int> = (0..48).toList() + (51..MAX_HOURS_AHEAD step 3)
