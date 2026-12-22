package com.darcooper.kite

import com.darcooper.kite.data.Net
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/** What the screen says when a download fails. Android's own words name sockets and addresses. */
class NetWordsTest {
    @Test fun `a phone without a connection`() {
        assertEquals("no connection", Net.words(UnknownHostException("Unable to resolve host \"api.open-meteo.com\": No address associated with hostname")))
        assertEquals("no connection", Net.words(ConnectException("failed to connect to /1.2.3.4 (port 443) from /10.0.2.16 (port 46810) after 20000ms")))
    }

    @Test fun `a server that takes too long`() = assertEquals("no answer in time", Net.words(SocketTimeoutException("timeout")))

    @Test fun `a connection that breaks off, in all the ways Android says it`() {
        for (e in listOf(
            SSLException("SSL handshake aborted: ssl=0x704db789b188: I/O error during system call, Connection reset by peer"),
            SSLHandshakeException("Connection closed by peer"), SocketException("Connection reset"), SocketException("Software caused connection abort"),
            EOFException(), IOException("unexpected end of stream on Connection{api.open-meteo.com:443, proxy=DIRECT@ hostAddress=1.2.3.4}"),
        )) assertEquals("the connection broke off", Net.words(e))
    }

    @Test fun `what the app or the service says itself is kept`() {
        assertEquals("Open-Meteo: Minutely API request limit exceeded.", Net.words(IllegalStateException("Open-Meteo: Minutely API request limit exceeded.")))
        assertEquals("FTP server said 550 No such file", Net.words(IOException("FTP server said 550 No such file")))
        assertTrue(Net.words(NullPointerException()).isNotBlank())
    }
}
