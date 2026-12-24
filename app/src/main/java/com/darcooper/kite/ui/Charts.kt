package com.darcooper.kite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.darcooper.kite.domain.DirMark
import com.darcooper.kite.domain.ForecastKind
import com.darcooper.kite.domain.ForecastPoint
import com.darcooper.kite.domain.Readout
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.axisStep
import com.darcooper.kite.domain.axisTop
import com.darcooper.kite.domain.knTo
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.KiteRange
import com.darcooper.kite.data.TideTable
import com.darcooper.kite.domain.celsiusTo
import com.darcooper.kite.domain.clockOf
import com.darcooper.kite.domain.isThunder
import com.darcooper.kite.domain.tideLevelAt
import com.darcooper.kite.domain.dayLabel
import com.darcooper.kite.domain.hourOf
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.directionWorks
import com.darcooper.kite.domain.sectorAt
import com.darcooper.kite.domain.sectorRuns
import com.darcooper.kite.domain.tideEvents
import com.darcooper.kite.domain.timeLabelAt
import com.darcooper.kite.domain.windColor
import android.graphics.Paint
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The sea side of a beach, and the land side, wherever a compass shows which way a beach faces. */
val SEA_BLUE = Color(0xFF2979B8)
val LAND_SAND = Color(0xFFC9A66B)

/**
 * Compass showing where the wind comes from and, when the beach bearing is known,
 * which half is sea (blue) and which is land (sand). A spot's own list of working
 * directions ([dirMask]) is the green band inside the ring.
 */
@Composable
fun CompassDial(windFrom: Double?, kn: Double?, seaBearing: Int?, size: Dp = 124.dp, dirMask: Int? = null) {
    val onSurface = MaterialTheme.colorScheme.onSurfaceVariant
    val ring = MaterialTheme.colorScheme.outline
    val sea = SEA_BLUE
    val land = LAND_SAND
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        val ringR = r * 0.80f
        val stroke = r * 0.09f
        if (seaBearing != null) {
            // Compose angles start at 3 o'clock; compass bearings start at 12.
            val start = seaBearing - 90f - 90f
            val box = Size(ringR * 2, ringR * 2)
            val tl = Offset(center.x - ringR, center.y - ringR)
            drawArc(sea, start, 180f, false, tl, box, style = Stroke(stroke, cap = StrokeCap.Butt))
            drawArc(land, start + 180f, 180f, false, tl, box, style = Stroke(stroke, cap = StrokeCap.Butt))
        } else {
            drawCircle(ring, ringR, style = Stroke(stroke))
        }
        if (dirMask != null) {
            val bandR = ringR - stroke * 1.15f
            sectorRuns(dirMask).forEach { (first, n) ->
                drawArc(WORKS_GREEN, first * 22.5f - 11.25f - 90f, n * 22.5f, false, Offset(center.x - bandR, center.y - bandR),
                    Size(bandR * 2, bandR * 2), style = Stroke(stroke * 0.75f, cap = StrokeCap.Butt))
            }
        }
        val p = textPaint(onSurface.toArgb(), r * 0.2f, bold = true)
        listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (l, deg) ->
            val a = Math.toRadians(deg - 90)
            drawLabel(l, center.x + (r * 0.95f * cos(a)).toFloat(), center.y + (r * 0.95f * sin(a)).toFloat(), p)
        }
        if (windFrom != null) drawWindArrow(windFrom.toFloat(), center, ringR * 1.25f, Color(windColor(kn)))
    }
}

private class GridRow(val label: String, val height: Dp)

/** Hours shown every hour before the table switches to every third hour. */
const val HOURLY_SPAN = 72

/** Rain less likely than this, in percent, or lighter than this, in mm, leaves its cell of the table empty. */
const val RAIN_SHOWN_PCT = 20
const val RAIN_SHOWN_MM = 0.1

/**
 * Which hourly indices become table columns: daylight hours only, every hour for the first
 * three days and every third hour after that, so two weeks stay scrollable.
 */
fun forecastColumns(times: List<String>, now: Int): List<Int> =
    (now until times.size).filter { i ->
        val h = hourOf(times[i])
        h in 6..21 && (i - now < HOURLY_SPAN || h % 3 == 0)
    }

/** One day of the long-range outlook, from daylight hours of one model. */
class DayOutlook(val label: String, val typicalKn: Double, val peakKn: Double, val dirDeg: Double?)

/** A day of the table: its first and last column, and the date. A day with only a column or two has no room for all of it. */
data class DayHead(val from: Int, val to: Int, val label: String)

fun dayHeads(times: List<String>, cols: List<Int>): List<DayHead> =
    cols.indices.groupBy { times[cols[it]].take(10) }.values.map { c ->
        val day = dayLabel(times[cols[c.first()]])
        DayHead(c.first(), c.last(), if (c.size >= 3) day else day.take(3))
    }

