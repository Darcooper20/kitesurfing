package com.darcooper.kite.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.darcooper.kite.domain.windColor
import kotlin.math.roundToInt

/** For dialogs with something to type or choose: a tap beside one does not throw that away. Back and Cancel still close it. */
val FORM_DIALOG = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false)

/** A switch with its name and what it does. The whole row can be tapped, and a screen reader reads it as one thing. */
@Composable
fun SwitchRow(title: String, sub: String, on: Boolean, modifier: Modifier = Modifier, set: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }
}

fun textPaint(color: Int, sizePx: Float, bold: Boolean = false, align: Paint.Align = Paint.Align.CENTER) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = sizePx
        textAlign = align
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

/** Draws [s] with its vertical centre on [cy]. */
fun DrawScope.drawLabel(s: String, x: Float, cy: Float, paint: Paint) = drawIntoCanvas {
    it.nativeCanvas.drawText(s, x, cy - (paint.ascent() + paint.descent()) / 2, paint)
}

/** Arrow centred on [c] that points where the wind is blowing to. */
fun DrawScope.drawWindArrow(fromDeg: Float, c: Offset, size: Float, color: Color) {
    rotate(fromDeg + 180f, pivot = c) {
        val h = size / 2
        val p = Path().apply {
            moveTo(c.x, c.y - h)
            lineTo(c.x + h * 0.62f, c.y + h * 0.75f)
            lineTo(c.x, c.y + h * 0.35f)
            lineTo(c.x - h * 0.62f, c.y + h * 0.75f)
            close()
        }
        drawPath(p, color)
    }
}

/** Round badge coloured by wind speed, with the knots inside and a pointer showing where it blows to. */
@Composable
fun WindBadge(kn: Double?, dirFrom: Double?, size: Dp = 46.dp) {
    val color = Color(windColor(kn))
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        val inner = r * 0.72f
        if (kn != null && dirFrom != null) {
            rotate(dirFrom.toFloat() + 180f) {
                val p = Path().apply {
                    moveTo(center.x, center.y - r)
                    lineTo(center.x - r * 0.36f, center.y - inner * 0.82f)
                    lineTo(center.x + r * 0.36f, center.y - inner * 0.82f)
                    close()
                }
                drawPath(p, color)
            }
        }
        drawCircle(color, inner)
        drawLabel(
            fmtKn(kn), center.x, center.y,
            textPaint(android.graphics.Color.BLACK, inner * 0.95f, bold = true),
        )
    }
}

/** The same badge as a bitmap, for map markers (no map font needed). */
fun windBadgeBitmap(kn: Int?, dirFrom: Int?, px: Int, fillColor: Int? = null): Bitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val r = px / 2f
    val inner = r * 0.72f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor ?: windColor(kn?.toDouble()).toInt() }
    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0B141B.toInt(); style = Paint.Style.STROKE; strokeWidth = px * 0.05f
    }
    if (kn != null && dirFrom != null) {
        c.save()
        c.rotate(dirFrom + 180f, r, r)
        val p = android.graphics.Path().apply {
            moveTo(r, r - r * 0.98f)
            lineTo(r - r * 0.38f, r - inner * 0.8f)
            lineTo(r + r * 0.38f, r - inner * 0.8f)
            close()
        }
        c.drawPath(p, fill)
        c.drawPath(p, edge)
        c.restore()
    }
    c.drawCircle(r, r, inner, fill)
    c.drawCircle(r, r, inner, edge)
    val t = textPaint(android.graphics.Color.BLACK, inner * 0.95f, bold = true)
    c.drawText(fmtKn(kn?.toDouble()), r, r - (t.ascent() + t.descent()) / 2, t)
    return bmp
}

/** A short label on a coloured ground. A long one wraps on to a second line: a warning must never be cut off. */
@Composable
fun Pill(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.clip(RoundedCornerShape(14.dp)).background(container).padding(horizontal = 10.dp, vertical = 4.dp),
        color = content,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun StatTile(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(" $unit", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

@Composable
fun SectionCard(title: String?, modifier: Modifier = Modifier, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (trailing != null) {
                        Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            content()
        }
    }
}

@Composable
fun Banner(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}, action2: String? = null, onAction2: () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).padding(vertical = 6.dp), color = MaterialTheme.colorScheme.onTertiaryContainer,
            style = MaterialTheme.typography.bodyMedium)
        if (action != null) {
            Column(horizontalAlignment = Alignment.End) {
                androidx.compose.material3.TextButton(onClick = onAction) { Text(action, color = MaterialTheme.colorScheme.tertiary) }
                if (action2 != null) androidx.compose.material3.TextButton(onClick = onAction2) { Text(action2, color = MaterialTheme.colorScheme.tertiary) }
            }
        }
    }
}

