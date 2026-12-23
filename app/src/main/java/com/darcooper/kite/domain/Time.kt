package com.darcooper.kite.domain

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val MINUTE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
private val DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM")
val CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * The clock to tell a time at a spot on, given how far the spot is from Greenwich. The phone's own
 * zone when both read the same at [atMs], because that one knows about daylight saving and an
 * offset does not. Without an offset, as in sessions saved by older versions, the phone's too.
 */
fun spotZone(utcOffsetSec: Int?, atMs: Long, phone: ZoneId = ZoneId.systemDefault()): ZoneId =
    if (utcOffsetSec == null || phone.rules.getOffset(Instant.ofEpochMilli(atMs)).totalSeconds == utcOffsetSec) phone
    else ZoneOffset.ofTotalSeconds(utcOffsetSec)

/**
 * How far a place's clocks are from Greenwich at [atMs]: as the forecast made at [madeMs] said,
 * [utcOffsetSec], and moved by what the clocks in its [zone] do in between, where its name is
 * known. Only that change is taken from the phone, whose own list of zones can be years old.
 */
fun offsetAt(zone: String, utcOffsetSec: Int, madeMs: Long, atMs: Long): Int {
    val rules = (if (zone.isEmpty()) null else runCatching { ZoneId.of(zone).rules }.getOrNull()) ?: return utcOffsetSec
    fun offset(ms: Long) = rules.getOffset(Instant.ofEpochMilli(ms)).totalSeconds
    return utcOffsetSec + offset(atMs) - offset(madeMs)
}

/** The hours [times] of a forecast made at [madeMs] as the clocks in [zone] show them. A forecast is told on one clock throughout, so once the clocks have changed its own hours are off. */
fun onTheClocks(times: List<String>, utcOffsetSec: Int, zone: String, madeMs: Long): List<String> {
    val shift = hourEpochs(times, utcOffsetSec).map { at -> if (at == null) 0 else offsetAt(zone, utcOffsetSec, madeMs, at * 1000) - utcOffsetSec }
    return if (shift.all { it == 0 }) times
    else times.mapIndexed { i, t -> if (shift[i] == 0) t else LocalDateTime.parse(t).plusSeconds(shift[i].toLong()).format(MINUTE_FMT) }
}

/** What to know when the clocks at [zone] change between two moments, or null when they do not. The forecast is told on one clock throughout. */
fun clockChange(zone: String, fromMs: Long, toMs: Long): String? {
    val next = runCatching { ZoneId.of(zone).rules }.getOrNull()?.nextTransition(Instant.ofEpochMilli(fromMs)) ?: return null
    val min = next.duration.toMinutes()
    if (min == 0L || next.instant.toEpochMilli() > toMs) return null
    val by = if (min % 60 == 0L) "${abs(min) / 60} h" else "${abs(min)} min"
    return "The clocks go ${if (min > 0) "forward" else "back"} $by on ${next.dateTimeBefore.format(DAY_FMT)}. " +
        "From then on, ${if (min > 0) "add $by to" else "take $by off"} the times shown here."
}

/** Index of the hourly slot containing [epochMs] in a series of ISO local [times], or -1. Where the clocks stand half an hour off, the slots may start on the half hour. */
fun indexForEpoch(times: List<String>, utcOffsetSec: Int, epochMs: Long): Int {
    val local = LocalDateTime.ofEpochSecond(Math.floorDiv(epochMs, 1000L), 0, ZoneOffset.ofTotalSeconds(utcOffsetSec))
    val now = local.format(MINUTE_FMT)
    val hourAgo = local.minusHours(1).format(MINUTE_FMT)
    return times.indexOfLast { it <= now && it > hourAgo }
}

/** "Sat 5 Dec" from an ISO local time such as 2026-12-05T14:00. */
fun dayLabel(isoLocal: String): String =
    LocalDateTime.parse(isoLocal).format(DAY_FMT)

/** "14:00" from an ISO local time, or the clock [plusMin] minutes later. Forecast hours may start on the half hour. */
fun clockOf(isoLocal: String, plusMin: Int = 0): String = LocalDateTime.parse(isoLocal).plusMinutes(plusMin.toLong()).format(CLOCK_FMT)

fun hourOf(isoLocal: String): Int = LocalDateTime.parse(isoLocal).hour

/** Label for a fractional index into [times], e.g. index 3.5 gives "Sat 03:30". */
fun timeLabelAt(times: List<String>, index: Double): String? {
    val base = times.getOrNull(index.toInt()) ?: return null
    val t = LocalDateTime.parse(base).plusMinutes(Math.round((index - index.toInt()) * 60))
    return t.format(DateTimeFormatter.ofPattern("EEE HH:mm"))
}
