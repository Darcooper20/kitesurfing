package com.darcooper.kite.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Anonymous FTP downloads, just enough of the protocol to fetch one file in passive mode.
 * The Bureau of Meteorology publishes its observation files this way and nothing in Android
 * speaks FTP any more, so this talks to the server directly over two plain sockets.
 */
object Ftp {
    /**
     * Anonymous logins customarily give an e-mail address as the password. This is a reserved
     * example address, the same one curl sends: nothing about the phone or its owner is sent.
     */
    private const val PASSWORD = "ftp@example.com"

    /**
     * Downloads [path] and hands the stream to [read], which may stop before the end.
     * Throws [IOException] when the server cannot be reached or refuses the file.
     */
    fun <T> retrieve(host: String, path: String, port: Int = 21, timeoutMs: Int = 20_000, read: (InputStream) -> T): T {
        Net.check(host)
        Socket().use { control ->
            control.connect(InetSocketAddress(host, port), timeoutMs)
            control.soTimeout = timeoutMs
            val input = control.getInputStream()
            val out = control.getOutputStream()
            expect(reply(input), 220)
            val user = command(out, input, "USER anonymous")
            if (user.code == 331) expect(command(out, input, "PASS $PASSWORD"), 230, 202) else expect(user, 230)
            expect(command(out, input, "TYPE I"), 200)
            dataSocket(control, out, input, timeoutMs).use { data ->
                val start = command(out, input, "RETR $path")
                if (start.code != 150 && start.code != 125) throw IOException("FTP server said ${start.code} ${start.text}")
                val result = read(data.getInputStream())
                // The reader may have stopped early, so the closing "226" is not waited for.
                runCatching { out.write("QUIT\r\n".toByteArray(Charsets.ISO_8859_1)); out.flush() }
                return result
            }
        }
    }

    /** The whole file in memory. Fails rather than read more than [maxBytes]. */
    fun bytes(host: String, path: String, port: Int = 21, timeoutMs: Int = 20_000, maxBytes: Int = 16_000_000): ByteArray =
        retrieve(host, path, port, timeoutMs) { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > maxBytes) throw IOException("File $path is larger than $maxBytes bytes")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }

    private class Reply(val code: Int, val text: String)

    private fun command(out: OutputStream, input: InputStream, line: String): Reply {
        out.write((line + "\r\n").toByteArray(Charsets.ISO_8859_1))
        out.flush()
        return reply(input)
    }

    private fun expect(r: Reply, vararg codes: Int) {
        if (r.code !in codes) throw IOException("FTP server said ${r.code} ${r.text}")
    }

    /**
     * Opens the connection the file arrives on. Extended passive mode is tried first because it
     * survives address translation; plain passive mode is the fallback. Either way the data
     * connection goes to the host already connected, never to an address named in the reply:
     * servers behind NAT often name one that cannot be reached, and a reply could otherwise
     * point the phone at some third machine.
     */
    private fun dataSocket(control: Socket, out: OutputStream, input: InputStream, timeoutMs: Int): Socket {
        val epsv = command(out, input, "EPSV")
        val port = if (epsv.code == 229) {
            Regex("\\(\\|\\|\\|(\\d+)\\|\\)").find(epsv.text)?.groupValues?.get(1)?.toIntOrNull()
                ?: throw IOException("FTP server sent an unreadable reply: ${epsv.text}")
        } else {
            val pasv = command(out, input, "PASV")
            expect(pasv, 227)
            val n = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(pasv.text)?.groupValues?.drop(1)?.map { it.toInt() }
                ?: throw IOException("FTP server sent an unreadable reply: ${pasv.text}")
            n[4] * 256 + n[5]
        }
        if (port !in 1..65535) throw IOException("FTP server named an impossible port: $port")
        return Socket().apply {
            try {
                connect(InetSocketAddress(control.inetAddress, port), timeoutMs)
                soTimeout = timeoutMs
            } catch (e: IOException) {
                runCatching { close() }
                throw e
            }
        }
    }

    /** One reply, which may run over several lines: "220-text" lines end with a "220 text" line. */
    private fun reply(input: InputStream): Reply {
        val first = line(input)
        val code = first.take(3).toIntOrNull() ?: throw IOException("Not an FTP server: ${first.take(60)}")
        var last = first
        if (first.length > 3 && first[3] == '-') {
            var guard = 0
            while (!(last.startsWith("$code ") || last == "$code")) {
                if (++guard > 500) throw IOException("FTP reply too long")
                last = line(input)
            }
        }
        return Reply(code, last.drop(4).trim())
    }

    private fun line(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) { if (sb.isEmpty()) throw IOException("FTP server closed the connection") else break }
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 2000) throw IOException("FTP reply line too long")
        }
        return sb.toString()
    }
}
