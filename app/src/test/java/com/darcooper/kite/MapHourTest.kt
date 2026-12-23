package com.darcooper.kite

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.HourCall
import com.darcooper.kite.domain.MapHour
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.RideState
import com.darcooper.kite.domain.directionKnown
import com.darcooper.kite.domain.firstHour
import com.darcooper.kite.domain.mapHour
import com.darcooper.kite.domain.rideAnswer
import com.darcooper.kite.domain.rideWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.sin

/** What the map says of a spot at one hour. It goes by the rules of the spot's own page, so the two cannot disagree. Numbers are made up. */
class MapHourTest {
    private val range = RideRange(15.0, 30.0, false)
    private val melbourne = ZoneId.of("Australia/Melbourne")

    /** The hours of three days from Tue 22 Dec 2026, light from 6 to 20. At the made-up beach the sun sets at 20:42. */
    private val light = List(72) { if (it % 24 in 6..20) 1 else 0 }
    private fun ms(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 22, 0, 0).plusHours(hour.toLong()).plusMinutes(minute.toLong()).toEpochSecond(ZoneOffset.ofHours(11)) * 1000
    private fun outlook(
        kn: List<Double?> = List(72) { 20.0 }, codes: Map<Int, Int?> = emptyMap(), level: (Int) -> Double? = { null }, dir: (Int) -> Double = { 200.0 }, loaded: Long = ms(14),
    ): Brief {
        val levels = List(72, level)
        return hours(kn, dirDeg = List(72, dir), codes = List(72) { if (it in codes) codes[it] else 1 }, isDay = light, levelM = if (levels.all { it == null }) emptyList() else levels, from = "2026-12-22T00:00").copy(fetchedAtMs = loaded)
    }

    /** The word on [spot] at 14:10, or [ahead] hours from then. The wind is the outlook's own unless given. */
    private fun say(
        b: Brief? = outlook(), spot: Spot = place(200), ahead: Int = 0, hour: Int = 14, minute: Int = 10, min: Int = 2, w: NowWind? = null, phone: ZoneId = melbourne,
    ): MapHour {
        val now = ms(hour, minute)
        val at = if (ahead > 0) ms(hour + ahead) else now
        return mapHour(spot, w ?: b?.let { wind(it, hour + ahead) } ?: NowWind(20.0, 24.0, 200.0, 0), b, range, at, now, min, phone)
    }
    private fun wind(b: Brief, i: Int) = NowWind(b.speedKn[i], b.gustKn[i], b.dirDeg[i], 0)

    @Test fun `good for long enough and everything checked is a go, and it says until when`() {
        assertEquals(MapHour(HourCall.GO, "Rideable until 20:42.", kite = true), say())
        assertEquals("a later hour too", MapHour(HourCall.GO, "Rideable until 20:42.", kite = true), say(ahead = 3))
    }

    @Test fun `with a thunderstorm three hours off there is no go, as the page says`() {
        val b = outlook(codes = mapOf(17 to 95))
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 15:00, before a thunderstorm around 17:00."), say(b))
        assertEquals("an hour is enough for this rider", MapHour(HourCall.GO, "Rideable until 15:00, before a thunderstorm around 17:00.", kite = true), say(b, min = 1))
        assertEquals("well before it", MapHour(HourCall.GO, "Rideable until 15:00, before a thunderstorm around 17:00.", kite = true), say(b, hour = 12))
    }

    @Test fun `the last good hour of a window is no go now, but it is part of the window when it lies ahead`() {
        val b = outlook(List(72) { if (it in 12..15) 20.0 else 8.0 })
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 16:00."), say(b, hour = 15))
        assertEquals(MapHour(HourCall.GO, "Rideable until 16:00.", kite = true), say(b, ahead = 1))
        assertEquals("what has gone by does not count", MapHour(HourCall.MAYBE, "Rideable only until 16:00."), say(outlook(List(72) { if (it in 12..15) 20.0 else 8.0 }), min = 3, ahead = 1))
    }

    @Test fun `dusk is too short as well`() {
        val b = outlook(loaded = ms(19))
        assertEquals(HourCall.GO, say(b, hour = 19).call)
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 20:42."), say(b, hour = 20, minute = 5))
        assertEquals("under half an hour of light", HourCall.NO, say(b, hour = 20, minute = 20).call)
    }

