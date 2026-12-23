package com.darcooper.kite

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.RideState
import com.darcooper.kite.domain.rideAnswer
import com.darcooper.kite.domain.rideWindows
import com.darcooper.kite.domain.stormAhead
import com.darcooper.kite.domain.whyNotNow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The short answer at the top of a spot's page: can I ride now, and if not, when. */
class RideAnswerTest {
    private val range = RideRange(15.0, 30.0, false)

    /** Hours from Tue 22 Dec 00:00. Daylight 6 to 20. */
    private val times = List(120) { h -> "2026-12-%02dT%02d:00".format(22 + h / 24, h % 24) }
    private val day = List(120) { if (it % 24 in 6..20) 1 else 0 }
    private fun wind(vararg on: Pair<IntRange, Double>, calm: Double = 8.0) = List(120) { h -> on.firstOrNull { h in it.first }?.second ?: calm }

    /** St Kilda, where the sun sets at 20:42 on 22 Dec. */
    private fun spot(bearing: Int? = 180, mask: Int? = null, minLevel: Double? = null) =
        Spot("s", "Beach", -37.8615, 144.9690, seaBearing = bearing, minTideM = minLevel, dirMask = mask)
    private fun brief(speed: List<Double?>, dir: Double = 180.0, codes: List<Int?> = List(120) { 0 }, levels: List<Double?> = emptyList()) =
        Brief(times, 11 * 3600, speed, emptyList(), List(120) { dir }, day, codes, seaLevelM = levels)

    private fun answer(
        now: Int, speed: List<Double?>, codes: List<Int?> = List(120) { 0 }, bearing: Int? = 180, dir: Double = 180.0, mask: Int? = null,
        kite: (Double, Double) -> String? = { _, _ -> "12 m" }, unit: String = "kn", levels: List<Double?> = emptyList(), minLevel: Double? = null, min: Int = 10,
    ) = answer(spot(bearing, mask, minLevel), brief(speed, dir, codes, levels), java.time.LocalDateTime.parse(times[now]).plusMinutes(min.toLong()), kite, unit)

    /** The answer at [at] on the spot's own clock. */
    private fun answer(s: Spot, b: Brief, at: java.time.LocalDateTime, kite: (Double, Double) -> String? = { _, _ -> "12 m" }, unit: String = "kn", minHours: Int = 2): com.darcooper.kite.domain.RideAnswer {
        val ms = at.toEpochSecond(java.time.ZoneOffset.ofTotalSeconds(b.utcOffsetSec)) * 1000
        return rideAnswer(s, b, ms, rideWindows(s, b, range, com.darcooper.kite.domain.firstHour(s, b, ms), minHours = minHours, nowMs = ms), range, unit, minHours, kiteFor = kite)
    }

    @Test fun `in a window it says so and until when`() {
        val a = answer(14, wind(13..18 to 19.0))
        assertEquals(RideState.NOW, a.state)
        assertEquals("Rideable now, until 19:00", a.headline)
        assertEquals("About 19 kn S. Take the 12 m.", a.detail)
    }

    @Test fun `wind just off the land is a go that says so`() {
        val a = answer(14, wind(13..18 to 19.0), dir = 290.0)
        assertEquals("Rideable now, until 19:00", a.headline)
        assertEquals("About 19 kn WNW, slightly offshore. Take the 12 m.", a.detail)
        assertEquals("Now 19 kn NW, but it blows out to sea.", answer(14, wind(13..18 to 19.0), dir = 310.0).detail)
    }

    @Test fun `a tide limit without a sea level is said, not passed over`() {
        val note = " Tide not checked: no sea level for that time."
        assertEquals("About 19 kn S. Take the 12 m.$note", answer(14, wind(13..18 to 19.0), minLevel = 0.4).detail)
        assertTrue(answer(9, wind(14..18 to 19.0), minLevel = 0.4).detail.endsWith(note))
        assertEquals("known and high enough", "About 19 kn S. Take the 12 m.", answer(14, wind(13..18 to 19.0), minLevel = 0.4, levels = List(120) { 0.9 }).detail)
        assertEquals("known for the first hours only", "About 19 kn S. Take the 12 m.$note", answer(14, wind(13..18 to 19.0), minLevel = 0.4, levels = List(120) { if (it < 17) 0.9 else null }).detail)
    }

