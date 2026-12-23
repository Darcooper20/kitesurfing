package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.ui.LoadState
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotScreen
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.ZoneOffset

/** What a spot's page says first, and whether it says what is missing. The clock stands still at the hour given. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SpotPageTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneOffset.ofHours(11)
    private var day = LocalDate.of(2026, 12, 22)
    private val beach = Spot("s1", "Beach", -38.0, 145.0, seaBearing = 225)
    private val times get() = List(240) { day.atStartOfDay().plusHours(it.toLong()).toString().take(16) }
    private val marine get() = Marine(times, List(240) { 19.0 }, List(240) { 0.2 }, List(240) { 0.5 })
    private var now = 0L

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }

    /** The page at [hour] o'clock with a steady [kn] from [dir], unless [storm] or other parts are given. */
    private fun show(
        hour: Int = 14, kn: Double = 20.0, dir: Double = 225.0, stormAt: Int? = null, spot: Spot = beach, sea: Marine? = marine,
        seaFailed: Boolean = false, seaFor: suspend (Spot) -> Marine = { throw IOException("timeout") }, station: Observation? = null,
        sessions: List<Session> = emptyList(), winds: List<Double?> = List(240) { kn }, loadedHoursAgo: Int = 0, refreshing: Boolean = false, zoneName: String = "",
        rain: List<Double?> = emptyList(), model: WindModel = WindModel.BEST, minute: Int = 10,
        stationsFor: (suspend (Spot, (List<Observation>) -> Unit) -> List<Observation>)? = null, historyFor: suspend (String, Int) -> List<WindSample> = { _, _ -> throw IOException("offline") },
    ): MainViewModel {
        now = day.atTime(hour, minute).toInstant(zone).toEpochMilli()
        Store(app.filesDir).run { saveKites(listOf(Kite("k9", "9 m", 9.0))); saveSessions(sessions) }
        val vm = MainViewModel(app, windFor = { throw IOException("offline") }, seaFor = seaFor, historyFor = historyFor,
            stationsFor = stationsFor ?: { _, _ -> throw IOException("offline") }, clock = { now })
        vm.conditions[spot.id] = LoadState.Ready(SpotConditions(
            Forecast(times, zone.totalSeconds, List(240) { 20.0 }, listOf(ModelSeries(model, winds, winds.map { it?.times(1.2) }, List(240) { dir })),
                isDay = List(240) { if (it % 24 in 6..20) 1 else 0 }, weatherCode = List(240) { if (it == stormAt) 95 else 0 }, zone = zoneName,
                rainPct = rain, rainMm = rain),
            sea, now - loadedHoursAgo * 3_600_000L, seaFailed), offline = if (refreshing) "Refreshing…" else null)
        if (stationsFor == null) vm.setObservationsForTest(spot.id, listOfNotNull(station))
        rule.setContent { SpotScreen(vm, spot, {}, {}) }
        rule.waitForIdle()
        return vm
    }

    private fun top(text: String): Dp = rule.onAllNodesWithText(text, substring = true)[0].getUnclippedBoundsInRoot().top
    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun station(kn: Double, dir: Double = 225.0) = Observation("YMEN", "Frankston", -38.1, 145.1, now0 / 1000 - 600, kn, null, dir, null, 14.0)
    private val now0 = day.atTime(14, 10).toInstant(zone).toEpochMilli()

    @Test fun `whether you can ride now is answered on the first screen, with the kite to take`() {
        show(sessions = listOf(18.0, 20.0, 23.0).mapIndexed { i, w -> Session("$i", i * 1000L, "s1", "Beach", "k9", w, null, 225, 0) })
        // The sun sets at 20:43 on this made-up beach.
        rule.onNodeWithText("Rideable now, until 20:43").assertIsDisplayed()
        rule.onNodeWithText("Take the 9 m.", substring = true).assertIsDisplayed()
    }

    /** Sixty days of past wind, in range for four hours around noon on the days that [on] picks. The first is cut short by the time zone, so 59 count. */
    private fun lately(on: (Int) -> Boolean) = List(60 * 24) { if (it % 24 in 1..4 && on(it / 24)) 20.0 else 5.0 }.let { PastWind.of(day.minusDays(60).atStartOfDay().toEpochSecond(ZoneOffset.UTC), it, it.map { 225.0 }) }

    @Test fun `a window days ahead says how such calls did lately`() {
        val vm = show()
        val truth = lately { it % 2 == 0 }
        vm.aheads["s1"] = Store.Ahead(now, truth, mapOf(1 to truth, 2 to lately { true }))
        rule.waitUntil(8_000) { rule.waitForIdle(); count("such calls") > 0 }
        rule.onNodeWithText("2 days ahead: 29 of 59 such calls came true", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals("not today's, nor what is further ahead than was looked at", 2, count("such calls"))
        // Tomorrow's begins 16 hours from now and the next 40: nearest to one day and to two.
        val order = listOf("Wed 23 Dec, 06:00", "1 day ahead: 29 of 29 such calls", "Thu 24 Dec, 06:00", "2 days ahead: 29 of 59 such calls", "Fri 25 Dec, 06:00")
        assertEquals(order, order.sortedBy { top(it) })
    }

    @Test fun `a look back that is itself long ago says nothing about today's calls`() {
        val vm = show()
        vm.aheads["s1"] = Store.Ahead(now - 31 * 86_400_000L, lately { true }, mapOf(1 to lately { true }))
        rule.waitUntil(8_000) { rule.waitForIdle(); count("Checked 31 days ago") > 0 }
        assertEquals(0, count("such calls"))
    }

    @Test fun `but not when another model is asked, whose calls were not looked at`() {
        val vm = show(model = WindModel.ICON)
        vm.aheads["s1"] = Store.Ahead(now, lately { true }, mapOf(1 to lately { true }, 2 to lately { true }))
        rule.waitUntil(8_000) { rule.waitForIdle(); count("Up to 2 days ahead") > 0 }
        assertEquals(0, count("such calls"))
    }

    @Test fun `what was looked back at before is there when the page opens`() {
        Store(app.filesDir).saveSeason(beach, lately { true }, 1)
        show()
        rule.waitUntil(8_000) { rule.waitForIdle(); count("rideable days") > 0 }
        rule.onNodeWithText("Best months").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Check the last 3 months").performScrollTo().assertIsDisplayed()
    }

    @Test fun `with 80 minutes left it is no longer worth going`() {
        show(hour = 17, minute = 40, winds = List(240) { if (it in 14..18) 20.0 else 5.0 })
        rule.onNodeWithText("It is good now, but only until 19:00. You want at least 2 h.").assertIsDisplayed()
        assertEquals(0, count("Rideable now"))
    }

    @Test fun `when you cannot, it says why`() {
        show(kn = 8.0)
        rule.onNodeWithText("Nothing rideable in the next 5 days").assertIsDisplayed()
        rule.onNodeWithText("under your 15 to 30 kn", substring = true).assertIsDisplayed()
    }

    @Test fun `a storm tomorrow is not announced as a storm today`() {
        show(hour = 22, stormAt = 34)
        rule.onNodeWithText("Thunderstorm forecast tomorrow around 10:00.").assertIsDisplayed()
    }

    @Test fun `while the sea data is loading the page says so`() {
        show(sea = null, seaFailed = true, seaFor = { awaitCancellation() })
        rule.onNodeWithText("Water, waves and tide are loading.").assertIsDisplayed()
    }

    @Test fun `sea data that did not load can be asked for again`() {
        var asks = 0
        show(sea = null, seaFailed = true, seaFor = { if (asks++ == 0) throw IOException("timeout") else marine })
        rule.onNodeWithText("Water, waves and tide did not load.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.waitUntil(5_000) { count("did not load") == 0 }
        rule.onNodeWithText("19.0").assertIsDisplayed()
    }

    @Test fun `what is left to set up is one notice, under the answer`() {
        show(spot = beach.copy(seaBearing = null, approx = true))
        assertEquals(1, count("not surveyed") + count("Set which way"))
        rule.onNodeWithText("Move").assertIsDisplayed(); rule.onNodeWithText("Set direction").assertIsDisplayed()
        assertTrue(top("Rideable now") < top("not surveyed"))
    }

    @Test fun `a spot that is set up has no notice`() {
        show()
        assertEquals(0, count("not surveyed") + count("Set which way") + count("faces"))
    }

    @Test fun `a station that reads less than the forecast is put beside the answer`() {
        show(station = station(8.0))
        rule.onNodeWithText("But measured: Frankston (airport station, 14 km away) read 8 kn SW, 10 min ago, outside your 15 to 30 kn.").assertIsDisplayed()
    }

    @Test fun `a station that reads rideable wind is put beside a no`() {
        show(kn = 8.0, station = station(20.0))
        rule.onNodeWithText("But measured: Frankston (airport station, 14 km away) read 20 kn SW, 10 min ago. That is in your range.").assertIsDisplayed()
    }

    @Test fun `stations that could not be read are not passed off as none`() {
        show(stationsFor = { _, _ -> throw UnknownHostException("made-up.invalid") })
        assertEquals(1, count("The weather stations did not load: no connection. Refresh to try again."))
        assertEquals(1, count("The weather stations did not load, so only the forecast is drawn."))
        assertEquals(0, count("No station has reported") + count("Looking for a weather station") + count("No weather station is reporting"))
    }

    @Test fun `where there are none that is what it says`() {
        show(stationsFor = { _, _ -> emptyList() })
        assertEquals(1, count("No station has reported within about 150 km"))
        assertEquals(0, count("The weather stations did not load"))
    }

    @Test fun `when the stations do not load again the last readings stay, with their age`() {
        var down = false
        val vm = show(stationsFor = { _, _ -> if (down) throw UnknownHostException("made-up.invalid") else listOf(station(20.0)) })
        down = true
        vm.loadObservations(beach, force = true)
        rule.waitUntil(8_000) { rule.waitForIdle(); vm.stationsFailed[beach.id] != null }
        rule.waitForIdle()
        assertEquals(1, count("The weather stations did not load: no connection. Refresh to try again."))
        assertEquals(1, count("14 km away · 10 min ago"))
    }

    @Test fun `a station's earlier readings that did not load are not still loading`() {
        show(station = station(20.0), historyFor = { _, _ -> throw SocketTimeoutException() })
        assertEquals(1, count("The station's earlier readings did not load: no answer in time. Refresh to try again."))
        assertEquals(0, count("Loading the station's readings"))
    }

    @Test fun `a station that agrees is not mentioned up there`() {
        show(station = station(20.0))
        assertEquals(0, count("But measured"))
    }

    private fun session(spot: String, kn: Double, power: Int) = Session("$spot-$kn", (kn * 1000).toLong(), spot, spot, "k9", kn, null, 225, power)

    @Test fun `the page goes by the wind that has worked here, not by what works elsewhere`() {
        // Here this kite works from 12 to 18 kn, at another spot from 20 to 28.
        show(kn = 23.0, sessions = listOf(session("s1", 12.0, -1), session("s1", 15.0, 0), session("s1", 18.0, 1),
            session("x", 20.0, -1), session("x", 24.0, 0), session("x", 28.0, 1)))
        rule.onNodeWithText("Now 23 kn, over your 12 to 18 kn.").assertIsDisplayed()
        assertEquals("the list of windows", 1, count("When to ride")); assertEquals("its heading, the chart's band and the answer", 3, count("12 to 18 kn"))
    }

    @Test fun `a station is judged by the wind that has worked here too`() {
        show(kn = 8.0, station = station(23.0), sessions = listOf(session("s1", 12.0, -1), session("s1", 15.0, 0), session("s1", 18.0, 1),
            session("x", 20.0, -1), session("x", 24.0, 0), session("x", 28.0, 1)))
        assertEquals("23 kn is too much here", 0, count("But measured"))
    }

    @Test fun `the list of windows ends at sunset and says the strongest wind`() {
        show(winds = List(240) { if (it == 18) 27.0 else if (it < 24) 18.0 else 5.0 })
        assertEquals(1, count("Tue 22 Dec, 14:00 to 20:43"))
        assertEquals(1, count("19 kn SW, up to 27 kn"))
    }

    @Test fun `the list looks no further than the forecast does`() {
        show(winds = List(240) { if (it < 24) 8.0 else null })
        assertEquals(1, count("No rideable window in the next 10 h on"))
    }

    @Test fun `an old forecast on show while a new one loads says how old it is`() {
        show(loadedHoursAgo = 20, refreshing = true)
        rule.onNodeWithText("This forecast was loaded 20 h ago. A newer one is loading.").assertIsDisplayed()
    }

    @Test fun `one that is an hour old needs no such word`() {
        show(loadedHoursAgo = 1, refreshing = true)
        assertEquals(0, count("A newer one is loading"))
    }

    @Test fun `last week's tide is not drawn as the tide to come`() {
        val old = List(216) { day.minusDays(10).atStartOfDay().plusHours(it.toLong()).toString().take(16) }
        show(sea = Marine(old, List(216) { 19.0 }, List(216) { 0.2 }, List(216) { 0.5 }), seaFailed = true)
        assertEquals(0, count("Tide, next 48 h"))
        rule.onNodeWithText("Water, waves and tide did not load.").assertIsDisplayed()
        rule.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test fun `a change of the clocks in the days ahead is said with each list of times it touches`() {
        day = LocalDate.of(2027, 4, 1)
        show(zoneName = "Australia/Melbourne")
        assertEquals("the windows and the table", 2, count("The clocks go back 1 h on Sun 4 Apr. From then on, take 1 h off the times shown here."))
    }

    @Test fun `one that is a week away touches only the table`() {
        day = LocalDate.of(2027, 3, 27)
        show(zoneName = "Australia/Melbourne")
        assertEquals(1, count("The clocks go back"))
    }

    @Test fun `with none ahead nothing is said about clocks`() {
        show(zoneName = "Australia/Melbourne")
        assertEquals(0, count("The clocks go"))
    }

    @Test fun `a tide limit that could not be checked is said`() {
        show(spot = beach.copy(minTideM = 0.5), sea = null, seaFailed = true)
        rule.onNodeWithText("Tide not checked", substring = true).assertIsDisplayed()
        assertEquals("in the list below too, with the reason", 1, count("tide not checked (the sea data did not load)"))
    }

    /** The map had loaded the sea level by itself. It said that the tide is too low, and the page "Rideable now". */
    @Test fun `without sea data of its own the page goes by the tide the map knows`() {
        val vm = show(spot = beach.copy(minTideM = 0.5), sea = null, seaFailed = true)
        vm.briefs["s1"] = com.darcooper.kite.data.Brief(times, zone.totalSeconds, List(240) { 20.0 }, List(240) { 24.0 }, List(240) { 225.0 }, List(240) { 1 }, List(240) { 1 }, now, List(240) { if (it < 24) 0.1 else 0.8 })
        rule.waitForIdle()
        assertEquals(0, count("Tide not checked")); assertEquals(0, count("Rideable now"))
        rule.onNodeWithText("but the tide is under this spot's limit", substring = true).assertIsDisplayed()
    }

    /** The map's outlook has the sea level of three days, and the list looks five days ahead. It said "tide above 0.5 m" of them all. */
    @Test fun `a window the sea level does not reach says that the tide is not checked`() {
        val vm = show(spot = beach.copy(minTideM = 0.5), sea = null, seaFailed = true)
        vm.briefs["s1"] = com.darcooper.kite.data.Brief(times.take(72), zone.totalSeconds, List(72) { 20.0 }, List(72) { 24.0 }, List(72) { 225.0 }, List(72) { 1 }, List(72) { 1 }, now, List(72) { 0.8 })
        rule.waitForIdle()
        assertEquals("of four windows only the last is past the third day", 1, count("tide not checked"))
        val order = listOf("Thu 24 Dec, 06:00", "Fri 25 Dec, 06:00", "tide not checked", "tide above +0.5 m where the sea level is known")
        assertEquals(order, order.sortedBy { top(it) })
        vm.briefs["s1"] = vm.briefs["s1"]!!.copy(times = times, seaLevelM = List(240) { 0.8 }); rule.waitForIdle()
        assertEquals(0, count("tide not checked")); assertEquals(0, count("where the sea level is known")); assertEquals(1, count("tide above +0.5 m"))
    }

    @Test fun `an empty cell in the table is explained, for the wind and for the rain`() {
        show(rain = List(240) { 0.0 })
        assertEquals(1, count("Empty wind cells are past that model's range. Rain under 20% or 0.1 mm is left empty."))
    }

    @Test fun `without rain in the forecast nothing is said about it`() {
        show()
        assertEquals(1, count("Empty wind cells are past that model's range.")); assertEquals(0, count("is left empty"))
    }

    @Test fun `the page runs from the answer to the details`() {
        show(station = station(20.0))
        val order = listOf("Rideable now", "Wind: forecast and actual", "When to ride", "Your kites at", "Start session here", "Measured nearby", "Model check", "14-day outlook", "Hourly for 3 days", "Tide, next 48 h")
        assertEquals(order, order.sortedBy { top(it) })
    }
}