/** What stands over a column of the table: "08", or "08:30" where the hours start at half past. */
fun hourHead(isoLocal: String): String = clockOf(isoLocal).removeSuffix(":00")

/** The columns, each [w] wide, that show in a window of [view] scrolled by [scroll]. All of them while the size of the window is not known. */
fun columnsInView(scroll: Float, view: Float, w: Float, count: Int): IntRange =
    if (view <= 0) 0 until count
    else (scroll / w).toInt().coerceAtLeast(0)..(ceil((scroll + view) / w).toInt() - 1).coerceAtMost(count - 1)

/** Where the name of a day that runs from [left] to [right] goes, so that it stays in view while any of its day does. */
fun labelX(left: Float, right: Float, width: Float, scroll: Float): Float = scroll.coerceAtMost(right - width).coerceAtLeast(left)

/**
 * Summarises each day's daylight (08:00 to 19:00) wind: the median speed, the strongest hour and
 * the direction at that hour. Days with no data for the model are left out.
 */
fun dailyOutlook(times: List<String>, speedKn: List<Double?>, dirDeg: List<Double?>, from: Int): List<DayOutlook> =
    (from.coerceAtLeast(0) until times.size).filter { hourOf(times[it]) in 8..19 && speedKn.getOrNull(it) != null }
        .groupBy { times[it].take(10) }
        .map { (_, idx) ->
            val sorted = idx.map { speedKn[it]!! }.sorted()
            val peak = idx.maxByOrNull { speedKn[it]!! }!!
            DayOutlook(dayLabel(times[idx.first()]), sorted[sorted.size / 2], speedKn[peak]!!, dirDeg.getOrNull(peak))
        }

/** A strip of day tiles giving the long-range picture at a glance. */
@Composable
fun OutlookStrip(days: List<DayOutlook>) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        days.forEach { d ->
            Column(
                Modifier.width(58.dp).clip(RoundedCornerShape(12.dp)).background(Color(windColor(d.typicalKn)))
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(d.label.take(3), style = MaterialTheme.typography.labelMedium, color = Color.Black, fontWeight = FontWeight.SemiBold)
                Text(d.label.drop(4).substringBefore(' '), style = MaterialTheme.typography.labelSmall, color = Color.Black.copy(alpha = 0.7f))
                Text(fmtKn(d.typicalKn), style = MaterialTheme.typography.titleLarge, color = Color.Black, fontWeight = FontWeight.Bold)
                Canvas(Modifier.size(18.dp)) { d.dirDeg?.let { drawWindArrow(it.toFloat(), center, size.minDimension, Color.Black) } }
                Text("max ${fmtKn(d.peakKn)}", style = MaterialTheme.typography.labelSmall, color = Color.Black.copy(alpha = 0.7f))
            }
        }
    }
}

/**
 * Hour-by-hour forecast table. Columns are daylight hours from now on; rows are the chosen
 * model's wind, gust and direction, then every other model for comparison, then air, waves and tide.
 * Drawn on one canvas, and only what is in view, so that two weeks of cells scroll smoothly.
 */
