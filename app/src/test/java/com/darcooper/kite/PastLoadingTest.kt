package com.darcooper.kite

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.ui.MainViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset

/** Years of past wind are a large download: made once, on a tap, one place after the other, and kept. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PastLoadingTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val now = LocalDate.of(2026, 12, 22).atTime(3, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val a = Spot("a", "Altona", -38.0, 145.0)
    private val b = Spot("b", "Bells", -38.4, 144.3)
    private val c = Spot("c", "Cumbuco", -3.6, -38.7)
    private fun wind(kn: Double) = PastWind.of(0, List(48) { kn }, List(48) { 90.0 })

    private val asked = mutableListOf<String>()
    private var season: suspend (Spot) -> PastWind = { wind(20.0) }
    private var ahead: suspend (Spot) -> Pair<PastWind, Map<Int, PastWind>> = { wind(20.0) to mapOf(1 to wind(21.0)) }
    private fun vm() = MainViewModel(app, seasonFor = { s, from, to -> asked += "${s.id} $from-$to"; season(s) }, aheadFor = { asked += it.id; ahead(it) }, clock = { now })

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) { shadowOf(Looper.getMainLooper()).idle(); assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(5) }
    }

    @Test fun `the last five whole years are asked for, once, and are there the next time`() {
        val vm = vm()
        vm.loadSeasons(listOf(a)); until("the years") { vm.seasons["a"] != null }
        assertEquals(listOf("a 2021-2025"), asked)
        val later = vm()
        later.openPast(a); until("the kept years") { later.seasons["a"] != null }
        later.loadSeasons(listOf(a)); until("nothing to do") { later.seasonStatus == null }
        assertEquals("not asked for again", 1, asked.size)
    }

    @Test fun `opening a page asks nobody`() {
        val vm = vm()
        vm.openPast(a); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle()
        assertNull(vm.seasons["a"]); assertEquals(emptyList<String>(), asked)
    }

    @Test fun `several places are asked for one after the other, and it says how far it is`() {
        val gate = CompletableDeferred<Unit>()
        season = { if (it.id == "b") gate.await(); wind(20.0) }
        val vm = vm()
        vm.loadSeasons(listOf(a, b, c)); until("the second place") { vm.seasonStatus == "Loading Bells, 2 of 3…" && asked.size == 2 }
        vm.loadSeasons(listOf(c)); shadowOf(Looper.getMainLooper()).idle()
        assertEquals("a second tap starts nothing", listOf("a 2021-2025", "b 2021-2025"), asked)
        gate.complete(Unit); until("all of them") { vm.seasons.size == 3 && vm.seasonStatus == null }
        assertEquals("each once", listOf("a 2021-2025", "b 2021-2025", "c 2021-2025"), asked)
    }

    @Test fun `a refusal stops it, is told, and what is in stays`() {
        season = { if (it.id == "b") throw IllegalStateException("Open-Meteo: Minutely API request limit exceeded. Please try again in one minute.") else wind(20.0) }
        val vm = vm()
        vm.loadSeasons(listOf(a, b, c)); until("the reason") { vm.seasonFailed != null }
        assertEquals(b to "Open-Meteo: Minutely API request limit exceeded. Please try again in one minute.", vm.seasonFailed)
        assertEquals(setOf("a"), vm.seasons.keys.toSet()); assertEquals("the third is not asked for", 2, asked.size); assertNull(vm.seasonStatus)
        season = { wind(18.0) }
        vm.loadSeasons(listOf(a, b, c)); until("the rest") { vm.seasons.size == 3 }
        assertNull(vm.seasonFailed); assertEquals("only what is missing", listOf("b 2021-2025", "c 2021-2025"), asked.drop(2))
    }

    @Test fun `a spot moved meanwhile gets nothing from its old place`() {
        val gate = CompletableDeferred<Unit>()
        season = { gate.await(); wind(20.0) }; ahead = { gate.await(); wind(20.0) to emptyMap() }
        val vm = vm()
        vm.saveSpot(a); vm.loadSeasons(listOf(a)); vm.loadAhead(a); until("both asked") { asked.size == 2 }
        vm.saveSpot(a.copy(lat = -39.0)); gate.complete(Unit)
        until("done") { vm.seasonStatus == null && vm.aheadStatus["a"] == null }
        assertNull(vm.seasons["a"]); assertNull(vm.aheads["a"]); assertNull(Store(app.filesDir).loadSeason(a)); assertNull(Store(app.filesDir).loadAhead(a))
    }

    @Test fun `forecasts made days ahead are kept too, and told apart from a failure`() {
        ahead = { throw IOException("timeout") }
        val vm = vm()
        vm.loadAhead(a); until("the reason") { vm.aheadStatus["a"] == "Could not load: timeout" }
        ahead = { wind(20.0) to mapOf(1 to wind(21.0)) }
        vm.loadAhead(a); until("in") { vm.aheads["a"] != null }
        assertNull(vm.aheadStatus["a"]); assertEquals(now, vm.aheads["a"]!!.takenMs)
        // It is shown before it is written down.
        until("saved") { Store(app.filesDir).loadAhead(a) != null }
        val later = vm()
        later.openPast(a); until("kept") { later.aheads["a"] != null }
        assertEquals(21.0, later.aheads["a"]!!.ahead.getValue(1).knAt(0)!!, 0.0)
    }
}
