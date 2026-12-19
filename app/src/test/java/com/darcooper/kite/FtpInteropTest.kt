package com.darcooper.kite

import com.darcooper.kite.data.Ftp
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.MessageDigest

/**
 * Downloads from a real FTP server program instead of the test double in [FakeFtp], to prove
 * the client is not just agreeing with itself. Skipped unless KITE_FTP_PORT names a server on
 * localhost that serves KITE_FTP_PATH, whose SHA-256 is KITE_FTP_SHA. For example:
 *   python3 -m pyftpdlib -i 127.0.0.1 -p 2121 -d some/folder
 */
class FtpInteropTest {
    @Test fun downloadsFromARealServer() {
        val port = System.getenv("KITE_FTP_PORT")?.toIntOrNull()
        assumeTrue("no real FTP server configured", port != null)
        val bytes = Ftp.bytes("127.0.0.1", System.getenv("KITE_FTP_PATH"), port = port!!)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(System.getenv("KITE_FTP_SHA"), sha)
    }
}
