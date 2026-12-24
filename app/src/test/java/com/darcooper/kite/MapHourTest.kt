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

    /** The hours are those of three days from here on, Tue 22 Dec 2026 unless changed. At the made-up beach it is then light from 6 to 20 and the sun sets at 20:42. */
    private var day = LocalDateTime.of(2026, 12, 22, 0, 0)
    /** The beach is near Melbourne, or near Adelaide. There the clocks are half an hour off, and the slider goes by whole hours in Greenwich: it shows half past the hour. */
    private var zone = melbourne
    private val adelaide = ZoneId.of("Australia/Adelaide")
    private fun there(s: Spot) = if (zone == adelaide) s.copy(lat = -34.84, lon = 138.47) else s
    private val lights = HashMap<Pair<LocalDateTime, ZoneId>, List<Int>>()
    private val light get() = lights.getOrPut(day to zone) { there(place()).let { s -> List(72) { if (com.darcooper.kite.domain.sunIsUp(s.lat, s.lon, ms(it) / 1000)) 1 else 0 } } }
    private fun ms(hour: Int, minute: Int = 0) = day.plusHours(hour.toLong()).plusMinutes(minute.toLong()).toEpochSecond(zone.rules.getOffset(day)) * 1000
    private fun outlook(
        kn: List<Double?> = List(72) { 20.0 }, codes: Map<Int, Int?> = emptyMap(), level: (Int) -> Double? = { null }, dir: (Int) -> Double = { 200.0 }, loaded: Long = ms(14),
    ): Brief {
        val levels = List(72, level)
        return hours(kn, dirDeg = List(72, dir), codes = List(72) { if (it in codes) codes[it] else 1 }, isDay = light, levelM = if (levels.all { it == null }) emptyList() else levels, from = day.toString()).copy(fetchedAtMs = loaded, utcOffsetSec = zone.rules.getOffset(day).totalSeconds)
    }

    /** The word on [spot] at 14:10, or [ahead] hours from then. The wind is the outlook's own unless given. */
    private fun say(
        b: Brief? = outlook(), spot: Spot = there(place(200)), ahead: Int = 0, hour: Int = 14, minute: Int = 10, min: Int = 2, w: NowWind? = null, phone: ZoneId = zone,
    ): MapHour {
        val now = ms(hour, minute)
        val at = if (ahead > 0) (now / 3_600_000 + ahead) * 3_600_000 else now
        return mapHour(spot, w ?: b?.let { wind(it, hourShown(hour, minute, ahead)) } ?: NowWind(20.0, 24.0, 200.0, 0), b, range, at, now, min, phone)
    }
    /** The hour of the outlook that the moment [ahead] hours on lies in: near Adelaide that is one less before half past, unless the hours themselves start at half past. */
    private fun hourShown(hour: Int, minute: Int, ahead: Int) = hour + ahead - if (stopsBetween && ahead > 0 && minute < 30) 1 else 0
    /** Whether the slider stops in the middle of the outlook's hours. */
    private val stopsBetween get() = zone == adelaide && day.minute == 0
    private fun wind(b: Brief, i: Int) = NowWind(b.speedKn[i], b.gustKn[i], b.dirDeg[i], 0)

    @Test fun `good for long enough and everything checked is a go, and it says until when`() {
        assertEquals(MapHour(HourCall.GO, "Rideable until 20:42.", peakKn = 20.0), say())
        assertEquals("a later hour too", MapHour(HourCall.GO, "Rideable until 20:42.", peakKn = 20.0), say(ahead = 3))
    }

    @Test fun `with a thunderstorm three hours off there is no go, as the page says`() {
        val b = outlook(codes = mapOf(17 to 95))
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 15:00, before a thunderstorm around 17:00."), say(b))
        assertEquals("an hour is enough for this rider", MapHour(HourCall.GO, "Rideable until 15:00, before a thunderstorm around 17:00.", peakKn = 20.0), say(b, min = 1))
        assertEquals("well before it", MapHour(HourCall.GO, "Rideable until 15:00, before a thunderstorm around 17:00.", peakKn = 20.0), say(b, hour = 12))
    }

    @Test fun `the last good hour of a window is no go now, but it is part of the window when it lies ahead`() {
        val b = outlook(List(72) { if (it in 12..15) 20.0 else 8.0 })
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 16:00."), say(b, hour = 15))
        assertEquals(MapHour(HourCall.GO, "Rideable until 16:00.", peakKn = 20.0), say(b, ahead = 1))
        assertEquals("what has gone by does not count", MapHour(HourCall.MAYBE, "Rideable only until 16:00."), say(outlook(List(72) { if (it in 12..15) 20.0 else 8.0 }), min = 3, ahead = 1))
    }

    @Test fun `an hour that has begun counts for what is left of it`() {
        val b = outlook(loaded = ms(19))
        assertEquals("92 minutes to sunset", HourCall.GO, say(b, hour = 19, minute = 10).call)
        assertEquals("82 minutes", MapHour(HourCall.MAYBE, "Rideable only until 20:42."), say(b, hour = 19, minute = 20))
        val storm = outlook(codes = mapOf(17 to 95), loaded = ms(13))
        assertEquals("off the water in 100 minutes", HourCall.GO, say(storm, hour = 13, minute = 20).call)
        assertEquals("in 89", MapHour(HourCall.MAYBE, "Rideable only until 15:00, before a thunderstorm around 17:00."), say(storm, hour = 13, minute = 31))
        assertEquals("an hour ahead in the same window", HourCall.MAYBE, say(storm, hour = 13, minute = 31, ahead = 1).call)
        assertEquals("a window that has not begun is told in full hours", HourCall.GO, say(storm, hour = 12, minute = 59, ahead = 1).call)
    }

    @Test fun `without the spot's own forecast a kite needs daylight for long enough`() {
        val w = NowWind(20.0, 24.0, 200.0, 0)
        assertEquals(MapHour(HourCall.MAYBE, "Thunderstorms not checked.", peakKn = 20.0), say(null, hour = 19, minute = 10, w = w))
        assertEquals(MapHour(HourCall.MAYBE, "Less than 2 h of daylight left. Thunderstorms not checked."), say(null, hour = 20, minute = 5, w = w))
    }

    @Test fun `the kite has to stand the strongest wind of the hours a session needs`() {
        fun wind(vararg kn: Double) = outlook(List(72) { kn.getOrNull(it - 14) ?: kn.last() })
        assertEquals("the next hour is 26 kn", 26.0, say(wind(16.0, 26.0)).peakKn!!, 0.0)
        assertEquals("2 h from 14:50 reach into the third", 26.0, say(wind(16.0, 16.0, 26.0), minute = 50).peakKn!!, 0.0)
        assertEquals("the fourth is another matter", 16.0, say(wind(16.0, 16.0, 16.0, 26.0), minute = 50).peakKn!!, 0.0)
        assertEquals("of a later hour from its start on", 16.0, say(wind(16.0, 16.0, 16.0, 26.0), ahead = 1).peakKn!!, 0.0)
        assertEquals("the wind on the badge too", 24.0, say(wind(16.0), w = NowWind(24.0, 28.0, 200.0, 0)).peakKn!!, 0.0)
    }

    @Test fun `a thunderstorm just gone is told, as on the page`() {
        assertEquals("Rideable until 20:42, after a thunderstorm around 12:00.", say(outlook(codes = mapOf(12 to 95))).note)
        assertEquals("Rideable until 20:42, after a thunderstorm around 14:00.", say(outlook(codes = mapOf(14 to 95)), ahead = 3).note)
        assertEquals("four hours ago", "Rideable until 20:42.", say(outlook(codes = mapOf(10 to 95))).note)
        assertEquals("the one to come is told too", "Rideable until 15:00, after a thunderstorm around 10:00 and before one around 17:00.", say(outlook(codes = mapOf(10 to 95, 17 to 95)), hour = 12).note)
    }

    @Test fun `the hour after a forecast thunderstorm is closed too, and the next is no go yet, for it may come late`() {
        val b = outlook(codes = mapOf(13 to 95))
        assertEquals(MapHour(HourCall.NO, "Thunderstorm forecast around 13:00, and it may come late. Stay off the water.", warning = true), say(b))
        assertEquals("15:00", MapHour(HourCall.MAYBE, "Rideable until 20:42, after a thunderstorm around 13:00.", peakKn = 20.0), say(b, ahead = 1))
        assertEquals("16:00", HourCall.GO, say(b, ahead = 2).call)
        assertEquals("the one to come is told before the one gone by", "Thunderstorm forecast around 16:00. Stay off the water.", say(outlook(codes = mapOf(13 to 95, 16 to 95))).note)
    }

    @Test fun `a no for want of light says so`() {
        assertEquals("22:00", MapHour(HourCall.NO, "It is dark."), say(ahead = 8))
        assertEquals("now", MapHour(HourCall.NO, "It is dark."), say(outlook(loaded = ms(22)), hour = 22))
        assertEquals(MapHour(HourCall.NO, "The sun sets at 20:42."), say(outlook(loaded = ms(20)), hour = 20, minute = 20))
        assertEquals("without the spot's own forecast", MapHour(HourCall.NO, "It is dark."), say(null, hour = 22))
        assertEquals(MapHour(HourCall.NO, "Less than half an hour of daylight left."), say(null, hour = 20, minute = 20))
        assertEquals("a storm goes first", "Thunderstorm forecast around 22:00. Stay off the water.", say(outlook(codes = mapOf(22 to 95)), ahead = 8).note)
    }

    @Test fun `from five days ahead on there is no go, for the page does not look that far`() {
        val b = hours(List(240) { 20.0 }, isDay = List(240) { if (it % 24 in 6..20) 1 else 0 }, from = "2026-12-22T00:00").copy(fetchedAtMs = ms(14))
        assertEquals(HourCall.GO, say(b, ahead = 119).call)
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:44. 5 days or more ahead, so only a hint.", peakKn = 20.0), say(b, ahead = 120))
        // A window that begins with that very hour is not on the page.
        val then = b.copy(speedKn = List(240) { if (it >= 24 * 5 + 14) 20.0 else 8.0 })
        assertTrue(rideWindows(place(200), then, range, 14, 14 + com.darcooper.kite.domain.AHEAD_H).isEmpty())
        assertEquals(HourCall.MAYBE, say(then, ahead = 120).call)
    }

    /** On Sunday 4 April 2027 at 03:00 the clocks in Victoria go back an hour. The forecast keeps to the old time. */
    @Test fun `after the clocks have changed the times are those of the clocks then`() {
        val start = LocalDateTime.of(2027, 4, 3, 0, 0)
        val b = hours(List(72) { 20.0 }, isDay = List(72) { if (it % 24 in 8..19) 1 else 0 }, from = "2027-04-03T00:00")
        fun at(h: Int) = start.plusHours(h.toLong()).toEpochSecond(ZoneOffset.ofHours(11)) * 1000
        fun note(h: Int, zone: String, phone: ZoneId = melbourne, codes: Map<Int, Int> = emptyMap()) = b.copy(fetchedAtMs = at(12), zone = zone, weatherCode = List(72) { codes[it] ?: 1 })
            .let { mapHour(place(200), wind(it, h), it, range, at(h), at(12), 2, phone).note }
        assertEquals("the day before", "Rideable until 19:00.", note(15, "Australia/Melbourne"))
        assertEquals("the day after", "Rideable until 18:00.", note(24 + 15, "Australia/Melbourne"))
        assertEquals("without the name of the zone", "Rideable until 19:00 there.", note(24 + 15, ""))
        assertEquals("Rideable until 18:00 there.", note(24 + 15, "Australia/Melbourne", ZoneId.of("Europe/Lisbon")))
        assertEquals("Rideable until 16:00, before a thunderstorm around 18:00.", note(24 + 13, "Australia/Melbourne", codes = mapOf(24 + 19 to 95)))
    }

    /** On 5 January the sun rises at 06:04, on the 25th at 06:25, when the forecast has called the hour dark. */
    @Test fun `the hour of sunrise counts when half of it is light, but not before the sun is up`() {
        day = LocalDateTime.of(2027, 1, 5, 0, 0)
        val b = outlook(loaded = ms(6))
        assertEquals(MapHour(HourCall.GO, "Rideable until 20:46.", peakKn = 20.0), say(b, hour = 6, minute = 40))
        assertEquals("still night", HourCall.NO, say(outlook(loaded = ms(5)), hour = 5, minute = 40).call)
        assertEquals("only that hour, and to its end", "Rideable only until 07:00.", say(outlook(List(72) { if (it == 6) 20.0 else 8.0 }, loaded = ms(6)), hour = 6, minute = 40).note)
        day = LocalDateTime.of(2027, 1, 25, 0, 0)
        val dawn = outlook(loaded = ms(5))
        assertEquals(MapHour(HourCall.NO, "The sun rises at 06:25."), say(dawn, hour = 6, minute = 24))
        assertEquals(HourCall.GO, say(dawn, hour = 6, minute = 25).call)
        assertEquals("as an hour to come", MapHour(HourCall.GO, "Rideable from 06:25 until 20:39.", peakKn = 20.0), say(dawn, hour = 5, minute = 40, ahead = 1))
        assertEquals("the one after it", "Rideable until 20:39.", say(dawn, hour = 5, minute = 40, ahead = 2).note)
    }

    /** At 07:05 near Adelaide the slider's next stop is 07:30: the hour that has begun, but not the present. */
    @Test fun `a later moment in the hour that has begun does not go by the present darkness`() {
        zone = adelaide; day = LocalDateTime.of(2026, 7, 22, 0, 0)
        val b = outlook(loaded = ms(7))
        assertEquals(MapHour(HourCall.NO, "The sun rises at 07:18."), say(b, hour = 7, minute = 5))
        assertEquals("by half past it is up", MapHour(HourCall.GO, "Rideable from 07:18 until 17:00.", peakKn = 20.0), say(b, hour = 7, minute = 5, ahead = 1))
        assertEquals("as it said before that hour began", MapHour(HourCall.GO, "Rideable from 07:18 until 17:00.", peakKn = 20.0), say(b, hour = 6, minute = 50, ahead = 1))
    }

    /** Near Adelaide the slider stops at half past. In an hour in which the sun sets that leaves less than half an hour, however light the hour is as a whole. */
    @Test fun `of the hour the sun sets in only what is left from the moment shown counts`() {
        zone = adelaide; day = LocalDateTime.of(2026, 8, 22, 0, 0)
        val b = outlook(loaded = ms(17))
        assertEquals("17:30, seen from the afternoon", MapHour(HourCall.NO, "The sun sets at 17:50."), say(b, hour = 14, minute = 40, ahead = 3))
        assertEquals("16:30", MapHour(HourCall.GO, "Rideable until 17:50.", peakKn = 20.0), say(b, hour = 14, minute = 40, ahead = 2))
        assertEquals("17:30, seen from 17:10", MapHour(HourCall.NO, "The sun sets at 17:50."), say(b, hour = 17, minute = 10, ahead = 1))
        assertEquals("while now there are 40 minutes left", MapHour(HourCall.MAYBE, "Rideable only until 17:50."), say(b, hour = 17, minute = 10))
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
        assertEquals(MapHour(HourCall.MAYBE, "Thunderstorms not checked.", peakKn = 20.0), say(null))
        assertEquals(MapHour(HourCall.MAYBE, "Thunderstorms and tide not checked.", peakKn = 20.0), say(null, place(200, minTideM = 0.3)))
        assertEquals("the outlook ends before that day", MapHour(HourCall.MAYBE, "Thunderstorms not checked.", peakKn = 20.0), say(outlook(), ahead = 72, w = NowWind(20.0, 24.0, 200.0, 0)))
        assertEquals("an hour without weather", MapHour(HourCall.MAYBE, "Rideable until 20:42. Thunderstorms not checked.", peakKn = 20.0), say(outlook(codes = mapOf(17 to null))))
        assertEquals("beyond the hours it has to last", HourCall.GO, say(outlook(codes = mapOf(18 to null))).call)
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:42. Tide not checked.", peakKn = 20.0), say(outlook(), place(200, minTideM = 0.3)))
        assertEquals("the second hour is missing", HourCall.MAYBE, say(outlook(level = { if (it == 15) null else 0.9 }), place(200, minTideM = 0.3)).call)
        assertEquals("which way the beach faces", HourCall.MAYBE, say(spot = place()).call)
        assertEquals("a list of directions will do", HourCall.GO, say(spot = place(dirMask = 0xFFFF)).call)
        assertEquals("where the wind blows from is missing", HourCall.MAYBE, say(w = NowWind(20.0, 24.0, null, 0)).call)
    }

    @Test fun `the tide counts for the hours to come as well`() {
        val spot = place(200, minTideM = 0.3)
        assertEquals(MapHour(HourCall.NO, "The tide is under this spot's limit.", warning = true), say(outlook(level = { 0.1 }), spot))
        assertEquals(MapHour(HourCall.MAYBE, "Rideable only until 15:00."), say(outlook(level = { if (it < 15) 0.9 else 0.1 }), spot))
        assertEquals(MapHour(HourCall.GO, "Rideable until 20:42.", peakKn = 20.0), say(outlook(level = { 0.9 }), spot))
    }

    @Test fun `an outlook hours old is not good enough for a go, but its storms still count`() {
        assertEquals(HourCall.GO, say(outlook(loaded = ms(12, 10))).call)
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:42. By a forecast loaded 5 h ago.", peakKn = 20.0), say(outlook(loaded = ms(9))))
        assertEquals(HourCall.NO, say(outlook(codes = mapOf(16 to 95), loaded = ms(9))).call)
    }

    @Test fun `marginal wind is a maybe`() {
        assertEquals(MapHour(HourCall.MAYBE, "Rideable until 20:42.", peakKn = 15.5), say(outlook(List(72) { 15.5 })))
        assertEquals("showers bring squalls", listOf(HourCall.GO, HourCall.MAYBE), listOf(1, 80).map { code -> say(outlook(List(72) { 18.0 }, codes = mapOf(14 to code), dir = { 160.0 })).call })
    }

    @Test fun `the hour itself is judged by the wind shown on the badge`() {
        val b = outlook(List(72) { if (it == 14) 10.0 else 22.0 })
        assertEquals("at 14:50 it has nearly risen", MapHour(HourCall.GO, "Rideable until 20:42.", peakKn = 22.0), say(b, minute = 50, w = NowWind(20.0, 24.0, 200.0, 0)))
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
        var green = 0; var amber = 0; var other = 0; var storms = 0; var dawns = 0; var waits = 0; var begun = 0; var dusks = 0; var halves = 0
        // With the sun up at 05:55, 06:04, 06:25 and 06:37: 5, 56, 35 and 23 minutes of the hour it rises in are light.
        val days = listOf(LocalDateTime.of(2026, 12, 22, 0, 0), LocalDateTime.of(2027, 1, 5, 0, 0), LocalDateTime.of(2027, 1, 25, 0, 0), LocalDateTime.of(2027, 2, 5, 0, 0))
        // Near Adelaide at 07:18, 06:49 and 05:58, and it sets at 17:28, 17:50 and 20:29.
        val daysThere = listOf(LocalDateTime.of(2026, 7, 22, 0, 0), LocalDateTime.of(2026, 8, 22, 0, 0), LocalDateTime.of(2026, 12, 22, 0, 0))
        repeat(12_000) { n ->
            val where = r.nextInt(4)
            zone = if (where < 2) adelaide else melbourne
            // Half of those near Adelaide have hours that start at half past, as the app reads them. The others start on the hour, as Open-Meteo prints them.
            val half = where == 1
            // Now and then the sun is about to rise near Adelaide, and the next stop of the slider is in the same hour.
            val dawn = where == 0 && r.nextInt(5) == 0
            // Or the stop is half past the hour in which it sets.
            val evening = where == 0 && !dawn && r.nextInt(10) == 0
            day = if (dawn) daysThere[0] else if (evening) daysThere[1] else if (zone == adelaide) daysThere[r.nextInt(3)].plusMinutes(if (half) 30 else 0) else days[r.nextInt(4)]
            val min = 1 + r.nextInt(4)
            val spot = there(place(seaBearing = if (r.nextInt(6) > 0) 200 else null, minTideM = if (r.nextInt(3) == 0) 0.3 else null))
            val base = 12 + r.nextInt(12); val swing = r.nextInt(14); val phase = r.nextInt(24); val turn = r.nextInt(360); val veer = r.nextInt(8)
            val stormy = r.nextInt(3) == 0; val levels = r.nextInt(4) > 0
            val b = outlook(
                List(72) { h -> base + swing * sin((h + phase) / 4.0) }, codes = List(72) { h -> h to when { stormy && r.nextInt(12) == 0 -> 95; r.nextInt(10) == 0 -> 80; else -> 1 } }.toMap(),
                level = { h -> if (levels) 0.5 + 0.8 * sin((h + phase) / 2.0) else null }, dir = { h -> (200.0 + (if (n % 3 == 0) turn else 0) + veer * h) % 360 }, loaded = 0,
            )
            val hour = if (dawn) 7 else if (evening) 8 + r.nextInt(9) else if (r.nextInt(6) == 0) 6 else 4 + r.nextInt(20); val minute = r.nextInt(if (dawn) 18 else 60)
            val now = ms(hour, minute)
            val fresh = b.copy(fetchedAtMs = now - r.nextInt(3_600) * 1000L)
            // Now, at any later hour, or at sunrise tomorrow.
            val ahead = if (dawn) 1 else if (evening) 17 - hour + (if (minute < 30) 1 else 0) else if (r.nextBoolean()) 0 else if (r.nextInt(4) == 0) 30 - hour else 1 + r.nextInt(47 - hour)
            val shown = hourShown(hour, minute, ahead)
            val windows = rideWindows(spot, fresh, range, firstHour(spot, fresh, now), minHours = min, nowMs = now)
            var peak = 0.0
            val page = rideAnswer(spot, fresh, now, windows, range, "kn", min) { _, strongest -> peak = strongest; null }
            // Half past the hour the sun sets in is too late to begin, though that hour as a whole counts.
            val dusk = ahead > 0 && stopsBetween && light[shown] == 1 && light[shown + 1] == 0
            val window = if (ahead == 0) windows.firstOrNull().takeIf { page.state == RideState.NOW } else windows.firstOrNull { shown in it.start..it.end && !dusk }
            if (dusk && windows.any { shown in it.start..it.end }) dusks++
            val go = window != null
            val m = say(fresh, spot, ahead, hour, minute, min)
            val case = "case $n: $zone $day, $min h from hour $shown (now $hour:$minute, $ahead on), $m, ${fresh.speedKn.subList(hour, hour + 6)}"
            assertEquals(case, go, m.peakKn != null)
            assertEquals(case, go, m.call == HourCall.GO || m.call == HourCall.MAYBE && m.note?.startsWith("Rideable only") != true)
            if (window != null) {
                val note = m.note!!
                val opens = window.clock(fresh.times).take(5)
                val from = if (ahead > 0 && shown == window.start && !opens.endsWith(if (half) ":30" else ":00")) "from $opens " else ""
                if (from != "") { dawns++; if (shown == hour) begun++ }
                if (half) halves++
                assertTrue(case, note.startsWith("Rideable ${from}until ${window.endClock(fresh.times)}"))
                assertEquals(case, window.stormBeforeH != null, "after a thunderstorm" in note)
                assertEquals(case, window.stormAfterH != null, "before a thunderstorm" in note || "before one" in note)
                if (ahead == 0) assertEquals(case, peak, m.peakKn!!, 1e-9)
                if (window.stormBeforeH != null) storms++
            }
            if (m.call == HourCall.GO) {
                assertTrue(case, spot.directionKnown && (spot.minTideM == null || levels))
                assertFalse(case, m.note!!.contains("not checked"))
            }
            if (ahead == 0 && page.detail.startsWith("The sun rises") && windows.firstOrNull()?.start == hour) waits++
            when (m.call) { HourCall.GO -> green++; HourCall.MAYBE -> amber++; else -> other++ }
        }
        assertTrue("all kinds come up: $green green, $amber amber, $other other, $storms after a storm, $dawns from sunrise on, $begun of them in that very hour, $waits just before it, $dusks at dusk, $halves in hours from half past",
            green > 400 && amber > 400 && other > 400 && storms > 50 && dawns > 20 && waits > 20 && begun > 10 && dusks > 10 && halves > 400)
    }
}
