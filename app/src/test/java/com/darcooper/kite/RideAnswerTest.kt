package com.darcooper.kite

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

    private fun answer(
        now: Int, speed: List<Double?>, codes: List<Int?> = List(120) { 0 }, bearing: Int? = 180, dir: Double = 180.0, mask: Int? = null,
        kite: (Double) -> String? = { "12 m" }, unit: String = "kn", levels: List<Double?> = emptyList(), minLevel: Double? = null,
    ) = rideAnswer(
        times, now, rideWindows(speed, emptyList(), List(120) { dir }, day, codes, bearing, range, now, 120, 2, levels, minLevel, mask),
        speed, List(120) { dir }, day, codes, bearing, mask, range, levels, minLevel, kite, unit,
    )

    @Test fun `in a window it says so and until when`() {
        val a = answer(14, wind(13..18 to 19.0))
        assertEquals(RideState.NOW, a.state)
        assertEquals("Rideable now, until 19:00", a.headline)
        assertEquals("About 19 kn S. Take the 12 m.", a.detail)
    }

    @Test fun `a tide limit without a sea level is said, not passed over`() {
        val note = " Tide not checked: no sea level for that time."
        assertEquals("About 19 kn S. Take the 12 m.$note", answer(14, wind(13..18 to 19.0), minLevel = 0.4).detail)
        assertTrue(answer(9, wind(14..18 to 19.0), minLevel = 0.4).detail.endsWith(note))
        assertEquals("known and high enough", "About 19 kn S. Take the 12 m.", answer(14, wind(13..18 to 19.0), minLevel = 0.4, levels = List(120) { 0.9 }).detail)
    }

    @Test fun `before a window it gives the reason and the time`() {
        val a = answer(9, wind(14..18 to 19.0))
        assertEquals(RideState.LATER, a.state)
        assertEquals("Not now. Next: today, 14:00 to 19:00", a.headline)
        assertEquals("Now 8 kn, under your 15 to 30 kn. Then about 19 kn S. Take the 12 m.", a.detail)
    }

    @Test fun `at night it points to tomorrow`() {
        val a = answer(22, wind(0..119 to 19.0))
        assertEquals("Not now. Next: tomorrow, 06:00 to 21:00", a.headline)
        assertEquals("It is dark. Then about 19 kn S. Take the 12 m.", a.detail)
    }

    @Test fun `further off it names the date`() {
        assertEquals("Not now. Next: Fri 25 Dec, 10:00 to 14:00", answer(9, wind(24 * 3 + 10..24 * 3 + 13 to 20.0)).headline)
    }

    @Test fun `with nothing coming it says what the best hour is`() {
        val a = answer(9, wind(24 * 2 + 12..24 * 2 + 14 to 13.0))
        assertEquals(RideState.NONE, a.state)
        assertEquals("Nothing rideable in the next 5 days", a.headline)
        assertEquals("The strongest daylight hour is 13 kn, Thu 24 Dec at 12:00, under your 15 to 30 kn.", a.detail)
    }

    @Test fun `strong wind that never suits is not called weak`() {
        // In range all day but always off the beach.
        val a = answer(9, wind(0..119 to 20.0), dir = 0.0)
        assertEquals("Nothing rideable in the next 5 days", a.headline)
        assertEquals("Now 20 kn N, but it blows out to sea.", a.detail)
    }

    @Test fun `asked at night about a week that never works it does not just say it is dark`() {
        val a = answer(22, wind(0..119 to 20.0), dir = 0.0)
        assertEquals("There is enough wind at times, but never 2 good hours in a row.", a.detail)
    }

    @Test fun `too much wind all week says that`() {
        assertEquals("Now 40 kn, over your 15 to 30 kn.", answer(9, wind(calm = 40.0)).detail)
    }

    @Test fun `the last hour of a window is not worth going for`() {
        val a = answer(18, wind(14..18 to 19.0, 24 + 14..24 + 18 to 19.0))
        assertEquals("Not now. Next: tomorrow, 14:00 to 19:00", a.headline)
        assertTrue(a.detail, a.detail.startsWith("Under 2 h of it left today."))
    }

    @Test fun `a spot with no beach direction carries the warning with it`() {
        val a = answer(14, wind(13..18 to 19.0), bearing = null)
        assertEquals("About 19 kn S. Take the 12 m. Beach direction not set: check it does not blow out to sea.", a.detail)
        assertFalse(answer(14, wind(13..18 to 19.0), bearing = null, mask = 1 shl 8).detail.contains("not set"))
    }

    @Test fun `rain and a near storm are in the answer`() {
        val codes = List(120) { when (it) { in 14..15 -> 61; 20 -> 95; else -> 0 } }
        assertEquals("About 19 kn S, rain 2 of 5 h, thunderstorm 2 h after. Take the 12 m.", answer(14, wind(13..18 to 19.0), codes).detail)
    }

    @Test fun `no kite that suits leaves the kite out`() {
        assertEquals("About 19 kn S.", answer(14, wind(13..18 to 19.0), kite = { null }).detail)
    }

    @Test fun `speeds follow the unit in Settings`() {
        val a = answer(9, wind(14..18 to 20.0), unit = "km/h")
        assertEquals("Now 15 km/h, under your 28 to 56 km/h. Then about 37 km/h S. Take the 12 m.", a.detail)
    }

    @Test fun `the reasons for not now, in the order that matters`() {
        fun why(kn: Double?, dir: Double? = 180.0, day: Int = 1, code: Int = 0, mask: Int? = null, bearing: Int? = 180, level: Double? = null, min: Double? = null) =
            whyNotNow(kn, dir, bearing, day, code, range, mask, level, min, "kn")
        assertNull(why(18.0))
        assertEquals("It is dark.", why(18.0, day = 0, code = 95))
        assertEquals("Thunderstorm forecast now.", why(18.0, code = 95))
        assertEquals("No forecast for this hour.", why(null))
        assertEquals("Now 18 kn N, but it blows out to sea.", why(18.0, dir = 0.0))
        assertEquals("Now 18 kn S, not a direction that works here.", why(18.0, mask = 1))
        assertEquals("Now 18 kn S, but the tide is under this spot's limit.", why(18.0, level = 0.1, min = 0.4))
        assertNull("an unknown tide does not rule it out", why(18.0, level = null, min = 0.4))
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
