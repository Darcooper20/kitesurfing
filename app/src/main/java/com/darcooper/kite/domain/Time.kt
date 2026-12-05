package com.darcooper.kite.domain

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val HOUR_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:00")

/** Index of the hourly slot containing [epochMs] in a series of ISO local [times], or -1. */
fun indexForEpoch(times: List<String>, utcOffsetSec: Int, epochMs: Long): Int {
    val local = LocalDateTime.ofEpochSecond(Math.floorDiv(epochMs, 1000L), 0, ZoneOffset.ofTotalSeconds(utcOffsetSec))
    return times.indexOf(local.format(HOUR_FMT))
}

/** Epoch millis for a local wall-clock hour, [daysAgo] days before [nowMs], at the given offset. */
fun epochForLocalHour(nowMs: Long, utcOffsetSec: Int, daysAgo: Int, hour: Int): Long {
    val zone = ZoneOffset.ofTotalSeconds(utcOffsetSec)
    val date = Instant.ofEpochMilli(nowMs).atOffset(zone).toLocalDate().minusDays(daysAgo.toLong())
    return date.atTime(hour, 0).toInstant(zone).toEpochMilli()
}

fun localHourOf(epochMs: Long, utcOffsetSec: Int): Int =
    Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSec)).hour

/** "Sat 5 Dec" from an ISO local time such as 2026-12-05T14:00. */
fun dayLabel(isoLocal: String): String =
    LocalDateTime.parse(isoLocal).format(DateTimeFormatter.ofPattern("EEE d MMM"))

fun hourOf(isoLocal: String): Int = LocalDateTime.parse(isoLocal).hour

/** Label for a fractional index into [times], e.g. index 3.5 gives "Sat 03:30". */
fun timeLabelAt(times: List<String>, index: Double): String? {
    val base = times.getOrNull(index.toInt()) ?: return null
    val t = LocalDateTime.parse(base).plusMinutes(Math.round((index - index.toInt()) * 60))
    return t.format(DateTimeFormatter.ofPattern("EEE HH:mm"))
}