    @Test fun `before a window it gives the reason and the time`() {
        val a = answer(9, wind(14..18 to 19.0))
        assertEquals(RideState.LATER, a.state)
        assertEquals("Not now. Next: today, 14:00 to 19:00", a.headline)
        assertEquals("Now 8 kn, under your 15 to 30 kn. Then about 19 kn S. Take the 12 m.", a.detail)
    }

    @Test fun `at night it points to tomorrow`() {
        val a = answer(22, wind(0..119 to 19.0))
        assertEquals("Not now. Next: tomorrow, 06:00 to 20:43", a.headline)
        assertEquals("It is dark. Then about 19 kn S. Take the 12 m.", a.detail)
    }

    @Test fun `further off it names the date`() {
        assertEquals("Not now. Next: Fri 25 Dec, 10:00 to 14:00", answer(9, wind(24 * 3 + 10..24 * 3 + 13 to 20.0)).headline)
    }

    @Test fun `with nothing coming it says what the best hour is`() {
        val a = answer(9, wind(24 * 2 + 12..24 * 2 + 14 to 13.0))
        assertEquals(RideState.NONE, a.state)
        assertEquals("Nothing rideable in the next 4 days", a.headline)
        assertEquals("The strongest daylight hour is 13 kn, Thu 24 Dec at 12:00, under your 15 to 30 kn.", a.detail)
    }

    @Test fun `strong wind that never suits is not called weak`() {
        // In range all day but always off the beach.
        val a = answer(9, wind(0..119 to 20.0), dir = 0.0)
        assertEquals("Nothing rideable in the next 4 days", a.headline)
        assertEquals("Now 20 kn N, but it blows out to sea.", a.detail)
    }

    @Test fun `asked at night about a week that never works it does not just say it is dark`() {
        val a = answer(22, wind(0..119 to 20.0), dir = 0.0)
        assertEquals("There is enough wind at times, but never 2 good hours in a row.", a.detail)
    }

    @Test fun `too much wind all week says that`() {
        assertEquals("Now 40 kn, over your 15 to 30 kn.", answer(9, wind(calm = 40.0)).detail)
    }

    @Test fun `an hour that has begun counts for what is left of it`() {
        assertEquals("91 minutes, your 2 hours to the nearest one", "Rideable now, until 19:00", answer(17, wind(14..18 to 19.0), min = 29).headline)
        val a = answer(17, wind(14..18 to 19.0), min = 31)
        assertEquals(RideState.NONE, a.state)
        assertEquals("It is good now, but only until 19:00. You want at least 2 h.", a.detail)
    }

    @Test fun `the hour the sun rises in is not simply dark`() {
        // It rises at 05:55 on 23 Dec: too late for that hour to count.
        assertTrue(answer(24 + 5, wind(0..119 to 19.0), min = 10).detail.startsWith("The sun rises at 05:55. "))
        assertTrue(answer(24 + 5, wind(0..119 to 19.0), min = 57).detail.startsWith("The sun only rose at 05:55. "))
        assertTrue(answer(24 + 4, wind(0..119 to 19.0), min = 10).detail.startsWith("It is dark. "))
    }

    /** Hours from midnight on a day in January 2027 at St Kilda, with [kn] at some hours. The sun is up as it is there. */
    private fun january(day: Int, vararg kn: Pair<Int, Double>, calm: Double = 8.0): Brief {
        val from = java.time.LocalDateTime.of(2027, 1, day, 0, 0)
        val hours = List(72) { from.plusHours(it.toLong()) }
        return Brief(hours.map { it.toString() }, 11 * 3600, List(72) { kn.toMap()[it] ?: calm }, emptyList(), List(72) { 180.0 },
            hours.map { if (com.darcooper.kite.domain.sunIsUp(-37.8615, 144.9690, it.toEpochSecond(java.time.ZoneOffset.ofHours(11)))) 1 else 0 }, List(72) { 0 })
    }
    private fun january(day: Int, h: Int, m: Int, b: Brief) = answer(spot(), b, java.time.LocalDateTime.of(2027, 1, day, h, m))

