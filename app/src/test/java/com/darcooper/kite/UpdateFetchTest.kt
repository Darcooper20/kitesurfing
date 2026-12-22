package com.darcooper.kite

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.UpdateInfo
import com.darcooper.kite.data.Updater
import com.darcooper.kite.ui.MainViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest

/** Getting an update from a stand-in for the page that holds it. That page keeps one file only: a newer build replaces the one before. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateFetchTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val base get() = "http://127.0.0.1:${server.localPort}/"
    private val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun info(code: Int, apk: ByteArray) = UpdateInfo(code, "0.$code.0", "kite.apk", sha(apk), apk.size.toLong())
    private fun publish(code: Int, apk: ByteArray) {
        files["/version.json"] = """{"versionCode":$code,"versionName":"0.$code.0","apk":"kite.apk","sha256":"${sha(apk)}","sizeBytes":${apk.size}}""".toByteArray()
        files["/kite.apk"] = apk
    }
    private val a = ByteArray(5_000) { 1 }
    private val b = ByteArray(6_000) { 2 }

    @Before fun start() {
        kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val asked = s.getInputStream().bufferedReader().let { r -> r.readLine().also { while (!r.readLine().isNullOrEmpty()) Unit } }
                    val body = files[asked.split(" ")[1].substringBefore("?")]
                    val head = if (body == null) "HTTP/1.1 404 Not Found\r\nContent-Length: 0" else "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}"
                    s.getOutputStream().run { write("$head\r\nConnection: close\r\n\r\n".toByteArray()); body?.let(::write); flush() }
                }
            }
        }
    }
    @After fun stop() = server.close()

    @Test fun `a build that came out since the update was found is the one that is installed`() {
        val found = info(29, a)
        publish(30, b)
        val (got, file) = runBlocking { Updater.fetchNewest(app, found, base) {} }
        assertEquals(30, got.versionCode)
        assertTrue(b.contentEquals(file.readBytes()))
    }

    @Test fun `when nothing is newer the one found is installed`() {
        publish(29, a)
        val (got, file) = runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }
        assertEquals(29, got.versionCode)
        assertTrue(a.contentEquals(file.readBytes()))
    }

    @Test fun `an old copy of the version file does not take the update back`() {
        // The page can hand out a copy up to five minutes old.
        publish(30, b)
        files["/version.json"] = """{"versionCode":29,"versionName":"0.29.0","apk":"kite.apk","sha256":"${sha(a)}","sizeBytes":5000}""".toByteArray()
        val (got, file) = runBlocking { Updater.fetchNewest(app, info(30, b), base) {} }
        assertEquals(30, got.versionCode)
        assertTrue(b.contentEquals(file.readBytes()))
    }

    @Test fun `a file that does not fit its version is thrown away, and it says when to try again`() {
        publish(30, b); files["/kite.apk"] = a
        val e = runCatching { runBlocking { Updater.fetchNewest(app, info(30, b), base) {} } }.exceptionOrNull()
        assertTrue("$e", e!!.message!!.contains("in five minutes"))
        assertEquals(0, java.io.File(app.cacheDir, "updates").listFiles()!!.size)
    }

    @Test fun `what is already here is not downloaded again`() {
        // The app was left during the download, so Android did not show its prompt, or installs had to be allowed first.
        publish(29, a)
        val (_, first) = runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }
        files.remove("/kite.apk")
        val (_, again) = runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }
        assertEquals(first, again); assertTrue(a.contentEquals(again.readBytes()))
    }

    @Test fun `half a download is, and a newer version too`() {
        publish(29, a)
        val (_, file) = runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }
        file.writeBytes(a.copyOf(2_000))
        assertTrue(a.contentEquals(runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }.second.readBytes()))
        publish(30, b)
        assertTrue(b.contentEquals(runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }.second.readBytes()))
        assertEquals("only the newest is kept", listOf("kite-30.apk"), java.io.File(app.cacheDir, "updates").list()!!.toList())
    }

    // ---- When it looks -------------------------------------------------------------------------

    private val hour = 3_600_000L
    private var t = 1_800_000_000_000
    private var asked = 0
    private var newest: () -> UpdateInfo = { info(1, a) }
    private val vm by lazy { MainViewModel(app, newestFor = { asked++; newest() }, clock = { t }) }
    private fun look(manual: Boolean = false) {
        val before = asked
        vm.checkForUpdate(app, manual)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2) }
        assertTrue(asked - before <= 1)
    }

    @Test fun `an app that stays open for days looks again`() {
        look(); assertEquals(1, asked)
        t += 5 * hour; look(); assertEquals("not at every return", 1, asked)
        newest = { info(Int.MAX_VALUE, b) }
        t += 2 * hour; look()
        assertEquals(2, asked); assertEquals(Int.MAX_VALUE, vm.update?.versionCode)
    }

    @Test fun `without a signal it looks again at the next chance`() {
        newest = { throw java.io.IOException("offline") }
        look(); look()
        assertEquals(2, asked); assertEquals("and does not complain about it", null, vm.updateStatus)
        newest = { info(Int.MAX_VALUE, b) }
        look()
        assertEquals(Int.MAX_VALUE, vm.update?.versionCode)
    }

    @Test fun `asking by hand always looks`() {
        look(); look(manual = true)
        assertEquals(2, asked); assertEquals("You have the latest version.", vm.updateStatus)
    }

    @Test fun `the file of an update that is installed is cleared away`() {
        publish(29, a)
        val (_, file) = runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }
        look()
        assertEquals("nothing newer than what is installed, so it is no longer needed", false, file.exists())
    }

    @Test fun `without the version file it still gets the one it knows of`() {
        publish(29, a); files.remove("/version.json")
        assertEquals(29, runBlocking { Updater.fetchNewest(app, info(29, a), base) {} }.first.versionCode)
    }
}
