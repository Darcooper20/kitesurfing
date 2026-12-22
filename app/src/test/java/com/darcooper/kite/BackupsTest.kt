package com.darcooper.kite

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.darcooper.kite.data.Backup
import com.darcooper.kite.data.BackupPlace
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Store
import com.darcooper.kite.work.Backups
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** The backup that keeps itself up to date in a file the user chose: when it writes, and above all when it must not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupsTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(ctx.filesDir)
    private val uri: Uri = Uri.parse("content://drive.example/kite-backup.json")

    /** Stands in for a file on Drive or on the phone. */
    private var held = ByteArray(0)
    private var writes = 0
    private var broken: IOException? = null
    /** Some places write over the start of the old file and leave the rest of it behind. */
    private var leavesTheRest = false

    private fun session(id: String) = Session(id, 1_000, "s", "Beach", "k", 18.0, null, 200, 0)
    private fun save(now: Long = 5_000, force: Boolean = false) = runBlocking { Backups.save(ctx, now, force, waits = listOf(0)) }
    private fun choose(now: Long = 5_000) = runBlocking { Backups.choose(ctx, uri, now) }
    private fun heldBackup(): Backup = store.parseBackup(held.decodeToString())

    @Before fun setUp() {
        ctx.filesDir.listFiles()?.forEach { it.delete() }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            ctx, Configuration.Builder().setMinimumLoggingLevel(Log.ERROR).setExecutor(SynchronousExecutor()).build())
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri) { broken?.let { throw it }; ByteArrayInputStream(held) }
        shadowOf(ctx.contentResolver).registerOutputStreamSupplier(uri) {
            broken?.let { throw it }
            object : ByteArrayOutputStream() {
                override fun close() { writes++; held = if (leavesTheRest) toByteArray() + held.drop(size()) else toByteArray() }
            }
        }
    }
    @After fun tearDown() = WorkManagerTestInitHelper.closeWorkDatabase()

    @Test fun `choosing a place saves at once, and later changes follow`() {
        store.saveSessions(listOf(session("a")))
        assertNull(choose())
        assertEquals(listOf("a"), heldBackup().sessions.map { it.id })
        store.saveSessions(listOf(session("a"), session("b")))
        val after = save(now = 9_000)!!
        assertEquals(listOf("a", "b"), heldBackup().sessions.map { it.id })
        assertEquals(9_000L, after.savedAtMs); assertNull(after.error); assertEquals("kite-backup.json", after.name)
    }

    @Test fun `nothing is written while nothing has changed, and moving the map is no change`() {
        store.saveSessions(listOf(session("a"))); choose()
        assertEquals(1, writes)
        store.saveSettings(store.loadSettings().copy(mapAt = listOf(-38.0, 145.0, 9.0), askedLocation = true))
        assertEquals("the time of the last save stands", 5_000L, save(now = 9_000)!!.savedAtMs)
        assertEquals(1, writes)
        store.saveSettings(store.loadSettings().copy(minKn = 12)); save()
        assertEquals(2, writes)
    }

    @Test fun `a place that cannot be reached is said, and tried again without a new change`() {
        store.saveSessions(listOf(session("a"))); choose()
        store.saveSessions(listOf(session("a"), session("b"))); broken = IOException("no connection")
        val failed = save(now = 9_000)!!
        assertTrue(failed.error!!, failed.error!!.contains("no connection"))
        assertEquals("still the time of the last good one", 5_000L, failed.savedAtMs)
        broken = null
        assertNull(save(now = 12_000)!!.error)
        assertEquals(2, heldBackup().sessions.size)
    }

    @Test fun `a file that was deleted or closed to Kite says what to do`() {
        store.saveSessions(listOf(session("a"))); choose()
        broken = java.io.FileNotFoundException("open failed: ENOENT (No such file or directory)")
        val said = save(force = true)!!.error!!
        assertTrue(said, said.contains("kite-backup.json is no longer there") && said.contains("Tap Stop, then choose a place again") && !said.contains("ENOENT"))
    }

    @Test fun `a file that does not read back as it was written is not called a backup`() {
        store.saveSessions(List(20) { session("a$it") }); choose()
        store.saveSessions(List(12) { session("a$it") }); leavesTheRest = true
        assertTrue(save()!!.error!!.contains("read back"))
        leavesTheRest = false
        assertNull(save()!!.error)
        assertEquals(12, heldBackup().sessions.size)
    }

    @Test fun `a phone that has lost its sessions does not wipe the good backup`() {
        store.saveSessions(List(8) { session("a$it") }); choose()
        File(ctx.filesDir, "sessions.json").delete(); File(ctx.filesDir, "sessions.json.last").delete()
        store.saveKites(listOf(Kite("k", "9 m", 9.0)))
        val held = save()!!
        assertEquals(8, heldBackup().sessions.size)
        assertTrue(held.error!!, held.error!!.contains("8 sessions") && held.error!!.contains("Restore"))
        assertNull("the user may still say so", save(force = true)!!.error)
        assertEquals(0, heldBackup().sessions.size)
    }

    @Test fun `taking out a session or two is no reason to stop`() {
        store.saveSessions(List(8) { session("a$it") }); choose()
        store.saveSessions(List(6) { session("a$it") })
        assertNull(save()!!.error)
        assertEquals(6, heldBackup().sessions.size)
    }

    @Test fun `a chosen file with sessions this phone does not have is offered back, not written over`() {
        held = store.exportBackup(1_000).let { Store(File(ctx.cacheDir, "old").apply { mkdirs() }).run { saveSessions(listOf(session("x"))); exportBackup(1_000) } }.toByteArray()
        store.saveSessions(listOf(session("a")))
        val found = choose()
        assertNotNull(found)
        assertEquals(0, writes); assertNull(store.loadBackupPlace())
        store.importBackup(store.parseBackup(found!!))
        assertNull("once it is restored there is nothing to lose", choose())
        assertEquals(setOf("a", "x"), heldBackup().sessions.map { it.id }.toSet())
    }

    @Test fun `a chosen file that holds something else is left alone`() {
        for (other in listOf("my shopping list", """{"title":"someone else's data"}""")) {
            held = other.toByteArray()
            val e = runCatching { choose() }.exceptionOrNull()
            assertTrue("$e", e!!.message!!.contains("holds something else"))
            assertEquals(0, writes); assertNull(store.loadBackupPlace())
        }
    }

    @Test fun `a chosen file that cannot be read right now is left alone, and no place is kept`() {
        held = Store(File(ctx.cacheDir, "old").apply { mkdirs() }).run { saveSessions(listOf(session("x"))); exportBackup(1_000) }.toByteArray()
        broken = IOException("no connection")
        val e = runCatching { choose() }.exceptionOrNull()
        assertTrue("$e", e?.message.orEmpty().let { it.contains("could not be read") && it.contains("no connection") })
        assertNull(store.loadBackupPlace())
        broken = null; save()
        assertEquals(listOf("x"), heldBackup().sessions.map { it.id })
    }

    @Test fun `a new file that is known to be empty is written even where an empty file cannot be read`() {
        shadowOf(ctx.contentResolver).setCursor(uri, org.robolectric.fakes.RoboCursor().apply {
            setColumnNames(listOf(android.provider.OpenableColumns.SIZE)); setResults(arrayOf(arrayOf<Any>(0L)))
        })
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri) { if (held.isEmpty()) throw IOException("nothing here yet"); ByteArrayInputStream(held) }
        store.saveSessions(listOf(session("a")))
        assertNull(choose())
        assertEquals(listOf("a"), heldBackup().sessions.map { it.id })
    }

    /** The log is damaged after the last backup, so the phone goes back to the copy before the newest session. */
    private fun damaged() {
        store.saveSessions(listOf(session("a"))); store.saveSessions(listOf(session("a"), session("b"))); choose()
        File(ctx.filesDir, "sessions.json").writeText("{ half")
    }

    @Test fun `after a damaged file the backup waits, so that it can bring back what was lost`() {
        damaged()
        val said = save(now = 9_000)!!.error.orEmpty()
        assertEquals("the good copy stands", listOf("a", "b"), heldBackup().sessions.map { it.id })
        assertTrue(said, said.contains("could not read") && said.contains("Restore") && said.contains("Save now"))
        store.saveSessions(listOf(session("a"), session("c")))
        assertNotNull("a later change does not lift it", save(now = 10_000)!!.error)
        store.importBackup(heldBackup())
        assertNull("restoring does", save(now = 11_000)!!.error)
        assertEquals(setOf("a", "b", "c"), heldBackup().sessions.map { it.id }.toSet())
    }

    @Test fun `after a damaged file Save now replaces the backup, and it goes on from there`() {
        damaged()
        assertNotNull(save(now = 9_000)!!.error)
        assertNull(save(now = 10_000, force = true)!!.error)
        assertEquals(listOf("a"), heldBackup().sessions.map { it.id })
        store.saveSessions(listOf(session("a"), session("c")))
        assertNull(save(now = 11_000)!!.error)
        assertEquals(listOf("a", "c"), heldBackup().sessions.map { it.id })
    }

    @Test fun `leaving the app queues a copy only when a place has been chosen`() {
        fun jobs() = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork(Backups.WORK).get().count { it.state != WorkInfo.State.CANCELLED }
        Backups.queue(ctx); assertEquals(0, jobs())
        store.saveBackupPlace(BackupPlace(uri.toString(), "kite-backup.json"))
        Backups.queue(ctx); assertEquals(1, jobs())
    }

    @Test fun `stopping forgets the place and leaves the file`() {
        store.saveSessions(listOf(session("a"))); choose()
        Backups.stop(ctx)
        assertNull(store.loadBackupPlace()); assertNull(save())
        assertEquals(1, heldBackup().sessions.size)
    }
}