    /** On 25 January the sun rises at 06:25. More than half of that hour is light, so at 06:01 the page said "Rideable now", in the dark. */
    @Test fun `before the sun is up it is not rideable now`() {
        val b = january(25, calm = 20.0)
        assertEquals("Not now. Next: today, 06:25 to 20:39", january(25, 6, 1, b).headline)
        assertEquals("The sun rises at 06:25. Then about 20 kn S. Take the 12 m.", january(25, 6, 1, b).detail)
        assertEquals("the minute before", RideState.LATER, january(25, 6, 24, b).state)
        assertEquals("Rideable now, until 20:39", january(25, 6, 25, b).headline)
        assertEquals("in the night", "Not now. Next: today, 06:25 to 20:39", january(25, 5, 30, b).headline)
        assertEquals("95 minutes, two hours to the nearest", "Not now. Next: today, 06:25 to 08:00", january(25, 6, 10, january(25, 6 to 20.0, 7 to 20.0)).headline)
    }

    /** On 5 January it rises at 06:04. */
    @Test fun `the light of the hour it rises in is its last part, and that hour is a daylight hour too`() {
        assertEquals("not 06:56", "It is good now, but only until 07:00. You want at least 2 h.", january(5, 6, 40, january(5, 6 to 18.0)).detail)
        assertEquals("still down", "There is enough wind at times, but never 2 good hours in a row.", january(5, 6, 2, january(5, 6 to 18.0)).detail)
        assertEquals("The strongest daylight hour is 14 kn, Tue 5 Jan at 06:00, under your 15 to 30 kn.", january(5, 5, 10, january(5, 6 to 14.0)).detail)
    }

    @Test fun `an hour that is mostly dark is no daylight hour`() {
        // Midwinter: the sun sets at 17:08.
        val b = winter.copy(speedKn = List(72) { if (it % 24 == 17) 14.0 else 8.0 })
        assertEquals("The strongest daylight hour is 8 kn, Mon 21 Jun at 10:00, under your 15 to 30 kn.", answer(spot(), b, java.time.LocalDateTime.of(2027, 6, 21, 10, 0)).detail)
    }

    @Test fun `the last hour of a window is not worth going for`() {
        val a = answer(18, wind(14..18 to 19.0, 24 + 14..24 + 18 to 19.0))
        assertEquals("Not now. Next: tomorrow, 14:00 to 19:00", a.headline)
        assertTrue(a.detail, a.detail.startsWith("It is good now, but only until 19:00."))
    }

    @Test fun `a spot with no beach direction carries the warning with it`() {
        val a = answer(14, wind(13..18 to 19.0), bearing = null)
        assertEquals("About 19 kn S. Take the 12 m. Beach direction not set: check it does not blow out to sea.", a.detail)
        assertFalse(answer(14, wind(13..18 to 19.0), bearing = null, mask = 1 shl 8).detail.contains("not set"))
    }

    @Test fun `rain and a near storm are in the answer`() {
        val codes = List(120) { when (it) { in 14..15 -> 61; 20 -> 95; else -> 0 } }
        assertEquals("About 19 kn S, rain 2 of 4 h, thunderstorm 2 h after. Take the 12 m.", answer(14, wind(13..18 to 19.0), codes).detail)
    }

    @Test fun `no kite that suits leaves the kite out`() {
        assertEquals("About 19 kn S.", answer(14, wind(13..18 to 19.0), kite = { _, _ -> null }).detail)
    }

