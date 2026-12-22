package com.darcooper.kite.domain

import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.ForecastSnapshot
import com.darcooper.kite.data.KeptForecasts
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.WindModel
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Epoch seconds of each ISO local hour in [times] ("2026-12-19T14:00"), null where one cannot be read. */
fun hourEpochs(times: List<String>, utcOffsetSec: Int): List<Long?> {
    val zone = ZoneOffset.ofTotalSeconds(utcOffsetSec)
    return times.map { runCatching { LocalDateTime.parse(it).toEpochSecond(zone) }.getOrNull() }
}

/** Hours of each download that are kept: enough to cover the rest of the day and the next. */
const val SNAPSHOT_HOURS = 48

/** A download older than this when a day begins says too little about that day to stand in for it. */
const val MAX_PREVIOUS_AGE_SEC = 30 * 3600L

/**
 * The hours of [f] that had not yet begun at [takenSec], up to [hours] of them, for every model.
 * Null when the forecast has no such hours left.
 */
fun snapshotOf(f: Forecast, takenSec: Long, hours: Int = SNAPSHOT_HOURS): ForecastSnapshot? {
    val epochs = hourEpochs(f.times, f.utcOffsetSec)
    val from = epochs.indexOfFirst { it != null && it >= takenSec }
    if (from < 0) return null
    val to = minOf(from + hours, f.times.size)
    fun cut(l: List<Double?>) = (from until to).map { l.getOrNull(it) }
    return ForecastSnapshot(takenSec, epochs[from]!!, f.models.map { ModelSeries(it.model, cut(it.speedKn), cut(it.gustKn), cut(it.dirDeg)) })
}

/** What this snapshot said for the hour starting at [hourSec], or null when that hour had begun before it was taken. */
fun ForecastSnapshot.sample(model: WindModel, hourSec: Long): WindSample? {
    if (hourSec < takenSec || hourSec < startSec || (hourSec - startSec) % 3600 != 0L) return null
    val i = ((hourSec - startSec) / 3600).toInt()
    val m = models.firstOrNull { it.model == model } ?: return null
    val kn = m.speedKn.getOrNull(i) ?: return null
    return WindSample(hourSec, kn, m.gustKn.getOrNull(i), m.dirDeg.getOrNull(i))
}

/**
 * What to keep after a download. The first download of a local day is kept for the whole day:
 * it is the forecast you would have gone by. [last] is the download before this one; when a new
 * day starts, the newest download from before it becomes [KeptForecasts.prev], unless it is too
 * old to say anything about today.
 */
fun keepForecasts(kept: KeptForecasts?, last: ForecastSnapshot?, fresh: ForecastSnapshot, utcOffsetSec: Int): KeptForecasts {
    val day = localDayStart(fresh.takenSec, utcOffsetSec)
    val first = kept?.first
    if (kept != null && first != null && first.takenSec >= day && first.takenSec <= fresh.takenSec) return kept
    val prev = listOfNotNull(last, first, kept?.prev).filter { it.takenSec < day }.maxByOrNull { it.takenSec }
        ?.takeIf { day - it.takenSec <= MAX_PREVIOUS_AGE_SEC }
    return KeptForecasts(first = fresh, prev = prev, early = kept?.early?.takeIf { it.takenSec in day..fresh.takenSec })
}

/**
 * What to keep after a background outlook was loaded for a starred spot. Only the first of a
 * local day is kept, and only when no full download has been made that day: it then covers the
 * hours before the day's first download.
 */
fun keepOutlook(kept: KeptForecasts?, outlook: ForecastSnapshot, utcOffsetSec: Int): KeptForecasts {
    val day = localDayStart(outlook.takenSec, utcOffsetSec)
    fun fromToday(s: ForecastSnapshot?) = s != null && s.takenSec in day..outlook.takenSec
    if (kept != null && (fromToday(kept.first) || fromToday(kept.early))) return kept
    return (kept ?: KeptForecasts()).copy(early = outlook)
}

/** Where a point of the chart's forecast line comes from. */
enum class ForecastKind {
    /** An hour still to come, from the newest forecast. */
    LATEST,
    /** An hour that has passed, as it was forecast before it happened. */
    EARLIER,
    /** An hour that has passed for which no earlier forecast is held: the model's current values, which have had the benefit of hindsight. */
    MODEL_NOW,
}

/** One hour of the forecast line. [takenSec] is when an [ForecastKind.EARLIER] forecast was downloaded, where known. */
data class ForecastPoint(val sample: WindSample, val kind: ForecastKind, val takenSec: Long? = null)

/**
 * The forecast line from [startSec] to [endSec]. Hours after [nowSec] come from [latest]. Hours
 * that have passed come from the forecast kept from before they happened: the day's early
 * outlook, else its first download, else the last one of the day before, else [dayBefore] (a
 * forecast made a day earlier, when one has been loaded). Only when none of those has the hour
 * are the model's current values used, marked as such.
 */