@Composable
fun ForecastGrid(spot: Spot, data: SpotConditions, primary: WindModel, nowMs: Long = System.currentTimeMillis()) {
    val f: Forecast = data.forecast
    val now = indexForEpoch(f.times, f.utcOffsetSec, nowMs).coerceAtLeast(0)
    val cols = remember(f, now) { forecastColumns(f.times, now) }
    if (cols.isEmpty() || f.models.isEmpty()) return
    // Worked out once: reading dates while drawing took longer than all the rest of the page.
    val days = remember(f, cols) { dayHeads(f.times, cols) }
    val hours = remember(f, cols) { cols.map { hourHead(f.times[it]) } }
    val hasRainPct = remember(f) { f.rainPct.any { it != null } }
    val hasRainMm = remember(f) { f.rainMm.any { it != null } }
    val main = f.models.firstOrNull { it.model == primary } ?: f.models.first()
    val others = f.models.filter { it !== main }
    val marine: Marine? = data.marine
    val marineAt = remember(marine) { marine?.times?.withIndex()?.associate { it.value to it.index } ?: emptyMap() }
    val tideRange = remember(marine) {
        val v = marine?.seaLevelM?.filterNotNull().orEmpty()
        if (v.isEmpty()) null else v.min() to v.max()
    }

    val rows = buildList {
        add(GridRow("", 24.dp))
        add(GridRow("Hour", 20.dp))
        add(GridRow("${main.model.label} ${Units.speed}", 32.dp))
        add(GridRow("Gust", 26.dp))
        add(GridRow("Dir", 28.dp))
        others.forEach { add(GridRow(it.model.label, 22.dp)) }
        add(GridRow("Air °${Units.temp}", 24.dp))
        if (hasRainPct) add(GridRow("Rain %", 22.dp))
        if (hasRainMm) add(GridRow("Rain mm", 22.dp))
        if (marine != null) {
            add(GridRow("Wave m", 22.dp))
            add(GridRow("Tide m", 22.dp))
        }
    }
    val cellW = 36.dp
    val total = rows.fold(0.dp) { a, r -> a + r.height }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outlineVariant
    val err = MaterialTheme.colorScheme.error
    val tideLo = MaterialTheme.colorScheme.surfaceContainerHighest
    val tideHi = Color(0xFF2979B8)
    val rainBlue = Color(0xFF3F7FD0)

    Row {
        Column(Modifier.width(58.dp)) {
            rows.forEach { r ->
                Box(Modifier.height(r.height), contentAlignment = Alignment.CenterStart) {
                    Text(r.label, style = MaterialTheme.typography.labelSmall, color = dim, maxLines = 1)
                }
            }
        }
        val scroll = rememberScrollState()
        Box(Modifier.horizontalScroll(scroll)) {
            Canvas(Modifier.size(cellW * cols.size, total)) {
                val w = cellW.toPx()
                val gap = 1.dp.toPx()
                val radius = CornerRadius(4.dp.toPx())
                val black = android.graphics.Color.BLACK
                val big = textPaint(black, 14.dp.toPx(), bold = true)
                val mid = textPaint(black, 12.dp.toPx())
                val small = textPaint(black, 11.dp.toPx())
                val plain = textPaint(onSurface.toArgb(), 11.dp.toPx())
                val faint = textPaint(dim.toArgb(), 10.dp.toPx())
                val dayPaint = textPaint(onSurface.toArgb(), 12.dp.toPx(), bold = true, align = Paint.Align.LEFT)

                fun cell(x: Float, y: Float, h: Float, c: Color) =
                    drawRoundRect(c, Offset(x + gap, y + gap), Size(w - 2 * gap, h - 2 * gap), radius)

                val at = scroll.value.toFloat()
                val inView = columnsInView(at, scroll.viewportSize.toFloat(), w, cols.size)
                val pad = 4.dp.toPx()
                days.filter { it.from <= inView.last && it.to >= inView.first }.forEach { d ->
                    val left = d.from * w
                    if (d.from > 0) drawLine(line, Offset(left, 0f), Offset(left, size.height), 1.dp.toPx())
                    drawLabel(d.label, labelX(left, (d.to + 1) * w, dayPaint.measureText(d.label) + 2 * pad, at) + pad, rows[0].height.toPx() / 2, dayPaint)
                }
                for (ci in inView) {
                    val i = cols[ci]
                    val x = ci * w
                    val cx = x + w / 2
                    var y = 0f
                    var ri = 0
                    fun next(): Pair<Float, Float> {
                        val h = rows[ri++].height.toPx()
                        val top = y
                        y += h
                        return top to h
                    }

                    next() // the date
                    val (hTop, hH) = next()
                    drawLabel(hours[ci], cx, hTop + hH / 2, faint)

                    val s = main.speedKn.getOrNull(i)
                    val (wTop, wH) = next()
                    cell(x, wTop, wH, Color(windColor(s)))
                    drawLabel(fmtKn(s), cx, wTop + wH / 2, big)

                    val g = main.gustKn.getOrNull(i)
                    val (gTop, gH) = next()
                    cell(x, gTop, gH, Color(windColor(g)))
                    drawLabel(fmtKn(g), cx, gTop + gH / 2, mid)

                    val d = main.dirDeg.getOrNull(i)
                    val (aTop, aH) = next()
                    if (d != null) {
                        // Red for a direction that does not work here: off the spot's list, or out to sea when it has no list.
                        val rulesOut = directionWorks(d, spot.seaBearing, spot.dirMask) == false
                        drawWindArrow(d.toFloat(), Offset(cx, aTop + aH / 2), aH * 0.72f, if (rulesOut) err else onSurface)
                    }

                    others.forEach { m ->
                        val v = m.speedKn.getOrNull(i)
                        val (t, h) = next()
                        if (v != null) {
                            cell(x, t, h, Color(windColor(v)))
                            drawLabel(fmtKn(v), cx, t + h / 2, small)
                        }
                    }

                    val (tTop, tH) = next()
                    drawLabel(f.airTempC.getOrNull(i)?.let { celsiusTo(it, Units.temp).roundToInt().toString() } ?: "", cx, tTop + tH / 2, plain)

                    if (hasRainPct) {
                        val (rTop, rH) = next()
                        val storm = isThunder(f.weatherCode.getOrNull(i))
                        val pct = f.rainPct.getOrNull(i)
                        if (storm) {
                            cell(x, rTop, rH, err)
                            drawLabel("⚡", cx, rTop + rH / 2, small)
                        } else if (pct != null && pct >= RAIN_SHOWN_PCT) {
                            cell(x, rTop, rH, rainBlue.copy(alpha = (pct / 100).toFloat().coerceIn(0.2f, 0.9f)))
                            drawLabel(pct.roundToInt().toString(), cx, rTop + rH / 2, plain)
                        }
                    }

                    if (hasRainMm) {
                        val (mTop, mH) = next()
                        val mm = f.rainMm.getOrNull(i)
                        if (mm != null && mm >= RAIN_SHOWN_MM) {
                            com.darcooper.kite.domain.rainColor(mm)?.let { cell(x, mTop, mH, Color(it).copy(alpha = 0.75f)) }
                            drawLabel(fmtMm(mm), cx, mTop + mH / 2, plain)
                        }
                    }

                    if (marine != null) {
                        val mi = marineAt[f.times[i]] ?: -1
                        val (vTop, vH) = next()
                        drawLabel(marine.waveHeightM.getOrNull(mi)?.let { "%.1f".format(it) } ?: "", cx, vTop + vH / 2, plain)
                        val lvl = marine.seaLevelM.getOrNull(mi)
                        val (lTop, lH) = next()
                        if (lvl != null && tideRange != null) {
                            val span = (tideRange.second - tideRange.first).takeIf { it > 0 } ?: 1.0
                            cell(x, lTop, lH, lerp(tideLo, tideHi, ((lvl - tideRange.first) / span).toFloat()))
                            drawLabel("%.1f".format(lvl), cx, lTop + lH / 2, plain)
                        }
                    }
                }
            }
        }
    }
}

