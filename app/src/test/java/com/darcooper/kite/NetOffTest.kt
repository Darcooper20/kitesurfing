package com.darcooper.kite

import com.darcooper.kite.data.Ftp
import com.darcooper.kite.data.Net
import com.darcooper.kite.data.httpBytes
import com.darcooper.kite.data.httpGet
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The unit tests run with the network switched off. Screens under test build the real view model,
 * which downloads forecasts and station readings; nothing a test does may reach a real service.
 * The hosts here do not exist, so even a missing switch would not send a request anywhere.
 */
class NetOffTest {
    private fun refused(block: () -> Unit) = assertTrue(assertThrows(IOException::class.java, block).message!!.contains("switched off"))

    @Test fun theTestsRunWithTheNetworkOff() = assertTrue(Net.off)

    @Test fun aWebRequestIsRefusedBeforeItLeavesTheMachine() = refused { httpGet("https://kite-test.invalid/v1/forecast") }

    @Test fun aRequestForRawBytesIsRefused() = refused { httpBytes("https://kite-test.invalid/tile.png") }

    @Test fun anFtpDownloadIsRefused() = refused { Ftp.bytes("kite-test.invalid", "/anon/gen/fwo/IDV60920.xml") }

    @Test fun thisMachineStaysReachableForStandInServers() {
        Net.check("127.0.0.1")
        Net.check("localhost")
    }
}