fun forecastLine(
    latest: List<WindSample>, kept: KeptForecasts?, model: WindModel, startSec: Long, endSec: Long, nowSec: Long,
    dayBefore: Map<Long, WindSample> = emptyMap(),
): List<ForecastPoint> = latest.filter { it.epochSec in startSec..endSec }.map { s ->
    if (s.epochSec > nowSec) return@map ForecastPoint(s, ForecastKind.LATEST)
    val snap = listOfNotNull(kept?.early, kept?.first, kept?.prev).firstOrNull { it.sample(model, s.epochSec) != null }
    when {
        snap != null -> ForecastPoint(snap.sample(model, s.epochSec)!!, ForecastKind.EARLIER, snap.takenSec)
        dayBefore[s.epochSec] != null -> ForecastPoint(dayBefore.getValue(s.epochSec), ForecastKind.EARLIER)
        else -> ForecastPoint(s, ForecastKind.MODEL_NOW)
    }
}

/** What the chart shows at one moment: the forecast for that hour and the station report nearest to it. */
data class Readout(val timeSec: Long, val actual: WindSample?, val forecast: ForecastPoint?)

/** A report further than this from the hour read is not that hour's wind. */
const val READOUT_REPORT_GAP_SEC = 45 * 60L

/** The readout for the forecast hour nearest [tSec], or for the nearest report when there is no forecast line. Null on an empty chart. */
fun readoutAt(line: List<ForecastPoint>, actual: List<WindSample>, tSec: Long): Readout? {
    val point = line.minByOrNull { abs(it.sample.epochSec - tSec) }
    val time = point?.sample?.epochSec ?: actual.minByOrNull { abs(it.epochSec - tSec) }?.epochSec ?: return null
    val report = actual.minByOrNull { abs(it.epochSec - time) }?.takeIf { abs(it.epochSec - time) <= READOUT_REPORT_GAP_SEC }
    return Readout(time, report, point)
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

/**
 * A readout in words: the time read, then what was measured and what was forecast, in the display
 * [unit]. A forecast for an hour that has passed says when it was made, because one made after
 * the hour proves nothing about how good the forecast was.
 */
fun readoutWords(r: Readout, unit: String, utcOffsetSec: Int): Pair<String, String> {
    val zone = ZoneOffset.ofTotalSeconds(utcOffsetSec)
    fun local(sec: Long) = LocalDateTime.ofEpochSecond(sec, 0, zone)
    fun wind(s: WindSample, gusts: Boolean): String =
        "${knTo(s.kn, unit).roundToInt()} $unit" + (s.dirDeg?.let { " " + compass(it) } ?: "") +
            (s.gustKn?.takeIf { gusts }?.let { ", gusts ${knTo(it, unit).roundToInt()}" } ?: "")
    val parts = ArrayList<String>()
    r.actual?.let { parts += "Measured " + wind(it, gusts = true) }
    r.forecast?.let { p ->
        val taken = p.takenSec
        parts += when {
            p.kind == ForecastKind.LATEST -> "Forecast " + wind(p.sample, gusts = true)
            p.kind == ForecastKind.MODEL_NOW -> "Model now says " + wind(p.sample, gusts = false) + " (no earlier forecast was kept)"
            taken == null -> "Forecast a day earlier was " + wind(p.sample, gusts = false)
            else -> {
                val sameDay = local(taken).toLocalDate() == local(r.timeSec).toLocalDate()
                "Forecast was " + wind(p.sample, gusts = false) + ", as of " + (if (sameDay) "" else local(taken).format(WEEKDAY) + " ") + local(taken).format(CLOCK)
            }
        }
    }
    return (local(r.timeSec).format(WEEKDAY) + " " + local(r.timeSec).format(CLOCK)) to parts.joinToString(" · ")
}

/**
 * How the station compared with the forecast over the passed hours of the chart. [honest] is true
 * when every forecast value used was made before its hour; then [takenSecs] lists when those
 * forecasts were downloaded and [dayBefore] says that some came from a forecast made a day
 * earlier. When it is false the comparison is with the model's current values and proves little.
 */
data class LineSummary(
    val hours: Int, val actualKn: Double, val forecastKn: Double,
    val honest: Boolean, val takenSecs: List<Long>, val dayBefore: Boolean,
)

/**
 * Averages of the station and of the forecast line over the whole hours from [startSec] to
 * [nowSec] that have both. Hours with a forecast made beforehand are used when there are at
 * least 2 of them; otherwise every passed hour is, marked as not honest. Null with fewer than 2.
 */
fun lineSummary(line: List<ForecastPoint>, actual: List<WindSample>, startSec: Long, nowSec: Long): LineSummary? {
    val o = hourlyObs(actual, line.firstOrNull()?.sample?.epochSec?.mod(3600L) ?: 0)
    val pairs = line.filter { it.kind != ForecastKind.LATEST && it.sample.epochSec in startSec..nowSec }
        .mapNotNull { p -> o[Math.floorDiv(p.sample.epochSec, 3600L)]?.let { p to it.first } }
    val earlier = pairs.filter { it.first.kind == ForecastKind.EARLIER }
    val honest = earlier.size >= 2
    val used = if (honest) earlier else pairs
    if (used.size < 2) return null
    return LineSummary(
        used.size, used.map { it.second }.average(), used.map { it.first.sample.kn }.average(), honest,
        takenSecs = if (honest) used.mapNotNull { it.first.takenSec }.distinct().sorted() else emptyList(),
        dayBefore = honest && used.any { it.first.takenSec == null },
    )
}

/** [s] as a sentence in the display [unit]. [dayStartSec] is the local midnight the chart starts at. */
fun summaryWords(s: LineSummary, unit: String, utcOffsetSec: Int, dayStartSec: Long): String {
    val zone = ZoneOffset.ofTotalSeconds(utcOffsetSec)
    fun local(sec: Long) = LocalDateTime.ofEpochSecond(sec, 0, zone)
    fun v(kn: Double) = "%.1f".format(Locale.ENGLISH, knTo(kn, unit))
    val head = "So far today (${s.hours} h) the station averaged ${v(s.actualKn)} $unit against "
    if (!s.honest) {
        return head + "${v(s.forecastKn)} from the model as it stands now. " +
            "That is not a test of the forecast: no forecast made before these hours is kept on this phone yet, and a model's past values are updated after the fact. " +
            "Each day's first forecast for this spot is kept from now on."
    }
    val today = local(dayStartSec).toLocalDate()
    val times = s.takenSecs.map { t -> (if (local(t).toLocalDate() == today) "" else local(t).format(WEEKDAY) + " ") + local(t).format(CLOCK) }
    val made = if (times.isEmpty()) "made a day earlier" else {
        val listed = if (times.size == 1) times[0] else times.dropLast(1).joinToString(", ") + " and " + times.last()
        "made beforehand (as of $listed" + (if (s.dayBefore) ", or a day earlier" else "") + ")"
    }
    val d = abs(s.actualKn - s.forecastKn)
    val tail = if (d < 1.0) "about the same." else "${v(d)} ${if (s.actualKn > s.forecastKn) "above" else "below"} it."
    return head + "a forecast of ${v(s.forecastKn)} $made, $tail"
}

/**
 * Stretches of night between [startSec] and [endSec], from hourly (time, daylight flag) pairs.
 * Each dark hour shades the half hour either side of it; neighbours are joined.
 */
fun nightSpans(hours: List<Pair<Long, Int?>>, startSec: Long, endSec: Long): List<Pair<Long, Long>> {
    val out = ArrayList<Pair<Long, Long>>()
    for ((t, isDay) in hours.sortedBy { it.first }) {
        if (isDay != 0) continue
        val a = maxOf(t - 1800, startSec)
        val b = minOf(t + 1800, endSec)
        if (b <= a) continue
        val last = out.lastOrNull()
        if (last != null && a <= last.second) out[out.size - 1] = last.first to maxOf(last.second, b) else out += a to b
    }
    return out
}

/** A wind direction arrow under the chart. [measured] ones come from the station, the rest from the forecast. */
data class DirMark(val timeSec: Long, val dirDeg: Double, val measured: Boolean)

/**
 * Direction arrows along the chart: every 2 hours on a one-day chart, every 6 on three days and
 * every 12 on five, at local clock hours that fall between the time labels. Up to now the
 * station's direction is used where it reported one near that time.
 */
fun directionMarks(
    line: List<ForecastPoint>, actual: List<WindSample>, startSec: Long, endSec: Long, nowSec: Long, utcOffsetSec: Int,
): List<DirMark> {
    val span = endSec - startSec
    val (step, phase) = when {
        span <= 86_400L -> 2 to 1
        span <= 3 * 86_400L -> 6 to 3
        else -> 12 to 6
    }
    val byHour = line.associateBy { it.sample.epochSec }
    val out = ArrayList<DirMark>()
    var t = startSec - Math.floorMod(startSec + utcOffsetSec, 3600L)
    while (t <= endSec) {
        val hr = (Math.floorMod(t + utcOffsetSec, 86_400L) / 3600).toInt()
        if (t in startSec..endSec && Math.floorMod(hr - phase, step) == 0) {
            val report = if (t <= nowSec) actual.filter { it.dirDeg != null && abs(it.epochSec - t) <= READOUT_REPORT_GAP_SEC }.minByOrNull { abs(it.epochSec - t) } else null
            val dir = report?.dirDeg ?: byHour[t]?.sample?.dirDeg
            if (dir != null) out += DirMark(t, dir, report != null)
        }
        t += 3600
    }
    return out
}

/** Spacing of the chart's horizontal grid lines in the display unit. */
fun axisStep(unit: String): Double = when (unit) {
    "km/h" -> 20.0
    "m/s" -> 5.0
    else -> 10.0
}

/** Top of the chart's axis: the grid line above [maxValue] with a little room, and never fewer than two steps. */
fun axisTop(maxValue: Double, unit: String): Double {
    val step = axisStep(unit)
    return (ceil(maxValue / step + 0.2) * step).coerceAtLeast(2 * step)
}
