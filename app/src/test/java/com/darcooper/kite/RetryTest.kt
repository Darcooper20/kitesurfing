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

    @Test fun `every download goes that way`() {
        dropsTwo { httpGet(it, 3_000) }
        dropsTwo { httpBytes(it, 3_000).decodeToString() }
    }
}
