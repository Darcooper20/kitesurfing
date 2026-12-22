package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.data.sessionsCsv
import com.darcooper.kite.domain.spotZone
import com.darcooper.kite.ui.LogSessionScreen
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SessionsScreen
import com.darcooper.kite.ui.SpotPeek
import com.darcooper.kite.ui.WindTimeBar
import com.darcooper.kite.ui.farFromPhone
import com.darcooper.kite.ui.peekTimeLabel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/** A trip to Brazil planned and remembered from Melbourne: every time is told on the clock of the place it belongs to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class OtherZoneTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val melbourne = ZoneId.of("Australia/Melbourne")
    private val brazil = ZoneOffset.ofHours(-3)
    private val cumbuco = Spot("br", "Cumbuco", -3.62, -38.73)
    private val before = TimeZone.getDefault()
    private fun ms(z: ZoneId, y: Int, mo: Int, d: Int, h: Int, m: Int = 0) = LocalDateTime.of(y, mo, d, h, m).atZone(z).toInstant().toEpochMilli()
    private fun session(id: String, at: Long, offset: Int?) =
        Session(id, at, "br", "Cumbuco", "k9", 22.0, power = 0, endMs = at + 90 * 60_000, utcOffsetSec = offset)

    @Before fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone(melbourne))
        Store(app.filesDir).run { saveUserSpots(listOf(cumbuco)); saveKites(listOf(Kite("k9", "9 m", 9.0))); saveSessions(emptyList()); saveActive(null) }
    }
    @After fun tearDown() = TimeZone.setDefault(before)

    private fun vm(offsetSec: Int?) = MainViewModel(
        app, seaFor = { throw IOException("offline") }, pastWindFor = { _, _, _ -> throw IOException("offline") },
        windFor = {
            if (offsetSec == null) throw IOException("offline")
            val start = Instant.now().atOffset(ZoneOffset.ofTotalSeconds(offsetSec)).toLocalDate().atStartOfDay().minusDays(2)
            val times = (0 until 240).map { start.plusHours(it.toLong()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")) }
            Forecast(times, offsetSec, List(240) { 27.0 }, listOf(ModelSeries(WindModel.BEST, List(240) { 22.0 }, List(240) { 26.0 }, List(240) { 100.0 })))
        },
    )

    @Test fun `the clock of a spot is the phone's when they agree, and its own when they do not`() {
        val now = ms(melbourne, 2026, 12, 22, 12)
        assertEquals("the phone's zone knows about daylight saving, an offset does not", melbourne, spotZone(11 * 3600, now, melbourne))
        assertEquals(brazil, spotZone(-3 * 3600, now, melbourne))
        assertEquals(melbourne, spotZone(null, now, melbourne))
    }

    @Test fun `a session is listed on the clock of the beach it was ridden at`() {
        Store(app.filesDir).saveSessions(listOf(session("a", ms(brazil, 2026, 11, 3, 14), -3 * 3600)))
        val vm = vm(null)
        rule.setContent { SessionsScreen(vm, onLog = {}) }
        rule.onNodeWithText("Tue 3 Nov, 14:00", substring = true).assertIsDisplayed()
    }

    @Test fun `one logged by an older version keeps the phone's clock`() {
        Store(app.filesDir).saveSessions(listOf(session("a", ms(melbourne, 2026, 11, 3, 14), null)))
        val vm = vm(null)
        rule.setContent { SessionsScreen(vm, onLog = {}) }
        rule.onNodeWithText("Tue 3 Nov, 14:00", substring = true).assertIsDisplayed()
    }

    private fun tap(text: String) = rule.onAllNodesWithText(text).onFirst().performScrollTo().performClick()

    @Test fun `logging one keeps the clock it was entered on`() {
        val vm = vm(-3 * 3600)
        rule.setContent { LogSessionScreen(vm, cumbuco, onClose = {}) }
        rule.waitUntil(8_000) { rule.onAllNodesWithText("Forecast for those hours", substring = true).fetchSemanticsNodes().isNotEmpty() }
        tap("Yesterday"); tap("Ideal")
        if (rule.onAllNodesWithText("22").fetchSemanticsNodes().isEmpty()) rule.onAllNodesWithContentDescription("More").onFirst().performScrollTo().performClick()
        tap("Save session")
        val s = vm.sessions.single()
        assertEquals(-3 * 3600, s.utcOffsetSec)
        assertEquals("a quarter hour on Brazil's clock", 0, Instant.ofEpochMilli(s.epochMs).atOffset(brazil).minute % 15)
        assertEquals(Instant.now().atOffset(brazil).toLocalDate().minusDays(1), Instant.ofEpochMilli(s.epochMs).atOffset(brazil).toLocalDate())
    }

    @Test fun `editing one shows the same clock as the list and leaves it alone`() {
        val s = session("a", ms(brazil, 2026, 11, 3, 14, 20), -3 * 3600)
        Store(app.filesDir).saveSessions(listOf(s))
        val vm = vm(null)
        rule.setContent { LogSessionScreen(vm, cumbuco, onClose = {}, edit = s) }
        rule.onNodeWithText("14:20").performScrollTo().assertIsDisplayed()
        tap("Save changes")
        assertEquals(s, vm.sessions.single())
    }

    @Test fun `the spreadsheet has the time at the beach`() {
        val (head, a, b) = sessionsCsv(listOf(session("a", ms(brazil, 2026, 11, 3, 14), -3 * 3600), session("b", ms(melbourne, 2026, 7, 3, 9), null)), emptyList()).lines()
        assertTrue(head, head.endsWith(",local_time"))
        assertTrue(a, a.startsWith("2026-11-03T17:00:00Z,") && a.endsWith(",2026-11-03 14:00"))
        assertTrue(b, b.endsWith(",2026-07-03 09:00"))
    }

    @Test fun `the current wind brings the clock of the place`() {
        assertTrue(OpenMeteo.currentUrl(listOf(-3.6 to -38.7)).endsWith("&timezone=auto"))
        val w = OpenMeteo.parseCurrent("""[{"utc_offset_seconds":-10800,"current":{"wind_speed_10m":13.3,"wind_gusts_10m":26.6,"wind_direction_10m":94}},{"current":{"wind_speed_10m":9}}]""", 5)
        assertEquals(-10800, w[0].utcOffsetSec); assertNull(w[1].utcOffsetSec)
    }

    @Test fun `the card of a far spot tells its own time and says so`() {
        val now = ms(melbourne, 2026, 12, 22, 12)   // 22:00 the evening before in Brazil
        assertEquals("Forecast · Tue 14:00 there (+16 h)", peekTimeLabel(16, now, brazil, melbourne))
        assertEquals("Forecast · Wed 04:00 (+16 h)", peekTimeLabel(16, now, melbourne, melbourne))
    }

    @Test fun `the card on the map uses it`() {
        val vm = vm(null)
        vm.nowWind["br"] = NowWind(13.0, 20.0, 94.0, System.currentTimeMillis(), -3 * 3600)
        rule.setContent { SpotPeek(vm, cumbuco, {}, {}, {}, hoursAhead = 5, forecast = NowWind(20.0, 25.0, 95.0, 0)) }
        val there = DateTimeFormatter.ofPattern("EEE HH:00", java.util.Locale.ENGLISH).format(Instant.ofEpochMilli(vm.nowMs + 5 * 3_600_000L).atZone(brazil))
        rule.onNodeWithText("Forecast · $there there (+5 h)").assertIsDisplayed()
    }

    @Test fun `the time bar says whose time it is when the map is far away`() {
        val summer = ms(melbourne, 2026, 12, 22, 12)
        assertFalse("Geelong", farFromPhone(144.4, summer, melbourne)); assertFalse("Adelaide", farFromPhone(138.6, summer, melbourne))
        assertTrue("Perth", farFromPhone(115.8, summer, melbourne)); assertTrue("Cumbuco", farFromPhone(-38.7, summer, melbourne))
        assertFalse("Fiji and Samoa share a day line, not a long way", farFromPhone(-179.0, summer, ZoneId.of("Pacific/Fiji")))
        rule.setContent { WindTimeBar(5, {}, null, nowMs = summer, far = true) }
        rule.onNodeWithText("+5 h, your time").assertIsDisplayed()
    }
}
