package com.darcooper.kite

import com.darcooper.kite.data.Net
import com.darcooper.kite.data.httpBytes
import com.darcooper.kite.data.httpGet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.concurrent.thread

/** On a phone network a connection now and then breaks off half way. Asking once more nearly always works. */
class RetryTest {
    private var asked = 0
    /** Fails with [e] the first [times] times. */
    private fun ask(e: Throwable, times: Int = 1) = runCatching { Net.request { asked++; if (asked <= times) throw e; "hello" } }

    @Test fun `a request that breaks off is sent once more`() {
        assertEquals("hello", ask(SocketException("Connection reset")).getOrThrow()); assertEquals(2, asked)
    }

    @Test fun `once, not for ever`() {
        assertTrue(ask(IOException("unexpected end of stream on Connection{x}"), times = 9).isFailure); assertEquals(2, asked)
    }

    @Test fun `without a connection, without an answer or with a no it is not`() {
        for (e in listOf(UnknownHostException("x"), ConnectException("refused"), SocketTimeoutException("timeout"), IllegalStateException("HTTP 503 from x"), IOException("FTP server said 550"))) {
            asked = 0
            assertTrue(ask(e).isFailure); assertEquals("$e", 1, asked)
        }
    }

    /** The first two connections are dropped, because this computer's Java already tries twice by itself. A phone does not in every case. */
    private fun dropsTwo(get: (String) -> String) = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).use { server ->
        thread(isDaemon = true) {
            var n = 0
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val lines = s.getInputStream().bufferedReader()
                    while (lines.readLine().orEmpty().isNotEmpty()) Unit
                    if (++n > 2) s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello".toByteArray())
                }
            }
        }
        assertEquals("hello", get("http://127.0.0.1:${server.localPort}/x"))
    }

    /** Asks a server that answers with [codes] one after the other, and after them with "hello". Gives what came back, or why not, and how often it was asked. */
    private fun answering(vararg codes: Int, get: (String) -> String): Pair<String?, Int> = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).use { server ->
        val asked = java.util.concurrent.atomic.AtomicInteger()
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val lines = s.getInputStream().bufferedReader()
                    while (lines.readLine().orEmpty().isNotEmpty()) Unit
                    val code = codes.getOrNull(asked.getAndIncrement())
                    val body = if (code == null) "hello" else "<html>$code</html>"
                    s.getOutputStream().write("HTTP/1.1 ${code ?: 200} X\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }
        runCatching { get("http://127.0.0.1:${server.localPort}/x") }.let { r -> r.getOrElse { it.message } to asked.get() }
    }

    // On 22 Dec 2026 aviationweather.gov answered about 1 request in 20 with "502 Bad Gateway" within 0.2 s, and the next one normally.
    @Test fun `a gateway that stumbles is asked once more`() {
        assertEquals("hello" to 2, answering(502) { httpGet(it, 3_000) })
        assertEquals("hello" to 2, answering(502) { httpBytes(it, 3_000).decodeToString() })
    }

    @Test fun `one that stays down is reported`() {
        assertEquals("HTTP 502 from 127.0.0.1" to 2, answering(502, 502) { httpGet(it, 3_000) })
    }

    @Test fun `any other refusal stands at once`() {
        for (code in listOf(400, 404, 429, 500, 503, 504)) assertEquals("HTTP $code from 127.0.0.1" to 1, answering(code) { httpGet(it, 3_000) })
    }

    @Test fun `every download goes that way`() {
        dropsTwo { httpGet(it, 3_000) }
        dropsTwo { httpBytes(it, 3_000).decodeToString() }
    }
}
