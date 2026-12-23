package com.darcooper.kite.domain

import com.darcooper.kite.data.Spot
import java.time.LocalDate
import java.time.Month
import kotlin.math.abs
import kotlin.math.roundToInt

/** A day is only judged when this many of its 24 hours are known. */
private const val KNOWN_H = 20

/**
 * Hourly wind of a time gone by at one place, packed into two bytes an hour so that years of it
 * fit on a phone: speed in steps of half a knot, direction in steps of 2 degrees. The first hour
 * starts at [startSec].
 */
class PastWind(val startSec: Long, val kn: ByteArray, val dir: ByteArray) {
    val hours: Int get() = kn.size
    fun knAt(i: Int): Double? = (kn[i].toInt() and 0xFF).takeIf { it != GAP }?.let { it / 2.0 }
    fun dirAt(i: Int): Double? = (dir[i].toInt() and 0xFF).takeIf { it != GAP }?.let { it * 2.0 }

    companion object {
        private const val GAP = 255

        fun of(startSec: Long, kn: List<Double?>, dir: List<Double?>) = PastWind(
            startSec,
            ByteArray(kn.size) { i -> (kn[i]?.let { (it * 2).roundToInt().coerceIn(0, GAP - 1) } ?: GAP).toByte() },
            ByteArray(kn.size) { i -> (dir.getOrNull(i)?.let { (it / 2).roundToInt() % 180 } ?: GAP).toByte() },
        )
    }
}

/**
 * A day gone by at a spot, on the spot's own date: the length of its longest rideable window in
 * [hours] and, where that is long enough to go for, the average wind in it. [wrongWay] is a day
 * whose wind was in range long enough, but from a direction that does not work there.
 */
data class PastDay(val date: LocalDate, val hours: Int, val kn: Double?, val wrongWay: Boolean) {
    val rideable: Boolean get() = kn != null
}

/**
 * Judges each day of [w] at [spot]: [minHours] or more in a row of wind in [range], from a
 * direction that works, by daylight. Thunderstorms, gusts and the tide are not in it. Days are
 * told apart by the sun, so they turn over in the dark wherever the spot is, whatever its clocks do.
 */
fun pastDays(w: PastWind, spot: Spot, range: RideRange, minHours: Int = 2): List<PastDay> {
    val shift = (spot.lon / 15.0 * 3600).toLong()
    fun dayOf(i: Int) = Math.floorDiv(w.startSec + i * 3600L + shift, 86_400L)
    val out = ArrayList<PastDay>()
    var from = 0
    while (from < w.hours) {
        val day = dayOf(from)
        var until = from
        while (until < w.hours && dayOf(until) == day) until++
        if ((from until until).count { w.knAt(it) != null } >= KNOWN_H) out += pastDay(w, spot, range, minHours, LocalDate.ofEpochDay(day), from until until)
        from = until
    }
    return out
}

private fun pastDay(w: PastWind, spot: Spot, range: RideRange, minHours: Int, date: LocalDate, hours: IntRange): PastDay {
    // An hour is light when its middle is: then at least half of it is, see MIN_LIGHT_MIN.
    val windy = hours.filter { i -> w.knAt(i).let { it != null && it in range.lowKn..range.highKn } && sunIsUp(spot.lat, spot.lon, w.startSec + i * 3600L + 1800) }
    val best = longestRun(windy.filter { directionWorks(w.dirAt(it), spot.seaBearing, spot.dirMask) != false })
    val good = best.size >= minHours
    return PastDay(date, best.size, best.mapNotNull { w.knAt(it) }.takeIf { good }?.average(), wrongWay = !good && longestRun(windy).size >= minHours)
}

/** The longest run of numbers that follow each other in [sorted], the first of them when several are as long. */
private fun longestRun(sorted: List<Int>): List<Int> {
    var best = emptyList<Int>()
    var from = 0
    for (i in sorted.indices) {
        if (i > 0 && sorted[i] != sorted[i - 1] + 1) from = i
        if (i + 1 - from > best.size) best = sorted.subList(from, i + 1)
    }
    return best
}

/**
 * What a month was like: the [share] of its days that were rideable over all years looked at, and
 * in the worst and the best of them; what that comes to in days of such a month; how long the
 * window of a rideable day lasts and how hard it blows then, on average; and the share of days
 * lost to a direction that does not work ([wrongWay]).
 */