    @Test fun `speeds follow the unit in Settings`() {
        val a = answer(9, wind(14..18 to 20.0), unit = "km/h")
        assertEquals("Now 15 km/h, under your 28 to 56 km/h. Then about 37 km/h S. Take the 12 m.", a.detail)
    }

    @Test fun `the reasons for not now, in the order that matters`() {
        fun why(kn: Double?, dir: Double? = 180.0, day: Int = 1, code: Int = 0, mask: Int? = null, bearing: Int? = 180, level: Double? = null, min: Double? = null) =
            whyNotNow(spot(bearing, mask, min), Brief(listOf(times[14]), 11 * 3600, listOf(kn), emptyList(), listOf(dir), listOf(day), listOf(code), seaLevelM = listOf(level)),
                java.time.Instant.parse("2026-12-22T03:10:00Z").toEpochMilli(), range, "kn")
        assertNull(why(18.0))
        assertEquals("It is dark.", why(18.0, day = 0, code = 95))
        assertEquals("Thunderstorm forecast now.", why(18.0, code = 95))
        assertEquals("No forecast for this hour.", why(null))
        assertEquals("Now 18 kn N, but it blows out to sea.", why(18.0, dir = 0.0))
        assertEquals("Now 18 kn S, not a direction that works here.", why(18.0, mask = 1))
        assertEquals("Now 18 kn S, but the tide is under this spot's limit.", why(18.0, level = 0.1, min = 0.4))
        assertNull("an unknown tide does not rule it out", why(18.0, level = null, min = 0.4))
    }

    // ---- What it says must fit the hours it is about ------------------------------------------------

    private val easing = wind(14..14 to 26.0, 15..15 to 22.0, 16..16 to 18.0, 17..19 to 15.0)

    @Test fun `now means the wind of this hour, and the kite for it`() {
        val a = answer(14, easing, kite = { kn, _ -> if (kn >= 20) "9 m" else "12 m" })
        assertEquals("Rideable now, until 20:00", a.headline)
        assertEquals("Now 26 kn S, then 15 to 22 kn. Take the 9 m.", a.detail)
        assertEquals("Now 18 kn S, then 15 kn. Take the 12 m.", answer(16, easing, kite = { kn, _ -> if (kn >= 20) "9 m" else "12 m" }).detail)
    }

    @Test fun `the kite for now is asked for with the strongest wind of the next hours`() {
        val asked = ArrayList<Pair<Double, Double>>()
        answer(14, wind(14..14 to 18.0, 15..15 to 24.0, 16..18 to 28.0), kite = { kn, peak -> asked += kn to peak; null })
        assertEquals("the shortest session worth going for is 2 h", listOf(18.0 to 24.0), asked)
    }

    @Test fun `for a later window the strongest hour is said and the kite must stand it`() {
        val asked = ArrayList<Pair<Double, Double>>()
        val a = answer(9, easing, kite = { kn, peak -> asked += kn to peak; "9 m" })
        assertEquals("Now 8 kn, under your 15 to 30 kn. Then about 19 kn S, up to 26 kn. Take the 9 m.", a.detail)
        assertEquals(26.0, asked.single().second, 0.0)
        assertFalse("a knot or two is not worth a word", answer(9, wind(14..16 to 19.0, 17..18 to 20.0)).detail.contains("up to"))
    }

    private fun stormAt(hour: Int) = List(120) { if (it == hour) 95 else 0 }

    @Test fun `it does not say go while a storm is due within two hours`() {
        val a = answer(14, wind(13..19 to 19.0), stormAt(16))
        assertEquals("Not now. Next: today, 18:00 to 20:00", a.headline)
        assertTrue(a.detail, a.detail.startsWith("Thunderstorm forecast around 16:00. Then about 19 kn S, thunderstorm 2 h before."))
        assertEquals("three hours off it may be ridden, and it says so", "Rideable now, until 15:00", answer(13, wind(13..19 to 19.0), stormAt(17)).headline)
    }