/** Where 00, 06, 12 and 18 o'clock lie on an axis that runs from hour [start] to hour [end] of [times], with the words below them: between two hours where those start at half past. Midnight has the name of the day. */
fun sixHourTicks(times: List<String>, start: Int, end: Int): List<Pair<Double, String>> =
    (start..end).filter { hourOf(times[it]) % 6 == 0 }
        .map { i -> i - java.time.LocalDateTime.parse(times[i]).minute / 60.0 to if (hourOf(times[i]) == 0) dayLabel(times[i]).take(3) else "%02d".format(hourOf(times[i])) }
        .filter { it.first >= start }

/** Tide curve for the next 48 hours with highs and lows labelled. */
@Composable
fun TideChart(data: SpotConditions, nowMs: Long = System.currentTimeMillis(), modifier: Modifier = Modifier) {
    val m = data.marine ?: return
    val start = indexForEpoch(m.times, data.forecast.utcOffsetSec, nowMs)
    // An old series that ended before now has nothing to say about the hours to come.
    if (start < 0) return
    val end = minOf(m.times.size - 1, start + 48)
    val pts = (start..end).mapNotNull { i -> m.seaLevelM.getOrNull(i)?.let { i to it } }
    if (pts.size < 4) return
    val events = tideEvents(m.seaLevelM).filter { it.index >= start && it.index <= end }
    val lo = pts.minOf { it.second }
    val hi = pts.maxOf { it.second }
    val curve = Color(0xFF4FC3F7)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ticks = sixHourTicks(m.times, start, end)

    Canvas(modifier.fillMaxWidth().height(176.dp)) {
        // Room above the curve for high-water labels and below it for low-water labels plus the axis.
        val padTop = 30.dp.toPx()
        val padBottom = 46.dp.toPx()
        val h = size.height - padTop - padBottom
        val span = (hi - lo).takeIf { it > 0.01 } ?: 1.0
        fun x(i: Double) = ((i - start) / (end - start).coerceAtLeast(1) * size.width).toFloat()
        fun y(v: Double) = (padTop + h - (v - lo) / span * h).toFloat()

        val axis = textPaint(dim.toArgb(), 10.dp.toPx())
        ticks.forEach { (at, label) ->
            val tx = x(at)
            drawLine(grid, Offset(tx, padTop), Offset(tx, padTop + h), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
            if (tx > 12.dp.toPx() && tx < size.width - 12.dp.toPx()) drawLabel(label, tx, size.height - 8.dp.toPx(), axis)
        }

        val path = Path()
        pts.forEachIndexed { n, (i, v) -> if (n == 0) path.moveTo(x(i.toDouble()), y(v)) else path.lineTo(x(i.toDouble()), y(v)) }
        val fill = Path().apply {
            addPath(path)
            lineTo(x(pts.last().first.toDouble()), padTop + h)
            lineTo(x(pts.first().first.toDouble()), padTop + h)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(curve.copy(alpha = 0.35f), curve.copy(alpha = 0.02f)), padTop, padTop + h))
        drawPath(path, curve, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))

        val label = textPaint(onSurface.toArgb(), 10.5.dp.toPx(), bold = true)
        events.forEach { e ->
            val ex = x(e.index).coerceIn(34.dp.toPx(), size.width - 34.dp.toPx())
            val ey = y(e.heightM)
            drawCircle(curve, 3.5.dp.toPx(), Offset(x(e.index), ey))
            val time = timeLabelAt(m.times, e.index)?.takeLast(5) ?: ""
            val text = "$time  ${"%+.1f".format(e.heightM)}m"
            drawLabel(text, ex, if (e.high) ey - 12.dp.toPx() else ey + 13.dp.toPx(), label)
        }
    }
}

