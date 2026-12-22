package com.darcooper.kite.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** The service's front door did not reach the service behind it (HTTP 502). Nearly always over by the next request. */
class BadGateway(host: String) : IOException("HTTP 502 from $host")

/**
 * The switch that keeps the unit tests off the network. When the JVM runs with
 * `-Dkite.offline=true`, as the Gradle test task does, every outbound request fails at once
 * instead of reaching a real service. Screens under test build the real view model, which would
 * otherwise download forecasts and station readings on every run and use up the free services'
 * daily allowances. Nothing sets it on a phone. This machine itself stays reachable, for tests
 * that run a stand-in server.
 */
object Net {
    val off: Boolean = System.getProperty("kite.offline") == "true"

    /** Throws when the network is switched off and [host] is not this machine. */
    fun check(host: String?) {
        if (off && host != "127.0.0.1" && host != "localhost" && host != "::1") {
            throw IOException("Network is switched off for tests (kite.offline)")
        }
    }

    /** A connection that was there and broke off, as opposed to none at all or no answer. */
    private fun brokeOff(e: Throwable) = e !is ConnectException && e !is NoRouteToHostException &&
        (e is SocketException || e is SSLException || e is EOFException || (e is IOException && e.message.orEmpty().let { it.startsWith("unexpected end") || it.startsWith("Premature EOF") }))

    /** The address a short link leads to. */
    suspend fun follow(link: String): String = withContext(Dispatchers.IO) {
        val url = URL(link)
        check(url.host)
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "KiteApp/0.1 (Android)")
            c.responseCode
            c.url.toString()
        } finally { c.disconnect() }
    }

    /** Runs a request, and once more when the connection broke off, which is common on a phone network, or the service's gateway stumbled: the second try nearly always works. */
    fun <T> request(send: () -> T): T = try { send() } catch (e: IOException) {
        if (!brokeOff(e) && e !is BadGateway) throw e
        Thread.sleep(400)
        send()
    }

    /**
     * Why something failed, in words for the screen. What Android says about a broken connection, such as
     * "ssl=0x704db789b188: I/O error during system call", tells the reader nothing. Everything else keeps its own message.
     */
    fun words(e: Throwable): String = when {
        e is UnknownHostException || e is ConnectException || e is NoRouteToHostException -> "no connection"
        e is SocketTimeoutException -> "no answer in time"
        brokeOff(e) -> "the connection broke off"
        else -> e.message ?: e.javaClass.simpleName
    }
}