    /** Seen on an emulated phone: a green "Rideable now" two minutes after the hour of a forecast storm. */
    @Test fun `nor just after one, for it may come late`() {
        val a = answer(14, wind(13..19 to 19.0), stormAt(13), min = 2)
        assertEquals("Not now. Next: today, 15:00 to 20:00", a.headline)
        assertTrue(a.detail, a.detail.startsWith("Thunderstorm forecast around 13:00, and it may come late. Then about 19 kn S, thunderstorm 2 h before."))
        assertEquals("an hour later", "Rideable now, until 20:00", answer(15, wind(13..19 to 19.0), stormAt(13), min = 2).headline)
    }

    @Test fun `a window ends two hours before a storm, and the note counts from its end`() {
        val a = answer(9, wind(12..17 to 19.0), stormAt(18))
        assertEquals("Not now. Next: today, 12:00 to 16:00", a.headline)
        assertTrue(a.detail, a.detail.contains("thunderstorm 2 h after"))
    }

    /** Midwinter at St Kilda: the sun sets at 17:08. */
    private val winter = Brief(
        List(72) { h -> "2027-06-%02dT%02d:00".format(21 + h / 24, h % 24) }, 10 * 3600, List(72) { 20.0 }, emptyList(), List(72) { 180.0 },
        List(72) { if (it % 24 in 8..17) 1 else 0 }, List(72) { 0 },
    )
    private fun winter(h: Int, m: Int, minHours: Int = 2) = answer(spot(), winter, java.time.LocalDateTime.of(2027, 6, 21, h, m), minHours = minHours)

    @Test fun `the hour the sun sets in does not count in full`() {
        assertEquals("Rideable now, until 17:00", winter(14, 10).headline)
        assertEquals("Not now. Next: tomorrow, 08:00 to 17:00", winter(16, 55).headline)
        assertTrue(winter(17, 2, minHours = 1).detail.startsWith("The sun sets at 17:08."))
        assertTrue(winter(17, 45, minHours = 1).detail.startsWith("It is dark."))
    }

    @Test fun `a window into the evening ends at sunset`() {
        assertEquals("Rideable now, until 20:42", answer(14, wind(0..119 to 19.0)).headline)
        assertEquals("Not now. Next: tomorrow, 06:00 to 20:43", answer(22, wind(0..119 to 19.0)).headline)
        val late = answer(spot(), brief(wind(0..119 to 19.0)), java.time.LocalDateTime.of(2026, 12, 22, 20, 50), minHours = 1)
        assertTrue("after sunset the hour is over: " + late, late.detail.startsWith("It is dark."))
    }

    @Test fun `good for the hour only is not under two hours left today when more comes later`() {
        val a = answer(14, wind(14..14 to 19.0, 16..18 to 20.0))
        assertEquals("Not now. Next: today, 16:00 to 19:00", a.headline)
        assertTrue(a.detail, a.detail.startsWith("It is good now, but only until 15:00. Then about 20 kn S."))
    }

    @Test fun `it only speaks for the hours the forecast covers`() {
        assertEquals("Nothing rideable in the next 2 days", answer(9, List(120) { if (it < 57) 8.0 else null }).headline)
        assertEquals("Nothing rideable in the next 14 h", answer(9, List(120) { if (it < 23) 8.0 else null }).headline)
    }

    @Test fun `a storm line names the day`() {
        fun codes(at: Int) = List(120) { if (it == at) 95 else 0 }
        assertEquals("Thunderstorm forecast now. Stay off the water." to true, stormAhead(times, codes(14), 14))
        assertEquals("Thunderstorm forecast around 16:00. Stay off the water." to true, stormAhead(times, codes(16), 14))
        assertEquals("Thunderstorm forecast today around 20:00. Be off the water well before." to true, stormAhead(times, codes(20), 14))
        assertEquals("the case seen on the phone: 22:00, storm at 10:00 the next day",
            "Thunderstorm forecast tomorrow around 10:00." to false, stormAhead(times, codes(34), 22))
        assertNull(stormAhead(times, codes(34 + 24), 22))
        assertNull(stormAhead(times, emptyList(), 22))
    }
}
