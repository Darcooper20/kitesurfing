package com.darcooper.kite

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.StoreProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What happens to the log when a file on the phone is damaged, or when two jobs save at once. */
class StoreSafetyTest {
    private val dir: File = Files.createTempDirectory("kite").toFile()
    private fun session(id: String, kn: Double = 18.0) = Session(id, 1_700_000_000_000L, "s1", "Beach", "k12", kn, null, 180, 0)
    private val log get() = File(dir, "sessions.json")

    @Test fun `a damaged log comes back from the copy before it`() {
        Store(dir).saveSessions(listOf(session("a")))
        Store(dir).saveSessions(listOf(session("a"), session("b")))
        log.writeText("""[ { "id": "a", "epochMs": 17000""")
        assertEquals("the last save is lost, the one before is not", listOf("a"), Store(dir).loadSessions().map { it.id })
    }

    @Test fun `a file of zeros, as a phone can leave after losing power, comes back too`() {
        Store(dir).saveSessions(listOf(session("a")))
        Store(dir).saveSessions(listOf(session("b"), session("a")))
        log.writeBytes(ByteArray(400))
        assertEquals(listOf("a"), Store(dir).loadSessions().map { it.id })
    }

    @Test fun `an empty file is damage, not an empty log`() {
        Store(dir).saveSessions(listOf(session("a")))
        Store(dir).saveSessions(listOf(session("b"), session("a")))
        log.writeText("")
        assertEquals(listOf("a"), Store(dir).loadSessions().map { it.id })
    }

    @Test fun `a missing log falls back to the copy`() {
        Store(dir).saveSessions(listOf(session("a")))
        Store(dir).saveSessions(listOf(session("b"), session("a")))
        assertTrue(log.delete())
        assertEquals(listOf("a"), Store(dir).loadSessions().map { it.id })
    }

    @Test fun `the damaged file is set aside and never overwritten by the next save`() {
        val store = Store(dir)
        store.saveSessions(listOf(session("a")))
        val broken = """[ { "id": "a", "epochMs": 17000"""
        log.writeText(broken); File(dir, "sessions.json.last").delete()
        assertEquals(emptyList<Session>(), store.loadSessions())
        store.saveSessions(listOf(session("new")))
        val aside = dir.listFiles()!!.filter { it.name.startsWith("sessions.json.damaged") }
        assertEquals(1, aside.size)
        assertEquals(broken, aside[0].readText())
        assertEquals(listOf("new"), Store(dir).loadSessions().map { it.id })
    }

    @Test fun `the app is told what was lost and what came back`() {
        val store = Store(dir)
        store.saveSessions(listOf(session("a")))
        store.saveSessions(listOf(session("b"), session("a")))
        assertEquals(emptyList<StoreProblem>(), store.problems())
        log.writeText("{{{")
        store.loadSessions()
        assertEquals(listOf(StoreProblem("sessions.json", recovered = true)), store.problems())
        // Once told, not told again.
        assertEquals(emptyList<StoreProblem>(), store.problems())
    }

    @Test fun `damage found by a background check is still told when the app opens`() {
        Store(dir).saveSessions(listOf(session("a"))); Store(dir).saveSessions(listOf(session("b")))
        log.writeText("{{{")
        Store(dir).loadSessions()
        assertEquals(listOf(StoreProblem("sessions.json", recovered = true)), Store(dir).problems())
    }

    @Test fun `with no copy to go back to the app says so`() {
        val store = Store(dir)
        File(dir, "kites.json").writeText("not json")
        assertEquals(emptyList<Kite>(), store.loadKites())
        assertEquals(listOf(StoreProblem("kites.json", recovered = false)), store.problems())
    }

    @Test fun `settings and the running session are protected as well`() {
        val store = Store(dir)
        store.saveSettings(Settings(minKn = 11)); store.saveSettings(Settings(minKn = 12))
        File(dir, "settings.json").writeText("")
        assertEquals(11, store.loadSettings().minKn)
    }

    @Test fun `a finished session does not come back from the copy`() {
        val store = Store(dir)
        val a = com.darcooper.kite.data.ActiveSession(1_700_000_000_000L, "s1", "Beach")
        store.saveActive(a); store.saveActive(a.copy(endMs = 1_700_000_100_000L)); store.saveActive(null)
        assertNull(Store(dir).loadActive())
    }

    private fun widget(spot: String) = com.darcooper.kite.data.WidgetData(spot, com.darcooper.kite.data.Brief(emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))

    @Test fun `downloads that can be fetched again are not copied twice`() {
        val store = Store(dir)
        store.saveNow(emptyMap()); store.saveNow(emptyMap()); store.saveWidget(widget("a")); store.saveWidget(widget("b"))
        assertEquals(emptyList<String>(), dir.listFiles()!!.map { it.name }.filter { it.endsWith(".last") })
    }

    @Test fun `a failed save is reported, not swallowed`() {
        val gone = File(dir, "nowhere")
        val e = runCatching { Store(gone).saveSessions(listOf(session("a"))) }.exceptionOrNull()
        assertNotNull(e)
    }

    @Test fun `no half written files are left behind`() {
        val store = Store(dir)
        repeat(5) { store.saveSessions(listOf(session("a$it"))) }
        assertEquals(emptyList<String>(), dir.listFiles()!!.map { it.name }.filter { "tmp" in it })
    }

    @Test fun `two jobs adding alerts at once both keep theirs`() {
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        repeat(160) { i -> pool.submit { go.await(); Store(dir).addAlerted(setOf("k$i")) } }
        go.countDown(); pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals((0 until 160).map { "k$it" }.toSet(), Store(dir).loadAlerted())
    }

    @Test fun `the list of sent alerts keeps the newest 200`() {
        val store = Store(dir)
        (0 until 230).forEach { store.addAlerted(setOf("k$it")) }
        val kept = store.loadAlerted()
        assertEquals(200, kept.size); assertTrue("k229" in kept); assertFalse("k0" in kept)
    }

    @Test fun `many saves at once never leave an unreadable file`() {
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        repeat(120) { i -> pool.submit { go.await(); Store(dir).saveWidget(widget("line $i ".repeat(60))) } }
        go.countDown(); pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        val w = Store(dir).loadWidget()!!.spot.trim().split("line ").filter { it.isNotBlank() }.map { it.trim() }
        assertEquals(60, w.size)
        assertEquals("all of it comes from the same save", 1, w.toSet().size)
    }
}
