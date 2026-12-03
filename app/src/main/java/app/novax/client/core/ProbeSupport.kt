package app.novax.client.core

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

/** Shared helpers for one-off latency probes through a short-lived Mihomo / sing-box process. */
internal object ProbeSupport {
    fun freePort(): Int =
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    fun portOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300); true }
    } catch (_: Throwable) { false }

    /** The child's output must be drained or it can block once the pipe fills. */
    fun drain(p: Process) {
        Thread { runCatching { p.inputStream.bufferedReader().forEachLine { } } }
            .apply { isDaemon = true }.start()
    }

    /** Waits until [port] accepts connections; false if the process died or [timeoutMs] passed. */
    fun waitForPort(p: Process, port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) return false
            if (portOpen(port)) return true
            Thread.sleep(150)
        }
        return false
    }

    /** Best of two HTTP requests through the local SOCKS/mixed [port], in ms; -1 on failure. */
    fun delayViaSocks(port: Int, url: String): Long {
        var best = -1L
        repeat(2) {
            val ms = try {
                val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
                val t0 = System.nanoTime()
                val c = URL(url).openConnection(proxy) as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "NovaX")
                val code = c.responseCode
                c.disconnect()
                if (code in 200..399) (System.nanoTime() - t0) / 1_000_000 else -1L
            } catch (_: Throwable) { -1L }
            if (ms > 0 && (best < 0 || ms < best)) best = ms
            if (ms < 0) return best
        }
        return best
    }
}
