package com.darcooper.kite

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Settings
import com.darcooper.kite.domain.KiteRange
import com.darcooper.kite.domain.kiteFor
import com.darcooper.kite.domain.learnRange
import com.darcooper.kite.domain.predictedPower
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.rideRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the sessions say about a kite must not reach far beyond the wind that was really ridden. */
class KiteRangeTest {
    private val nine = Kite("k9", "9 m", 9.0)
    private val twelve = Kite("k12", "12 m", 12.0)
    private fun s(kn: Double, power: Int, kite: String = "k9", spot: String? = null) = Session("$kite $kn $power $spot", 0, spot, "", kite, kn, null, null, power)

    /** Underpowered once, fine ever since. The line through these runs from 6 to 43 kn. */
    private val mostlyFine = listOf(s(14.0, -1), s(18.0, 0), s(20.0, 0), s(22.0, 0), s(24.0, 0), s(25.0, 0), s(26.0, 0), s(28.0, 0))

    @Test fun `a limit stays close to the wind that was ridden`() {
        val r = learnRange("k9", mostlyFine)
        assertEquals(KiteRange.Method.FIT, r.method)
        assertEquals("felt underpowered at 14: that is the limit", 14.0, r.lowKn!!, 0.01)
        assertEquals("never too much yet, so just past the strongest session", 30.0, r.highKn!!, 0.01)
        val ride = rideRange(listOf(nine), mostlyFine, Settings())
        assertEquals(14.0, ride.lowKn, 0.01); assertEquals(30.0, ride.highKn, 0.01)
        val other = learnRange("k9", listOf(s(14.0, 0), s(18.0, 0), s(22.0, 0), s(24.0, 1)))
        assertEquals(12.0, other.lowKn!!, 0.01); assertEquals(24.0, other.highKn!!, 0.01)
    }

    @Test fun `limits felt on both sides are left as fitted`() {
        val r = learnRange("k9", listOf(s(14.0, -2), s(18.0, -1), s(22.0, 0), s(26.0, 1), s(30.0, 2)))
        assertEquals(18.0, r.lowKn!!, 0.01); assertEquals(26.0, r.highKn!!, 0.01)
    }

    @Test fun `wind that felt ideal is still called ideal, a gale is not`() {
        fun at(kn: Double) = rankKites(listOf(nine), mostlyFine, kn).single()
        assertEquals("Ideal", at(28.0).label)
        assertEquals("Overpowered", at(40.0).label); assertEquals(0, at(40.0).score)
        assertEquals("Far too small", at(7.0).label)
        assertNull(kiteFor(listOf(nine), mostlyFine, 40.0))
    }

    @Test fun `a range whose limit nobody has felt is not trusted highly`() {
        assertNotEquals("High", learnRange("k9", mostlyFine).confidence)
        assertEquals("High", learnRange("k9", mostlyFine + s(30.0, 1) + s(32.0, 1) + s(12.0, -1)).confidence)
    }

    @Test fun `sessions that were all too light put the ideal wind just past them`() {
        val light = listOf(s(10.0, -2), s(12.0, -2), s(14.0, -1))
        val r = learnRange("k9", light)
        assertEquals("the line crosses underpowered here", 14.67, r.lowKn!!, 0.01)
        assertEquals("half a range past the strongest one", 18.0, r.sweetKn!!, 0.01); assertEquals(20.0, r.highKn!!, 0.01)
        assertEquals("Ideal", rankKites(listOf(nine), light, 19.0).single().label)
        val strong = learnRange("k9", listOf(s(34.0, 2), s(32.0, 2), s(30.0, 1)))
        assertEquals(24.0, strong.lowKn!!, 0.01); assertEquals(26.0, strong.sweetKn!!, 0.01); assertEquals(29.33, strong.highKn!!, 0.01)
    }

    @Test fun `a limit no session has felt stays where Settings puts it`() {
        // Every session was too light. That does not say 22 kn is too much.
        val light = rideRange(listOf(nine), listOf(s(10.0, -2), s(12.0, -2), s(14.0, -1)), Settings(minKn = 12, maxKn = 28))
        assertEquals(14.67, light.lowKn, 0.01); assertEquals(28.0, light.highKn, 0.01); assertTrue(light.learned)
        val strong = rideRange(listOf(nine), listOf(s(34.0, 2), s(32.0, 2), s(30.0, 1)), Settings(minKn = 12, maxKn = 28))
        assertEquals(12.0, strong.lowKn, 0.01); assertEquals(29.33, strong.highKn, 0.01)
    }

    @Test fun `a session past the ideal wind does not make the next knot a wall`() {
        // Ideal at 27, powered up at 28: at 29 it is powered up too, not suddenly impossible.
        val r = learnRange("k9", listOf(s(16.0, -1), s(20.0, 0), s(24.0, 0), s(27.0, 0), s(28.0, 1)))
        assertTrue("${predictedPower(r, 29.0)}", predictedPower(r, 29.0)!! in 1.0..1.5)
    }

    @Test fun `a kite that was powered up is not ideal in that wind`() {
        val log = listOf(s(28.0, 1, "k12"), s(27.0, 0, "k9"))
        val at28 = rankKites(listOf(twelve, nine), log, 28.0)
        assertEquals(listOf("9 m", "12 m"), at28.map { it.kite.name })
        assertEquals("Powered up", at28[1].label); assertEquals(50, at28[1].score)
        assertEquals("9 m", rankKites(listOf(twelve, nine), log, 30.0).first().kite.name)
        assertEquals("Underpowered", rankKites(listOf(twelve), listOf(s(12.0, -1, "k12")), 12.0).single().label)
        assertTrue("more wind than that suits it better", predictedPower(learnRange("k12", listOf(s(12.0, -1, "k12"))), 16.0)!! > -0.5)
    }

    /** The 12 m from 12 to 20 kn, the 9 m from 18 to 28 kn. */
    private val quiver = listOf(s(12.0, -1, "k12"), s(16.0, 0, "k12"), s(20.0, 1, "k12"), s(18.0, -1), s(23.0, 0), s(28.0, 1))

    @Test fun `no kite is named that the strongest hour would overpower`() {
        assertEquals("12 m", kiteFor(listOf(twelve, nine), quiver, 18.0)?.name)
        assertEquals("9 m", kiteFor(listOf(twelve, nine), quiver, 18.0, peakKn = 26.0)?.name)
        assertNull(kiteFor(listOf(twelve), quiver, 18.0, peakKn = 26.0))
        assertNull("nothing suits a calm", kiteFor(listOf(twelve, nine), quiver, 6.0))
    }

    @Test fun `a spot with sessions of its own decides what is rideable there`() {
        // Flat water at A: the kite works from less wind. Chop at B: it needs about 6 kn more.
        val log = listOf(s(14.0, -1, spot = "A"), s(18.0, 0, spot = "A"), s(22.0, 1, spot = "A"), s(20.0, -1, spot = "B"), s(24.0, 0, spot = "B"), s(28.0, 1, spot = "B"))
        fun at(spot: String?) = rideRange(listOf(nine), log, Settings(), spot).let { it.lowKn to it.highKn }
        assertEquals(14.0 to 22.0, at("A").let { Math.round(it.first).toDouble() to Math.round(it.second).toDouble() })
        assertEquals(20.0 to 28.0, at("B").let { Math.round(it.first).toDouble() to Math.round(it.second).toDouble() })
        assertEquals("no sessions there: every session counts", at(null), at("C"))
    }
}
