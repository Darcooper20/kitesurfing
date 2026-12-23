package com.darcooper.kite

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Spot

/** A made-up beach (St Kilda's position) for tests of the ride rules. */
fun place(seaBearing: Int? = null, dirMask: Int? = null, minTideM: Double? = null, id: String = "s") =
    Spot(id, "Beach", -37.8615, 144.9690, seaBearing = seaBearing, minTideM = minTideM, dirMask = dirMask)

/** A made-up outlook, one value an hour from 08:00 on Tue 22 Dec 2026, Melbourne time: light, dry and from the south-south-west unless said otherwise. */
fun hours(
    speedKn: List<Double?>, dirDeg: List<Double?> = List(speedKn.size) { 200.0 }, codes: List<Int?> = List(speedKn.size) { 1 },
    isDay: List<Int?> = List(speedKn.size) { 1 }, levelM: List<Double?> = emptyList(), from: String = "2026-12-22T08:00",
): Brief {
    val start = java.time.LocalDateTime.parse(from)
    return Brief(List(speedKn.size) { start.plusHours(it.toLong()).toString() }, 11 * 3600, speedKn, speedKn.map { it?.times(1.2) }, dirDeg, isDay, codes, seaLevelM = levelM)
}

/** The map's word on [spot] on that Tuesday at 14:00, with the same wind before and after and nothing else against it. */
fun steady(kn: Double?, dirDeg: Double?, spot: Spot, range: com.darcooper.kite.domain.RideRange): com.darcooper.kite.domain.HourCall? {
    val now = java.time.Instant.parse("2026-12-22T03:00:00Z").toEpochMilli()
    val b = hours(List(12) { kn }, dirDeg = List(12) { dirDeg }).copy(fetchedAtMs = now)
    return com.darcooper.kite.domain.mapHour(spot, com.darcooper.kite.data.NowWind(kn, kn?.let { it + 4 }, dirDeg, now), b, range, now, now, minHours = 2).call
}
