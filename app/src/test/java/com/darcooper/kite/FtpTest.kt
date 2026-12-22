package com.darcooper.kite

import com.darcooper.kite.data.Ftp
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * A small FTP server on localhost that speaks just enough of the protocol to be downloaded
 * from. [epsv] off makes it refuse extended passive mode, as some old servers do, and it then
 * names an address that cannot be reached in its PASV reply, as servers behind NAT do.
 */
class FakeFtp(private val files: Map<String, ByteArray>, private val epsv: Boolean = true) : AutoCloseable {
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort
    // Read while the server is still writing to it.
    val commands: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
    @Volatile var sessions = 0

    private val worker = thread(isDaemon = true) {
        while (!server.isClosed) {
            val s = runCatching { server.accept() }.getOrNull() ?: break
            sessions++
            runCatching { serve(s) }
            runCatching { s.close() }
        }
    }

    private fun serve(s: Socket) {
        val out = s.getOutputStream()
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        fun say(line: String) { out.write((line + "\r\n").toByteArray(Charsets.ISO_8859_1)); out.flush() }
        // A two-line greeting: the client has to read to the last line before it speaks.
        say("220-Welcome to the test server")
        say("220 Ready")
        var data: ServerSocket? = null
        while (true) {
            val line = reader.readLine() ?: return
            commands += line
            val cmd = line.substringBefore(' ').uppercase()
            val arg = line.substringAfter(' ', "")
            when (cmd) {
                "USER" -> say("331 Password required")
                "PASS" -> say("230 Logged in")
                "TYPE" -> say("200 Type set")
                "EPSV" -> if (epsv) {
                    data = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
                    say("229 Entering Extended Passive Mode (|||${data.localPort}|)")
                } else say("500 Unknown command")
                "PASV" -> {
                    data = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
                    val p = data.localPort
                    say("227 Entering Passive Mode (10,255,255,1,${p / 256},${p % 256})")
                }
                "RETR" -> {
                    val bytes = files[arg]
                    val d = data
                    if (bytes == null) say("550 $arg: No such file")
                    else if (d == null) say("425 Use PASV first")
                    else {
                        say("150 Opening data connection")
                        d.accept().use { c -> runCatching { c.getOutputStream().write(bytes); c.getOutputStream().flush() } }
                        d.close(); data = null
                        say("226 Transfer complete")
                    }
                }
                "QUIT" -> { say("221 Bye"); return }
                else -> say("502 Not implemented")
            }
        }
    }

    override fun close() { server.close(); worker.join(2000) }
}

class FtpTest {
    private var server: FakeFtp? = null
    @After fun stop() { server?.close() }

    private fun payload(n: Int) = ByteArray(n) { (it * 31 % 251).toByte() }

    @Test fun downloadsAFileInExtendedPassiveMode() {
        val body = payload(300_000)
        val s = FakeFtp(mapOf("/anon/gen/fwo/IDV60920.xml" to body)).also { server = it }
        assertArrayEquals(body, Ftp.bytes("127.0.0.1", "/anon/gen/fwo/IDV60920.xml", port = s.port))
        assertEquals(listOf("USER", "PASS", "TYPE", "EPSV", "RETR"), s.commands.map { it.substringBefore(' ') }.take(5))
        assertTrue("binary mode keeps the bytes as they are", "TYPE I" in s.commands)
    }

    @Test fun logsInWithoutAnythingPersonal() {
        val s = FakeFtp(mapOf("/a" to payload(10))).also { server = it }
        Ftp.bytes("127.0.0.1", "/a", port = s.port)
        assertEquals("USER anonymous", s.commands[0])
        // The customary e-mail style password, with a reserved example address rather than a real one.
        assertEquals("PASS ftp@example.com", s.commands[1])
    }

    @Test fun fallsBackToPasvAndIgnoresTheAddressInTheReply() {
        val body = payload(70_000)
        val s = FakeFtp(mapOf("/f.tgz" to body), epsv = false).also { server = it }
        // The reply names 10.255.255.1, which cannot be reached: the data connection must go to the server we are already talking to.
        assertArrayEquals(body, Ftp.bytes("127.0.0.1", "/f.tgz", port = s.port, timeoutMs = 5_000))
        assertTrue(s.commands.any { it == "PASV" })
    }

    @Test fun aMissingFileFailsWithTheServersReply() {
        val s = FakeFtp(emptyMap()).also { server = it }
        try {
            Ftp.bytes("127.0.0.1", "/nope.xml", port = s.port)
            fail("expected an error")
        } catch (e: java.io.IOException) {
            assertTrue(e.message, e.message!!.contains("550"))
        }
    }

    @Test fun aReaderMayStopBeforeTheEnd() {
        val body = payload(2_000_000)
        val s = FakeFtp(mapOf("/big" to body)).also { server = it }
        val head = Ftp.retrieve("127.0.0.1", "/big", port = s.port) { input -> ByteArray(1000).also { var n = 0; while (n < 1000) n += input.read(it, n, 1000 - n) } }
        assertArrayEquals(body.copyOf(1000), head)
    }

    @Test fun refusesToFillMemoryWithAnOversizedFile() {
        val s = FakeFtp(mapOf("/big" to payload(50_000))).also { server = it }
        try {
            Ftp.bytes("127.0.0.1", "/big", port = s.port, maxBytes = 10_000)
            fail("expected an error")
        } catch (e: java.io.IOException) {
            assertFalse(e.message.isNullOrBlank())
        }
    }

    @Test fun nothingListeningIsAnErrorNotAHang() {
        val free = ServerSocket(0).use { it.localPort }
        val t0 = System.currentTimeMillis()
        try {
            Ftp.bytes("127.0.0.1", "/a", port = free, timeoutMs = 3_000)
            fail("expected an error")
        } catch (e: java.io.IOException) {
            assertTrue(System.currentTimeMillis() - t0 < 10_000)
        }
    }
}
