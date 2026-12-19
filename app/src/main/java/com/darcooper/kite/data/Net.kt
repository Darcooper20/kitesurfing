package com.darcooper.kite.data

import java.io.IOException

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
}