data class MonthOdds(
    val month: Int, val share: Double, val leastYear: Double, val mostYear: Double, val daysAMonth: Int,
    val hours: Double?, val kn: Double?, val wrongWay: Double,
)

/** The months that [days] cover, January first. */
fun monthOdds(days: List<PastDay>): List<MonthOdds> = days.groupBy { it.date.monthValue }.toSortedMap().map { (month, all) ->
    fun share(d: List<PastDay>) = d.count { it.rideable } / d.size.toDouble()
    val years = all.groupBy { it.date.year }.values.map(::share)
    val good = all.filter { it.rideable }
    MonthOdds(
        month, share(all), years.min(), years.max(), (share(all) * Month.of(month).length(false)).roundToInt(),
        good.map { it.hours }.average().takeIf { good.isNotEmpty() }, good.mapNotNull { it.kn }.average().takeIf { good.isNotEmpty() },
        all.count { it.wrongWay } / all.size.toDouble(),
    )
}

/**
 * How forecasts made [daysAhead] days earlier did over [judged] days, against what the same model
 * said on the day: it had [called] so many of the days rideable, and [came] of those were. [rideable]
 * days there were in all. [missKn] is the average difference between the two, by daylight.
 */
data class AheadOdds(val daysAhead: Int, val judged: Int, val called: Int, val came: Int, val rideable: Int, val missKn: Double) {
    /** Rideable days it had not called. */
    val missed: Int get() = rideable - came
}

/**
 * Sets the forecasts in [ahead], by how many days earlier they were made, against [last], the
 * model's last word on the same hours. That is still a model and not a measurement: what the wind
 * really did can be further off. Where it stayed dark there is nothing to judge.
 */
fun aheadOdds(last: PastWind, ahead: Map<Int, PastWind>, spot: Spot, range: RideRange, minHours: Int = 2): List<AheadOdds> {
    val truth = pastDays(last, spot, range, minHours).associateBy { it.date }
    return ahead.toSortedMap().mapNotNull { (days, said) ->
        val pairs = pastDays(said, spot, range, minHours).mapNotNull { d -> truth[d.date]?.let { d to it } }
        val misses = (0 until minOf(last.hours, said.hours)).mapNotNull { i ->
            val a = said.knAt(i) ?: return@mapNotNull null
            val b = last.knAt(i) ?: return@mapNotNull null
            if (sunIsUp(spot.lat, spot.lon, last.startSec + i * 3600L + 1800)) abs(a - b) else null
        }
        if (pairs.isEmpty() || misses.isEmpty()) null else AheadOdds(
            days, pairs.size, called = pairs.count { it.first.rideable }, came = pairs.count { it.first.rideable && it.second.rideable },
            rideable = pairs.count { it.second.rideable }, missKn = misses.average(),
        )
    }
}

/** Fewer days called rideable than this say nothing about the calls. */
const val MIN_CALLS = 5

/**
 * How many days ahead at least 7 of 10 days called rideable came true, with every shorter lead as
 * good: 0 when not even the day before, null when too few days were called to tell.
 */
fun trustedDays(odds: List<AheadOdds>): Int? {
    if ((odds.firstOrNull()?.called ?: 0) < MIN_CALLS) return null
    return odds.takeWhile { it.called >= MIN_CALLS && it.came >= 0.7 * it.called }.lastOrNull()?.daysAhead ?: 0
}

/** Months that lie side by side and are worth travelling for, in order, with the rideable days of the worst and the best of them. */
class Season(val months: List<Int>, val least: Int, val most: Int)

/** The best month and those on either side that have at least 8 of 10 of its rideable days. Null where even that one has under 3. */
fun bestSeason(odds: List<MonthOdds>): Season? {
    val top = odds.maxByOrNull { it.share }?.takeIf { it.daysAMonth >= 3 } ?: return null
    val good = odds.filter { it.share >= 0.8 * top.share }.associateBy { it.month }
    fun on(step: Int) = generateSequence(top.month) { (it - 1 + step + 12) % 12 + 1 }.drop(1).take(11).takeWhile { it in good }.toList()
    val after = on(1)
    val months = (on(-1).filter { it !in after }.reversed() + top.month + after)
    return Season(months, months.minOf { good.getValue(it).daysAMonth }, months.maxOf { good.getValue(it).daysAMonth })
}
