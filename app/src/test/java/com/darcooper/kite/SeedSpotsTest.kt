package com.darcooper.kite

import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.domain.compassToDeg
import com.darcooper.kite.domain.directionWorks
import com.darcooper.kite.domain.shoreRating
import com.darcooper.kite.domain.ShoreRating
import org.junit.Assert.assertEquals
import org.junit.Test

/** The starter beaches against the wind people travel there for. A beach direction that is off by 15 degrees calls that wind offshore. */
class SeedSpotsTest {
    private fun spot(id: String) = SeedSpots.all.first { it.id == "seed-$id" }
    private fun deg(name: String) = compassToDeg(name)!!.toDouble()

    @Test fun `the usual wind counts as working`() {
        // From kite guides and station averages, read December 2026.
        val usual = mapOf(
            "br-cumbuco" to listOf("E", "ESE", "SE"), "br-paracuru" to listOf("E", "ESE", "SE"), "br-prea" to listOf("E", "ESE"),
            "br-taiba" to listOf("E", "ESE"), "br-barragrande" to listOf("NE", "E"),
            "do-kitebeach" to listOf("E"), "do-bozo" to listOf("NE", "ENE", "E"), "vic-altona" to listOf("S"),
        )
        for ((id, names) in usual) for (n in names) {
            assertEquals("$n at ${spot(id).name}", true, directionWorks(deg(n), spot(id).seaBearing, spot(id).dirMask))
        }
    }

    @Test fun `wind straight off the land is called that`() {
        val off = mapOf("br-cumbuco" to "SSW", "do-kitebeach" to "SW", "do-bozo" to "SW", "vic-altona" to "NW", "vic-inverloch" to "NNW", "vic-hampton" to "ENE")
        for ((id, n) in off) assertEquals("$n at ${spot(id).name}", ShoreRating.OFFSHORE, spot(id).seaBearing?.let { shoreRating(deg(n), it) })
    }
}