/** Tide curve for the next 48 hours drawn from an official table of highs and lows. */
@Composable
fun TableTideChart(table: TideTable, utcOffsetSec: Int, modifier: Modifier = Modifier, nowMs: Long = System.currentTimeMillis()) {
    val stepMs = 15 * 60_000L
    val endMs = nowMs + 48 * 3_600_000L
    val pts = generateSequence(nowMs) { it + stepMs }.takeWhile { it <= endMs }
        .mapNotNull { t -> tideLevelAt(table.points, t)?.let { t to it } }.toList()
    if (pts.size < 8) return
    val events = table.points.filter { it.epochMs in nowMs..endMs }
    val lo = pts.minOf { it.second }
    val hi = pts.maxOf { it.second }
    val curve = Color(0xFF4FC3F7)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outlineVariant
    val zone = java.time.ZoneOffset.ofTotalSeconds(utcOffsetSec)
    fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atOffset(zone)

    Canvas(modifier.fillMaxWidth().height(176.dp)) {
        val padTop = 30.dp.toPx()
        val padBottom = 46.dp.toPx()
        val h = size.height - padTop - padBottom
        val span = (hi - lo).takeIf { it > 0.01 } ?: 1.0
        fun x(ms: Long) = ((ms - nowMs).toDouble() / (endMs - nowMs) * size.width).toFloat()
        fun y(v: Double) = (padTop + h - (v - lo) / span * h).toFloat()

        val axis = textPaint(dim.toArgb(), 10.dp.toPx())
        var t = local(nowMs).withMinute(0).withSecond(0).withNano(0).plusHours(1)
        while (t.toInstant().toEpochMilli() <= endMs) {
            if (t.hour % 6 == 0) {
                val tx = x(t.toInstant().toEpochMilli())
                drawLine(grid, Offset(tx, padTop), Offset(tx, padTop + h), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
                val label = if (t.hour == 0) t.format(java.time.format.DateTimeFormatter.ofPattern("EEE")) else "%02d".format(t.hour)
                if (tx > 12.dp.toPx() && tx < size.width - 12.dp.toPx()) drawLabel(label, tx, size.height - 8.dp.toPx(), axis)
            }
            t = t.plusHours(1)
        }
        val path = Path()
        pts.forEachIndexed { n, (ms, v) -> if (n == 0) path.moveTo(x(ms), y(v)) else path.lineTo(x(ms), y(v)) }
        val fill = Path().apply {
            addPath(path)
            lineTo(x(pts.last().first), padTop + h)
            lineTo(x(pts.first().first), padTop + h)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(curve.copy(alpha = 0.35f), curve.copy(alpha = 0.02f)), padTop, padTop + h))
        drawPath(path, curve, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        val label = textPaint(onSurface.toArgb(), 10.5.dp.toPx(), bold = true)
        events.forEach { e ->
            val ex = x(e.epochMs).coerceIn(34.dp.toPx(), size.width - 34.dp.toPx())
            val ey = y(e.heightM.coerceIn(lo, hi))
            drawCircle(curve, 3.5.dp.toPx(), Offset(x(e.epochMs), ey))
            val text = "%02d:%02d  %.1fm".format(local(e.epochMs).hour, local(e.epochMs).minute, e.heightM)
            drawLabel(text, ex, if (e.high) ey - 12.dp.toPx() else ey + 13.dp.toPx(), label)
        }
    }
}

private const val RANGE_MIN_KN = 5f
private const val RANGE_MAX_KN = 45f

/**
 * A kite's learned wind range on a 5 to 45 kn axis: the usable span in wind colours, a marker at
 * the ideal wind, and a dot for every logged session coloured by how it felt.
 */
@Composable
fun RangeBar(range: KiteRange, sessions: List<Session>, modifier: Modifier = Modifier, markerKn: Float? = null) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.fillMaxWidth().height(58.dp)) {
        val barTop = 6.dp.toPx()
        val barH = 16.dp.toPx()
        fun x(kn: Float) = ((kn.coerceIn(RANGE_MIN_KN, RANGE_MAX_KN) - RANGE_MIN_KN) / (RANGE_MAX_KN - RANGE_MIN_KN)) * size.width
        val r = CornerRadius(barH / 2)
        drawRoundRect(track, Offset(0f, barTop), Size(size.width, barH), r)

        val lo = range.lowKn?.toFloat()
        val hi = range.highKn?.toFloat()
        if (lo != null && hi != null) {
            val left = x(lo)
            // Keep a visible sliver even when low and high coincide.
            val right = maxOf(x(hi), left + barH)
            val stops = (0..8).map { n ->
                val kn = lo + (hi - lo) * n / 8f
                Color(windColor(kn.toDouble()))
            }
            drawRoundRect(Brush.horizontalGradient(stops, left, right), Offset(left, barTop), Size(right - left, barH), r)
            range.sweetKn?.let {
                val sx = x(it.toFloat())
                drawLine(Color.Black, Offset(sx, barTop + 2.dp.toPx()), Offset(sx, barTop + barH - 2.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        if (markerKn != null) {
            val mx = x(markerKn)
            drawLine(onSurface, Offset(mx, 0f), Offset(mx, barTop + barH + 6.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        }
        // Session dots.
        val dotY = barTop + barH + 10.dp.toPx()
        sessions.forEach { s -> drawCircle(powerColor(s.power), 3.5.dp.toPx(), Offset(x(s.windKn.toFloat()), dotY)) }
        // Axis.
        val axis = textPaint(dim.toArgb(), 10.dp.toPx())
        listOf(10, 20, 30, 40).forEach { kn -> drawLabel(kn.toString(), x(kn.toFloat()), size.height - 6.dp.toPx(), axis) }
    }
}

/** Thin bar from 0 to 100 for a suitability score. */
@Composable
fun ScoreBar(score: Int?, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = when {
        score == null -> track
        score >= 75 -> Color(0xFF6DD49A)
        score >= 50 -> Color(0xFFE6E04A)
        score >= 25 -> Color(0xFFF6B33C)
        else -> Color(0xFFE8453C)
    }
    Canvas(modifier.height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, size = size, cornerRadius = r)
        if (score != null) drawRoundRect(fill, size = Size(size.width * score / 100f, size.height), cornerRadius = r)
    }
}


/** Test tag of the compass rose on which a spot's working wind directions are ticked. */
const val DIR_ROSE_TAG = "dirRose"

/** The colour of a spot's working wind directions, on its compass and on the rose that edits them. */
val WORKS_GREEN = Color(0xFF3DDC84)

/**
 * A compass rose of 16 sectors on which the wind directions that work at a spot are ticked: a tap
 * on a sector calls [onToggle] with its index (0 is N, 4 is E). Ticked sectors are green, a white
 * dot marks a sector in [ridden], and the disc in the middle shows the sea (blue) and the land
 * (sand) when the beach direction is known.
 */
@Composable
fun DirectionRose(mask: Int, onToggle: (Int) -> Unit, seaBearing: Int?, ridden: Set<Int>, modifier: Modifier = Modifier, size: Dp = 232.dp) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val hub = MaterialTheme.colorScheme.outline
    val toggle by rememberUpdatedState(onToggle)
    Canvas(
        modifier.size(size).testTag(DIR_ROSE_TAG)
            .semantics { contentDescription = "Compass rose of wind directions. Tap a direction to tick or untick it." }
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val dx = p.x - this.size.width / 2f
                    val dy = p.y - this.size.height / 2f
                    // The middle of the rose shows the beach and is not a direction.
                    if (kotlin.math.hypot(dx, dy) >= minOf(this.size.width, this.size.height) / 2f * ROSE_INNER) toggle(sectorAt(dx, dy))
                }
            },
    ) {
        val r = this.size.minDimension / 2
        val inner = r * ROSE_INNER
        val outer = r * ROSE_OUTER
        val mid = (inner + outer) / 2
        val box = Size(mid * 2, mid * 2)
        val tl = Offset(center.x - mid, center.y - mid)
        for (i in 0 until 16) {
            val on = mask and (1 shl i) != 0
            // Compose angles start at 3 o'clock; compass bearings start at 12. A sliver between sectors keeps them apart.
            drawArc(if (on) WORKS_GREEN else track, i * 22.5f - 11.25f - 90f + 1.2f, 22.5f - 2.4f, false, tl, box,
                style = Stroke(outer - inner, cap = StrokeCap.Butt))
            if (i in ridden) {
                val a = Math.toRadians(i * 22.5 - 90)
                val dotR = inner + (outer - inner) * 0.78f
                drawCircle(if (on) Color(0xFF00391A) else Color.White, r * 0.032f, Offset(center.x + (dotR * cos(a)).toFloat(), center.y + (dotR * sin(a)).toFloat()))
            }
        }
        val hubR = inner * 0.78f
        if (seaBearing != null) {
            val hubBox = Size(hubR * 2, hubR * 2)
            val hubTl = Offset(center.x - hubR, center.y - hubR)
            drawArc(SEA_BLUE, seaBearing - 180f, 180f, true, hubTl, hubBox)
            drawArc(LAND_SAND, seaBearing.toFloat(), 180f, true, hubTl, hubBox)
        } else {
            drawCircle(hub, hubR, style = Stroke(1.5.dp.toPx()))
        }
        val p = textPaint(labelColor.toArgb(), r * 0.115f, bold = true)
        listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW").forEachIndexed { k, l ->
            val a = Math.toRadians(k * 45.0 - 90)
            drawLabel(l, center.x + (r * 0.92f * cos(a)).toFloat(), center.y + (r * 0.92f * sin(a)).toFloat(), p)
        }
    }
}

