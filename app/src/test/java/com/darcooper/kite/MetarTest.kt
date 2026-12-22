package com.darcooper.kite

import com.darcooper.kite.data.Metar
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which readings come back from the airport service. The stand-in answers the way aviationweather.gov did on
 * 22 Dec 2026: with "hours" every report from that long ago until now, without it only each station's newest from
 * the last 90 minutes. Many airports send the report for the full hour some minutes before it. From then until the
 * hour the service leaves such a station out when asked without "hours". Stations and numbers are made up.
 */
class MetarTest {
    private val now = 1_797_962_400L
    private val asked = mutableListOf<String>()

    /** A service where each station sent reports so many minutes ago; below zero, stamped with a time still to come. */
    private fun service(vararg sent: Pair<String, List<Int>>): (String) -> String = { url ->
        asked += url
        val hours = Regex("[?&]hours=(\\d+)").find(url)?.groupValues?.get(1)?.toInt()
        sent.flatMap { (id, minutesAgo) ->
            if (hours != null) minutesAgo.filter { it in 0..hours * 60 }.map { id to it } else listOfNotNull(minutesAgo.min().takeIf { it in 0..90 }?.let { id to it })
        }.joinToString(",", "[", "]") { (id, ago) -> """{"icaoId":"$id","obsTime":${now - ago * 60},"wdir":90,"wspd":${10 + ago / 60},"lat":-3.7,"lon":-38.5,"name":"$id Intl, XX, YY"}""" }
    }

    private fun near(vararg sent: Pair<String, List<Int>>) = runBlocking { Metar.fetch(-3.6, -38.7, now, service(*sent)) }

    private fun onMap(vararg sent: Pair<String, List<Int>>) = runBlocking { Metar.fetchBox(-5.0, -40.0, -2.0, -37.0, now, service(*sent)) }

    @Test fun `a station that last reported two hours ago is found, as the page says`() {
        assertEquals(listOf(now - 125 * 60), near("OLD" to listOf(125, 185)).map { it.epochSec })
    }

    @Test fun `a station whose next report is already in keeps the one before`() {
        assertEquals("near a spot", listOf(now - 55 * 60), near("EARLY" to listOf(-5, 55, 115)).map { it.epochSec })
        assertEquals("on the map", listOf(now - 55 * 60), onMap("EARLY" to listOf(-5, 55, 115)).map { it.epochSec })
    }

    @Test fun `the map shows stations that report less than hourly too, each once`() {
        assertEquals(listOf("LATE" to now - 85 * 60, "NEW" to now - 5 * 60), onMap("NEW" to listOf(5, 65), "LATE" to listOf(85)).map { it.stationId to it.epochSec }.sortedBy { it.first })
    }

    @Test fun `of several reports the newest counts`() {
        assertEquals(listOf(10.0), near("NEW" to listOf(5, 65, 125)).map { it.windKn })
    }

    @Test fun `a station silent for more than three hours is not found`() {
        assertEquals(emptyList<Long>(), near("DEAD" to listOf(185, 245)).map { it.epochSec })
        assertEquals("the wider area is asked for too", 2, asked.size)
    }
}
