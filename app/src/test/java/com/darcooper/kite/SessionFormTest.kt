package com.darcooper.kite

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.ActiveSession
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.WindowWind
import com.darcooper.kite.domain.overWater
import com.darcooper.kite.ui.LogSessionScreen
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SessionsScreen
import com.darcooper.kite.ui.likelyStart
import com.darcooper.kite.ui.stillToDo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** The form for logging a session and changing one, and what stands between a slip of the thumb and a lost session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SessionFormTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("Australia/Melbourne")
    private val spot = Spot("s1", "Beach", -38.0, 145.0)
    private val twelve = Kite("k12", "12 m", 12.0)
    private val nine = Kite("k9", "9 m", 9.0)
    private fun ms(daysAgo: Long, h: Int, m: Int) = LocalDateTime.of(LocalDate.now(zone).minusDays(daysAgo), java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    private val old by lazy {
        Session("a", ms(5, 14, 20), "s1", "Beach", "k12", 19.0, 26.0, 200, 0, "choppy", "station", "Twintip", ms(5, 15, 50),
            "6 readings at Essendon", 18.6, 16.0, "YMEN")
    }

    @Before fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val s = Store(app.filesDir)
        s.saveUserSpots(listOf(spot)); s.saveKites(listOf(twelve, nine)); s.saveSessions(emptyList()); s.saveActive(null)
    }

    private var asked = 0
    private fun vm(stations: () -> List<Observation> = { emptyList() }, past: (Long, Long) -> List<WindSample> = { _, _ -> throw IOException("offline") }) = MainViewModel(
        app, windFor = { throw IOException("offline") }, seaFor = { throw IOException("offline") }, pastWindFor = { _, a, b -> asked++; past(a, b) }, stationsFor = { _, _ -> stations() },
    )
    private fun tap(text: String) = rule.onAllNodesWithText(text).onFirst().performScrollTo().performClick()

    @Test fun `the first kite added in the form is chosen, and the session can be saved`() {
        Store(app.filesDir).saveKites(emptyList())
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, null, onClose = {}) }
        rule.onNode(hasSetTextAction() and hasText("Kite size m²")).performScrollTo().performTextInput("12")
        tap("Add kite")
        rule.onNodeWithText("12 m").assertIsSelected()
        rule.onAllNodesWithContentDescription("More").onFirst().performScrollTo().performClick()
        tap("Ideal")
        rule.onNodeWithText("Save session").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, vm.sessions.size)
        assertEquals(vm.kites.single().id, vm.sessions.single().kiteId)
    }

    @Test fun `while it cannot be saved the form says what is missing`() {
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, null, onClose = {}) }
        rule.onNodeWithText("Save session").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Still to do: choose a kite, set the wind, say how the kite felt.").performScrollTo().assertIsDisplayed()
        tap("9 m")
        rule.onNodeWithText("Still to do: set the wind, say how the kite felt.").performScrollTo().assertIsDisplayed()
    }

    @Test fun `whatever the time of day, the start it offers is one that can be saved`() {
        val day = LocalDateTime.of(2026, 12, 23, 0, 0)
        for (minute in 0 until 24 * 60 step 7) {
            val now = day.plusMinutes(minute.toLong())
            val start = likelyStart(now)
            assertTrue("$now offers $start", start.plusMinutes(90) <= now)
            assertTrue("$now offers $start, outside the slider", start.hour in 5..21)
            assertTrue("$now offers $start, too long ago", start.plusHours(16) > now)
        }
        assertEquals("two hours ago, on the hour", LocalDateTime.of(2026, 12, 23, 14, 0), likelyStart(day.withHour(16).withMinute(40)))
        assertEquals("just after midnight it is the evening before", LocalDateTime.of(2026, 12, 22, 21, 0), likelyStart(day.withMinute(10)))
        assertEquals("early in the morning, the afternoon before", LocalDateTime.of(2026, 12, 22, 17, 0), likelyStart(day.withHour(6)))
    }

    private fun shown(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun every20Min(a: Long, b: Long) = generateSequence(a / 1000) { it + 1200 }.takeWhile { it <= b / 1000 }.map { WindSample(it, 17.0, 22.0, 200.0) }.toList()

    @Test fun `stations that could not be read are not passed off as none near enough`() {
        val vm = vm(past = ::every20Min, stations = { throw UnknownHostException("made-up.invalid") })
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}) }
        rule.waitUntil(8_000) { rule.waitForIdle(); shown("The weather stations could not be read (no connection), so this is the forecast averaged over your session. Stations keep their readings for at least 3 days: open the session again before then to use the measured wind.") == 1 }
        assertEquals(0, shown("No station reading close enough"))
    }

    @Test fun `with no forecast either it says why there is no wind`() {
        val vm = vm(stations = { throw UnknownHostException("made-up.invalid") })
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}) }
        rule.waitUntil(8_000) { rule.waitForIdle(); shown("The weather stations could not be read (no connection). Enter what you measured or remember.") == 1 }
    }

    @Test fun `where no station is near it says so`() {
        val vm = vm(past = ::every20Min, stations = { emptyList() })
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}) }
        rule.waitUntil(8_000) { rule.waitForIdle(); shown("No station reading close enough for that time") == 1 }
        assertEquals(0, shown("could not be read"))
    }

    @Test fun `what is missing, in words`() {
        assertEquals("Still to do: add a kite.", stillToDo(hasKites = false, kite = false, wind = true, power = true, endsInFuture = false))
        assertEquals("Still to do: move the time, it ends in the future.", stillToDo(true, true, true, true, endsInFuture = true))
        assertNull(stillToDo(true, true, true, true, false))
    }

    @Test fun `saving an unchanged session leaves it exactly as it was`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm()
        var closed = false
        rule.setContent { LogSessionScreen(vm, spot, onClose = { closed = true }, edit = old) }
        rule.onNodeWithText("Edit session").assertIsDisplayed()
        rule.onNodeWithText("choppy").performScrollTo().assertIsDisplayed()
        tap("Save changes")
        assertEquals(listOf(old), vm.sessions)
        assertEquals(listOf(old), Store(app.filesDir).loadSessions())
        assertTrue(closed)
    }

    @Test fun `changing the wind makes it your own reading and keeps the rest`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = old) }
        rule.onAllNodesWithContentDescription("More").onFirst().performScrollTo().performClick()
        tap("Save changes")
        assertEquals(listOf(old.copy(windKn = 20.0, windSource = "manual", windDetail = "")), vm.sessions)
    }

    @Test fun `changing kite and feel`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = old) }
        tap("9 m"); tap("Over"); tap("Save changes")
        assertEquals(listOf(old.copy(kiteId = "k9", power = 2)), vm.sessions)
    }

    @Test fun `moving the start looks the wind up again and forgets what was read for the old hours`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm { a, _ -> List(3) { WindSample(a / 1000 + it * 1800, 24.0, 31.0, 210.0) } }
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = old) }
        rule.onNodeWithTag("start").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(16f * 4) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("24").fetchSemanticsNodes().isNotEmpty() }
        tap("Save changes")
        val s = vm.sessions.single()
        assertEquals(ms(5, 16, 0), s.epochMs)
        assertEquals("the length is kept", 90 * 60_000L, s.endMs!! - s.epochMs)
        assertEquals(24.0, s.windKn, 1e-9); assertEquals("model", s.windSource)
        assertNull(s.stationKn); assertNull(s.stationId); assertEquals(24.0, s.modelKn!!, 1e-9)
        assertTrue("and that is the forecast over the water", s.modelOverWater)
    }

    /** Logged with the forecast over land, by a version before 0.15.0. */
    private val guessed by lazy { old.copy(windKn = 14.0, gustKn = 18.0, windSource = "model", windDetail = "Forecast average over 3 h (12 to 15 kn)", stationKn = null, stationId = null, modelKn = 14.0) }

    @Test fun `the forecast over the water, taken by hand, is marked as that`() {
        Store(app.filesDir).saveSessions(listOf(guessed))
        val vm = vm { a, _ -> List(3) { WindSample(a / 1000 + it * 1800, 17.0, 22.0, 210.0) } }
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = guessed) }
        val offer = "Forecast for those hours: 17 kn gusting 22"
        rule.waitUntil(5_000) { rule.onAllNodesWithText(offer).fetchSemanticsNodes().isNotEmpty() }
        tap(offer); tap("Save changes")
        val s = vm.sessions.single()
        assertEquals(17.0, s.windKn, 1e-9); assertEquals(17.0, s.modelKn!!, 1e-9); assertTrue(s.modelOverWater)
    }

    @Test fun `a form that was open while the app read the forecast again saves what it shows, still to be read again`() {
        Store(app.filesDir).saveSessions(listOf(guessed))
        val vm = vm()
        var edit by mutableStateOf(guessed)
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = edit) }
        edit = overWater(guessed, WindowWind(17.0, 22.0, 210.0, 3, 16.0, 18.0)); vm.putSession(edit)
        rule.waitForIdle()
        tap("Save changes")
        assertEquals(guessed, vm.sessions.single())
    }

    @Test fun `wind the app found for other hours does not stay when nothing is found for the new ones`() {
        val first = ms(1, 12, 0)
        val vm = vm { a, _ -> if (a >= first) List(3) { WindSample(a / 1000 + it * 1800, 22.0, 28.0, 210.0) } else emptyList() }
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}) }
        tap("Yesterday")
        rule.onNodeWithTag("start").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(14f * 4) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("22").fetchSemanticsNodes().isNotEmpty() }
        tap("2 days ago")
        rule.waitForIdle()
        assertEquals("yesterday's wind is not shown for another day", 0, rule.onAllNodesWithText("22").fetchSemanticsNodes().size)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("No wind found for that time", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, rule.onAllNodesWithText("22").fetchSemanticsNodes().size)
    }

    @Test fun `changing an old session's day offline does not keep the wind of the old day`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = old) }
        rule.onNodeWithTag("start").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(10f * 4) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("No wind found for that time", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Save changes").performScrollTo().assertIsNotEnabled()
    }

    @Test fun `a timed session is kept until it is really on the phone, and Save can be tapped again`() {
        val store = Store(app.filesDir)
        store.saveActive(ActiveSession(ms(1, 14, 0), "s1", "Beach", ms(1, 15, 30)))
        val vm = vm { a, _ -> List(3) { WindSample(a / 1000 + it * 1800, 24.0, 31.0, 210.0) } }
        val full = java.io.File(app.filesDir, "sessions.json.tmp").apply { delete(); mkdirs() } // Nothing can be written where a folder stands, as on a full phone.
        var closed = false
        rule.setContent { LogSessionScreen(vm, spot, onClose = { closed = true }, window = ms(1, 14, 0) to ms(1, 15, 30)) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("24").fetchSemanticsNodes().isNotEmpty() }
        tap("9 m"); tap("Ideal"); tap("Save session")
        assertTrue("${vm.notice}", vm.notice.orEmpty().startsWith("Not saved"))
        assertTrue("the running session is still there", Store(app.filesDir).loadActive() != null)
        assertTrue("the form stays open", !closed)
        full.delete()
        tap("Save session")
        assertTrue(closed); assertNull(Store(app.filesDir).loadActive())
        assertEquals("saved once, not twice", 1, Store(app.filesDir).loadSessions().size)
    }

    @Test fun `your own reading is not replaced when the time moves`() {
        val mine = old.copy(windSource = "manual", windDetail = "", windKn = 21.0)
        Store(app.filesDir).saveSessions(listOf(mine))
        val vm = vm { a, _ -> List(3) { WindSample(a / 1000 + it * 1800, 24.0, 31.0, 210.0) } }
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = mine) }
        rule.onNodeWithTag("start").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(16f * 4) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Forecast for those hours", substring = true).fetchSemanticsNodes().isNotEmpty() }
        tap("Save changes")
        assertEquals(21.0, vm.sessions.single().windKn, 1e-9)
        assertEquals("manual", vm.sessions.single().windSource)
    }

    @Test fun `a session on a deleted kite can still be changed`() {
        val s = old.copy(kiteId = "gone")
        Store(app.filesDir).saveSessions(listOf(s))
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = s) }
        tap("Over"); tap("Save changes")
        assertEquals(listOf(s.copy(power = 2)), vm.sessions)
    }

    @Test fun `an old session with no end time keeps none until a length is set`() {
        val s = old.copy(endMs = null)
        Store(app.filesDir).saveSessions(listOf(s))
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = s) }
        rule.onNodeWithText("not set").performScrollTo().assertIsDisplayed()
        tap("Save changes")
        assertEquals(listOf(s), vm.sessions)
    }

    @Test fun `deleting asks first`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = old) }
        tap("Delete session")
        rule.onNodeWithText("Delete this session?").assertIsDisplayed()
        assertEquals(1, vm.sessions.size)
        rule.onNodeWithText("Keep it").performClick()
        assertEquals(1, vm.sessions.size)
        tap("Delete session")
        rule.onNodeWithText("Delete").performClick()
        assertEquals(0, vm.sessions.size)
    }

    @Test fun `tapping a session in the list opens it`() {
        Store(app.filesDir).saveSessions(listOf(old))
        val vm = vm()
        var opened: String? = null
        rule.setContent { SessionsScreen(vm, onLog = {}, onEdit = { opened = it }) }
        rule.onNodeWithText("Beach", substring = true).performClick()
        assertEquals("a", opened)
    }

    @Test fun `throwing away a running session asks first`() {
        Store(app.filesDir).saveActive(ActiveSession(System.currentTimeMillis() - 85 * 60_000L, "s1", "Beach"))
        val vm = vm()
        rule.setContent { SessionsScreen(vm, onLog = {}) }
        rule.onNodeWithText("Discard").performClick()
        rule.onNodeWithText("Discard this session?").assertIsDisplayed()
        assertTrue(vm.active != null)
        rule.onNodeWithText("Keep it").performClick()
        assertTrue(vm.active != null)
        rule.onNodeWithText("Discard").performClick()
        rule.onNodeWithText("Discard it").performClick()
        assertNull(vm.active)
    }

    @Test fun `what was filled in survives turning the phone`() {
        val vm = vm()
        val turn = StateRestorationTester(rule)
        turn.setContent { LogSessionScreen(vm, null, onClose = {}) }
        tap("9 m"); tap("Over")
        rule.onAllNodesWithContentDescription("More").onFirst().performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("Notes", substring = true)).performScrollTo().performTextInput("flat")
        turn.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("flat").performScrollTo().assertIsDisplayed()
        tap("Save session")
        val s = vm.sessions.single()
        assertEquals("k9", s.kiteId); assertEquals(2, s.power); assertEquals(18.0, s.windKn, 1e-9); assertEquals("flat", s.notes)
    }

    @Test fun `changing the spot keeps the kite, the feel and the notes`() {
        val vm = vm()
        var at by mutableStateOf<Spot?>(null)
        rule.setContent { LogSessionScreen(vm, at, onClose = {}, onPickSpot = {}) }
        tap("9 m"); tap("Over")
        at = spot
        rule.waitForIdle()
        rule.onNodeWithText("9 m").performScrollTo().assertIsSelected()
        rule.onNodeWithText("Beach").performScrollTo().assertIsDisplayed()
    }

    @Test fun `a day before the forecast begins gets its wind from the past`() {
        val vm = vm { a, _ -> List(3) { WindSample(a / 1000 + it * 1800, 22.0, 28.0, 200.0) } }
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("22").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(asked > 0)
    }

    @Test fun `when no wind is found it says so instead of looking for ever`() {
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}) }
        rule.waitUntil(8_000) { rule.onAllNodesWithText("No wind found for that time", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun `the day of an older session comes first, so it is not cut off at the edge`() {
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, spot, onClose = {}, edit = old) }
        val day = LocalDate.now(zone).minusDays(5).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
        fun left(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left
        assertTrue("$day stands behind Today", left(day) < left("Today"))
    }

    @Test fun `any day can be chosen`() {
        val vm = vm()
        rule.setContent { LogSessionScreen(vm, null, onClose = {}) }
        tap("Other day")
        rule.onNodeWithText("Use this day").assertIsDisplayed()
    }

    @Test fun `the start button and the empty list can be read aloud`() {
        val vm = vm()
        rule.setContent { SessionsScreen(vm, onLog = {}) }
        rule.onNodeWithContentDescription("Start session").assertIsDisplayed()
        rule.onNodeWithText("No sessions yet").assertIsDisplayed()
        // An empty list drawn over the text hides it from a screen reader.
        assertEquals(0, rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNodes().size)
    }
}