/** Where the rose's ring of sectors starts and ends, as shares of its radius. */
private const val ROSE_INNER = 0.30f
private const val ROSE_OUTER = 0.80f

/** Test tag of the forecast-and-actual chart. */
const val WIND_CHART_TAG = "windChart"

/** Width of the chart's value axis, left of the plot. */
val WIND_CHART_PAD_LEFT = 30.dp

val FORECAST_BLUE = Color(0xFF29B6F6)
val MEASURED_GREY = Color(0xFFB0BEC5)
val RANGE_GREEN = Color(0xFF6DD49A)

/** The moment under a touch at [px] across a chart [widthPx] wide whose plot starts [padPx] in. */
private fun chartTimeAt(px: Float, widthPx: Int, padPx: Float, startSec: Long, endSec: Long): Long =
    startSec + (((px - padPx) / (widthPx - padPx)).coerceIn(0f, 1f).toDouble() * (endSec - startSec)).toLong()

/**
 * Forecast against measured wind across [startSec]..[endSec], in the display [unit].
 *
 * The forecast [line] is drawn by where each hour comes from: solid for hours still to come,
 * dashed for passed hours as they were forecast beforehand, thin and faint for passed hours that
 * only have the model's current values. The station is the grey line. Gusts are dots: grey as
 * measured, blue as forecast for the hours still to come.
 * Behind them: [night] shaded, and [bandKn], the wind the user can ride, as a green band. Under
 * the plot a row of direction arrows ([marks]). A touch calls [onSelect] with the time under it;
 * [readout] is the reading to mark.
 */