    @Test fun `a thunderstorm now or within two hours rules it out, whatever the wind`() {
        assertEquals(MapHour(HourCall.NO, "Thunderstorm forecast now. Stay off the water.", warning = true), say(outlook(codes = mapOf(14 to 95))))
        assertEquals(MapHour(HourCall.NO, "Thunderstorm forecast around 16:00. Stay off the water.", warning = true), say(outlook(codes = mapOf(16 to 95))))
        assertEquals("a later hour is not now", "Thunderstorm forecast around 17:00. Stay off the water.", say(outlook(codes = mapOf(17 to 95)), ahead = 3).note)
        assertEquals("light wind", "Thunderstorm forecast around 16:00. Stay off the water.", say(outlook(codes = mapOf(16 to 95)), w = NowWind(4.0, 6.0, 200.0, 0)).note)
        assertEquals("the wind did not load", MapHour(null, "Thunderstorm forecast around 16:00. Stay off the water.", warning = true), say(outlook(codes = mapOf(16 to 95)), w = NowWind(null, null, null, 0)))
    }

    @Test fun `wind out to sea stays the red warning`() {
        assertEquals(HourCall.OFFSHORE, say(outlook(dir = { 20.0 })).call)
        assertEquals("with a storm too", "Thunderstorm forecast now. Stay off the water.", say(outlook(dir = { 20.0 }, codes = mapOf(14 to 95))).note)
        assertEquals("a breeze is only a no", HourCall.NO, say(outlook(List(72) { 5.0 }, dir = { 20.0 })).call)
        assertNull(say(outlook(dir = { 20.0 })).note)
    }

    @Test fun `what was not checked is never a go`() {
        assertEquals(MapHour(HourCall.MAYBE, "Thunderstorms not checked.", kite = true), say(null))
        assertEquals(MapHour(HourCall.MAYBE, "Thunderstorms and tide not checked.", kite = true), say(null, place(200, minTideM = 0.3)))
        assertEquals("the outlook ends before that day", MapHour(HourCall.MAYBE, "Thunderstorms not checked.", kite = true), say(outlook(), ahead = 72, w = NowWind(20.0, 24.0, 200.0, 0)))
        assertEquals("an hour without weather", MapHour(HourCall.MAYBE, "Rideable until 20:42. Thunderstorms not checked.", kite = true), say(outlook(codes = mapOf(17 to null))))
        assertEquals("beyond the hours it has to last", HourCall.GO, say(outlook(codes = mapOf(18 to null))).call)
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:42. Tide not checked.", kite = true), say(outlook(), place(200, minTideM = 0.3)))
        assertEquals("the second hour is missing", HourCall.MAYBE, say(outlook(level = { if (it == 15) null else 0.9 }), place(200, minTideM = 0.3)).call)
        assertEquals("which way the beach faces", HourCall.MAYBE, say(spot = place()).call)
        assertEquals("a list of directions will do", HourCall.GO, say(spot = place(dirMask = 0xFFFF)).call)
        assertEquals("where the wind blows from is missing", HourCall.MAYBE, say(w = NowWind(20.0, 24.0, null, 0)).call)
    }

    @Test fun `the tide counts for the hours to come as well`() {
        val spot = place(200, minTideM = 0.3)
        assertEquals(MapHour(HourCall.NO, "The tide is under this spot's limit.", warning = true), say(outlook(level = { 0.1 }), spot))
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 15:00."), say(outlook(level = { if (it < 15) 0.9 else 0.1 }), spot))
        assertEquals(MapHour(HourCall.GO, "Rideable until 20:42.", kite = true), say(outlook(level = { 0.9 }), spot))
    }

    @Test fun `an outlook hours old is not good enough for a go, but its storms still count`() {
        assertEquals(HourCall.GO, say(outlook(loaded = ms(12, 10))).call)
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:42. By a forecast loaded 5 h ago.", kite = true), say(outlook(loaded = ms(9))))
        assertEquals(HourCall.NO, say(outlook(codes = mapOf(16 to 95), loaded = ms(9))).call)
    }