/**
 * Display units. Wind is stored, logged and learned in knots; this only changes what is shown.
 * Held as state so screens redraw when a unit changes.
 */
object Units {
    var speed by androidx.compose.runtime.mutableStateOf("kn"); private set
    var temp by androidx.compose.runtime.mutableStateOf("C"); private set
    fun apply(s: com.darcooper.kite.data.Settings) { speed = s.speedUnit; temp = s.tempUnit }
}

/** A wind speed held in knots, shown in the chosen unit. */
fun fmtKn(v: Double?) = v?.let { com.darcooper.kite.domain.knTo(it, Units.speed).roundToInt().toString() } ?: "–"
fun fmtOne(v: Double?) = v?.let { "%.1f".format(it) } ?: "–"
/** A temperature held in Celsius, shown in the chosen unit. */
fun fmtTemp(c: Double?) = c?.let { "%.1f".format(com.darcooper.kite.domain.celsiusTo(it, Units.temp)) } ?: "–"
/** "1 session", "2 sessions". */
fun counted(n: Int, word: String): String = "$n $word" + if (n == 1) "" else "s"

fun fmtAge(ms: Long): String = (ms / 60_000).let { m -> if (m < 1) "just now" else if (m < 90) "$m min ago" else if (m < 48 * 60) "${m / 60} h ago" else "${m / 1440} days ago" }
fun fmtKm(v: Double) = if (v < 10) "%.1f km".format(v) else "${v.roundToInt()} km"

/** Marker for a weather station: a rounded square, so it cannot be mistaken for a kite spot. */
fun stationBadgeBitmap(kn: Int?, dirFrom: Int?, px: Int): Bitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val r = px / 2f
    val half = r * 0.58f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = windColor(kn?.toDouble()).toInt() }
    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = px * 0.06f }
    if (kn != null && dirFrom != null) {
        c.save(); c.rotate(dirFrom + 180f, r, r)
        val p = android.graphics.Path().apply { moveTo(r, r * 0.04f); lineTo(r - r * 0.3f, r - half); lineTo(r + r * 0.3f, r - half); close() }
        c.drawPath(p, fill); c.drawPath(p, edge); c.restore()
    }
    val box = android.graphics.RectF(r - half, r - half, r + half, r + half)
    c.drawRoundRect(box, px * 0.1f, px * 0.1f, fill)
    c.drawRoundRect(box, px * 0.1f, px * 0.1f, edge)
    val t = textPaint(android.graphics.Color.BLACK, half * 1.05f, bold = true)
    c.drawText(fmtKn(kn?.toDouble()), r, r - (t.ascent() + t.descent()) / 2, t)
    return bmp
}

/** Pin for one of the user's own map markers: a coloured disc with a symbol. */
fun markerBitmap(type: String, px: Int): Bitmap {
    val (color, glyph) = when (type) {
        "hazard" -> 0xFFE8453C.toInt() to "!"
        "nokite" -> 0xFF8E2DE2.toInt() to "✕"
        "launch" -> 0xFF2FBF71.toInt() to "L"
        "parking" -> 0xFF2F6FE0.toInt() to "P"
        else -> 0xFF607D8B.toInt() to "i"
    }
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val r = px / 2f
    c.drawCircle(r, r, r * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    c.drawCircle(r, r, r * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = px * 0.07f })
    val t = textPaint(android.graphics.Color.WHITE, r * 1.05f, bold = true)
    c.drawText(glyph, r, r - (t.ascent() + t.descent()) / 2, t)
    return bmp
}

/** Rain amount: one decimal under 10 mm, whole numbers above. */
fun fmtMm(mm: Double): String = if (mm < 10) "%.1f".format(mm) else mm.roundToInt().toString()