@Composable
fun WindCompareChart(
    line: List<ForecastPoint>, actual: List<WindSample>,
    startSec: Long, endSec: Long, nowSec: Long, utcOffsetSec: Int, unit: String,
    modifier: Modifier = Modifier,
    night: List<Pair<Long, Long>> = emptyList(), marks: List<DirMark> = emptyList(),
    bandKn: ClosedFloatingPointRange<Double>? = null,
    readout: Readout? = null, onSelect: (Long) -> Unit = {},
) {
    val a = remember(actual, startSec, endSec) { actual.filter { it.epochSec in startSec..endSec } }
    // Room for everything drawn: the forecast, its gusts in the hours to come, and the measured gusts.
    val maxKn = (line.map { if (it.kind == ForecastKind.LATEST) it.sample.gustKn ?: it.sample.kn else it.sample.kn } + a.map { it.gustKn ?: it.kn }).maxOrNull() ?: 0.0
    val step = axisStep(unit)
    val top = axisTop(knTo(maxKn, unit), unit)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val nowColor = MaterialTheme.colorScheme.tertiary
    val cursor = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val select by rememberUpdatedState(onSelect)
    Canvas(
        modifier.fillMaxWidth().height(220.dp).testTag(WIND_CHART_TAG)
            .semantics { contentDescription = "Wind chart. Tap or drag to read a time." }
            .pointerInput(startSec, endSec) {
                detectTapGestures { select(chartTimeAt(it.x, size.width, WIND_CHART_PAD_LEFT.toPx(), startSec, endSec)) }
            }
            .pointerInput(startSec, endSec) {
                detectHorizontalDragGestures(
                    onDragStart = { select(chartTimeAt(it.x, size.width, WIND_CHART_PAD_LEFT.toPx(), startSec, endSec)) },
                ) { change, _ ->
                    change.consume()
                    select(chartTimeAt(change.position.x, size.width, WIND_CHART_PAD_LEFT.toPx(), startSec, endSec))
                }
            },
    ) {
        val padLeft = WIND_CHART_PAD_LEFT.toPx(); val padTop = 8.dp.toPx()
        val arrowsH = if (marks.isEmpty()) 0f else 18.dp.toPx()
        val labelsH = 20.dp.toPx()
        val w = size.width - padLeft; val h = size.height - padTop - arrowsH - labelsH
        val bottom = padTop + h
        fun x(t: Long) = padLeft + ((t - startSec).toDouble() / (endSec - startSec) * w).toFloat()
        fun yOf(value: Double) = (bottom - (value / top).coerceIn(0.0, 1.0) * h).toFloat()
        fun y(kn: Double) = yOf(knTo(kn, unit))
        val axis = textPaint(dim.toArgb(), 10.dp.toPx())

        // Night, then the wind the user can ride, both behind everything else.
        night.forEach { (from, to) -> drawRect(Color.Black.copy(alpha = 0.3f), Offset(x(from), padTop), Size(x(to) - x(from), h)) }
        if (bandKn != null && knTo(bandKn.start, unit) < top) {
            val yTop = y(bandKn.endInclusive); val yLow = y(bandKn.start)
            drawRect(RANGE_GREEN.copy(alpha = 0.13f), Offset(padLeft, yTop), Size(w, yLow - yTop))
            drawLine(RANGE_GREEN.copy(alpha = 0.45f), Offset(padLeft, yLow), Offset(size.width, yLow))
            if (knTo(bandKn.endInclusive, unit) < top) drawLine(RANGE_GREEN.copy(alpha = 0.45f), Offset(padLeft, yTop), Offset(size.width, yTop))
        }

        var v = 0.0
        while (v <= top + 1e-6) {
            drawLine(grid, Offset(padLeft, yOf(v)), Offset(size.width, yOf(v)))
            drawLabel("%.0f".format(v), 14.dp.toPx(), yOf(v) + 4.dp.toPx(), axis)
            v += step
        }
        drawLabel(unit, padLeft + 5.dp.toPx(), padTop + 7.dp.toPx(), textPaint(dim.toArgb(), 10.dp.toPx(), align = Paint.Align.LEFT))

        // A tick every 6 hours on one day, at midnight and midday on longer spans.
        val tick = if (endSec - startSec <= 86_400) 6 else 12
        var t = startSec
        while (t <= endSec) {
            val hr = (Math.floorMod(t + utcOffsetSec, 86_400L) / 3600).toInt()
            if (hr % tick == 0 && t > startSec && t < endSec) {
                drawLine(grid, Offset(x(t), padTop), Offset(x(t), bottom), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
                val label = if (hr == 0) java.time.Instant.ofEpochSecond(t).atOffset(java.time.ZoneOffset.ofTotalSeconds(utcOffsetSec)).dayOfWeek
                    .getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) else "%02d".format(hr)
                drawLabel(label, x(t), size.height - labelsH / 2 + 2.dp.toPx(), axis)
            }
            t += 3600
        }
        if (nowSec in startSec..endSec) drawLine(nowColor, Offset(x(nowSec), padTop), Offset(x(nowSec), bottom), strokeWidth = 1.5.dp.toPx())

        // Measured: gusts as dots, the wind as a line. A gap of more than 2 hours between reports is left open.
        a.forEach { s -> s.gustKn?.let { drawCircle(MEASURED_GREY.copy(alpha = 0.55f), 1.6.dp.toPx(), Offset(x(s.epochSec), y(it))) } }
        if (a.size >= 2) {
            val p = Path()
            a.forEachIndexed { n, s -> if (n == 0 || s.epochSec - a[n - 1].epochSec > 7200) p.moveTo(x(s.epochSec), y(s.kn)) else p.lineTo(x(s.epochSec), y(s.kn)) }
            drawPath(p, MEASURED_GREY, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }

        // Forecast gusts for the hours still to come, as dots like the measured ones.
        line.forEach { p ->
            val gust = p.sample.gustKn
            if (p.kind == ForecastKind.LATEST && gust != null) drawCircle(FORECAST_BLUE.copy(alpha = 0.7f), 1.6.dp.toPx(), Offset(x(p.sample.epochSec), y(gust)))
        }

        // The forecast, each stretch drawn by where its later hour comes from.
        val paths = ForecastKind.entries.associateWith { Path() }
        var open: ForecastKind? = null
        for (n in 1 until line.size) {
            val from = line[n - 1].sample; val to = line[n]
            if (to.sample.epochSec - from.epochSec > 7200) { open = null; continue }
            val p = paths.getValue(to.kind)
            if (open != to.kind) p.moveTo(x(from.epochSec), y(from.kn))
            p.lineTo(x(to.sample.epochSec), y(to.sample.kn))
            open = to.kind
        }
        drawPath(paths.getValue(ForecastKind.MODEL_NOW), FORECAST_BLUE.copy(alpha = 0.45f), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
        drawPath(paths.getValue(ForecastKind.EARLIER), FORECAST_BLUE,
            style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Butt, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 4.dp.toPx()))))
        drawPath(paths.getValue(ForecastKind.LATEST), FORECAST_BLUE, style = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round))

        // Where the wind comes from: grey as measured, blue as forecast.
        marks.forEach { m ->
            drawWindArrow(m.dirDeg.toFloat(), Offset(x(m.timeSec), bottom + arrowsH / 2 + 1.dp.toPx()), 12.dp.toPx(), if (m.measured) MEASURED_GREY else FORECAST_BLUE)
        }

        // The reading: a line through the time read, and a dot on each value there.
        if (readout != null && readout.timeSec in startSec..endSec) {
            val cx = x(readout.timeSec)
            drawLine(cursor.copy(alpha = 0.7f), Offset(cx, padTop), Offset(cx, bottom), strokeWidth = 1.dp.toPx())
            fun dot(kn: Double, color: Color) {
                drawCircle(surface, 5.dp.toPx(), Offset(cx, y(kn)))
                drawCircle(color, 3.5.dp.toPx(), Offset(cx, y(kn)))
            }
            readout.actual?.let { dot(it.kn, MEASURED_GREY) }
            readout.forecast?.let { dot(it.sample.kn, FORECAST_BLUE) }
        }
    }
}