    @Test fun `marginal wind is a maybe`() {
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:42.", kite = true), say(outlook(List(72) { 15.5 })))
        assertEquals("showers bring squalls", listOf(HourCall.GO, HourCall.MAYBE), listOf(1, 80).map { code -> say(outlook(List(72) { 18.0 }, codes = mapOf(14 to code), dir = { 160.0 })).call })
    }

    @Test fun `the hour itself is judged by the wind shown on the badge`() {
        val b = outlook(List(72) { if (it == 14) 10.0 else 22.0 })
        assertEquals("at 14:50 it has nearly risen", MapHour(HourCall.GO, "Rideable until 20:42.", kite = true), say(b, minute = 50, w = NowWind(20.0, 24.0, 200.0, 0)))
        assertEquals(MapHour(HourCall.NO), say(b))
    }

    @Test fun `with the phone on other clocks the times are marked`() {
        val lisbon = ZoneId.of("Europe/Lisbon")
        assertEquals("Rideable only until 15:00 there, before a thunderstorm around 17:00 there.", say(outlook(codes = mapOf(17 to 95)), phone = lisbon).note)
        assertEquals("Thunderstorm forecast around 16:00 there. Stay off the water.", say(outlook(codes = mapOf(16 to 95)), phone = lisbon).note)
    }

    /**
     * The map set against the page for thousands of made-up forecasts, now and at a later hour. Where the page
     * gives a go the map does not say no, and a green badge is always a go on the page.
     */
    @Test fun `the map and the page agree`() {
        val r = java.util.Random(20261223)
        var green = 0; var amber = 0; var other = 0
        repeat(6_000) { n ->
            val min = 1 + r.nextInt(4)
            val spot = place(seaBearing = if (r.nextInt(6) > 0) 200 else null, minTideM = if (r.nextInt(3) == 0) 0.3 else null)
            val base = 12 + r.nextInt(12); val swing = r.nextInt(14); val phase = r.nextInt(24); val turn = r.nextInt(360); val veer = r.nextInt(8)
            val stormy = r.nextInt(3) == 0; val levels = r.nextInt(4) > 0
            val b = outlook(
                List(72) { h -> base + swing * sin((h + phase) / 4.0) }, codes = List(72) { h -> h to when { stormy && r.nextInt(12) == 0 -> 95; r.nextInt(10) == 0 -> 80; else -> 1 } }.toMap(),
                level = { h -> if (levels) 0.5 + 0.8 * sin((h + phase) / 2.0) else null }, dir = { h -> (200.0 + (if (n % 3 == 0) turn else 0) + veer * h) % 360 }, loaded = 0,
            )
            val hour = 4 + r.nextInt(20); val minute = r.nextInt(60)
            val now = ms(hour, minute)
            val fresh = b.copy(fetchedAtMs = now - r.nextInt(3_600) * 1000L)
            val ahead = if (r.nextBoolean()) 0 else 1 + r.nextInt(47 - 24 + 24 - hour % 24)
            val windows = rideWindows(spot, fresh, range, firstHour(spot, fresh, now), minHours = min)
            val go = if (ahead == 0) rideAnswer(spot, fresh, now, windows, range, "kn", min) { _, _ -> null }.state == RideState.NOW else windows.any { hour + ahead in it.start..it.end }
            val m = say(fresh, spot, ahead, hour, minute, min)
            val case = "case $n: $min h from ${hour + ahead}:00 (now $hour:$minute), $m, ${fresh.speedKn.subList(hour, hour + 6)}"
            assertEquals(case, go, m.kite)
            assertEquals(case, go, m.call == HourCall.GO || m.call == HourCall.MAYBE && m.note?.contains("only until") != true)
            if (m.call == HourCall.GO) {
                assertTrue(case, spot.directionKnown && (spot.minTideM == null || levels))
                assertFalse(case, m.note!!.contains("not checked"))
            }
            when (m.call) { HourCall.GO -> green++; HourCall.MAYBE -> amber++; else -> other++ }
        }
        assertTrue("all kinds come up: $green green, $amber amber, $other other", green > 400 && amber > 400 && other > 400)
    }
}
