package app.novax.client.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Runs the official sing-box executable (packaged as libsingbox.so) as a child process, exactly like
 * [MihomoBridge]: sing-box listens on a local mixed (SOCKS/HTTP) port and the Xray TUN forwards to it.
 * The child shares the app UID, which the VPN builder excludes, so sing-box's own sockets bypass the tunnel.
 */
object SingBoxBridge {
    private var process: Process? = null
    private val tail = ArrayDeque<String>()
    private var controllerPort = 0
    private var secret = ""
    private var lastTotal = 0L to 0L

    private fun freePort(): Int =
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun portOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300); true }
    } catch (_: Throwable) { false }

    fun isRunning(): Boolean = process?.isAlive == true

    /** sing-box 1.12 changed the DNS server format; the generated parts follow the binary's version. */
    private fun usesModernDns(exe: File): Boolean = try {
        val p = ProcessBuilder(exe.absolutePath, "version").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(5, TimeUnit.SECONDS)
        val m = Regex("""(\d+)\.(\d+)""").find(out)
        val major = m?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val minor = m?.groupValues?.get(2)?.toIntOrNull() ?: 12
        major > 1 || minor >= 12
    } catch (_: Throwable) { true }

    private fun prepareConfig(raw: String, mixedPort: Int, ctlPort: Int, key: String, modern: Boolean, dnsEnabled: Boolean = true): String {
        val root = JSONObject(raw)
        // Our own local inbound replaces whatever the file had (TUN, mixed, ...).
        root.put("inbounds", JSONArray().put(JSONObject()
            .put("type", "mixed").put("tag", "novax-in")
            .put("listen", "127.0.0.1").put("listen_port", mixedPort)))

        val exp = root.optJSONObject("experimental") ?: JSONObject()
        exp.remove("v2ray_api")
        exp.put("clash_api", JSONObject()
            .put("external_controller", "127.0.0.1:$ctlPort").put("secret", key))
        root.put("experimental", exp)

        val log = root.optJSONObject("log") ?: JSONObject()
        log.remove("output")
        if (!log.has("level")) log.put("level", "warn")
        root.put("log", log)

        if (dnsEnabled) {
            // Go on Android has no system resolver, so provide sing-box DNS only when enabled.
            val dns = root.optJSONObject("dns") ?: JSONObject()
            val servers = dns.optJSONArray("servers")
            if (servers == null || servers.length() == 0) {
                val s = JSONObject().put("tag", "novax-dns")
                if (modern) s.put("type", "udp").put("server", "1.1.1.1") else s.put("address", "1.1.1.1")
                dns.put("servers", JSONArray().put(s))
            }
            root.put("dns", dns)
            if (modern) {
                val route = root.optJSONObject("route") ?: JSONObject()
                if (!route.has("default_domain_resolver")) {
                    val first = dns.optJSONArray("servers")?.optJSONObject(0)?.optString("tag").orEmpty()
                    if (first.isNotBlank()) route.put("default_domain_resolver", first)
                }
                root.put("route", route)
            }
        } else {
            root.remove("dns")
            root.optJSONObject("route")?.remove("default_domain_resolver")
        }
        return root.toString(2)
    }

    /** Starts sing-box with [rawJson] and returns the local mixed port once it accepts connections. */
    @Synchronized
    fun start(context: Context, rawJson: String, dnsEnabled: Boolean = true): Int {
        stop()
        val exe = File(context.applicationInfo.nativeLibraryDir, "libsingbox.so")
        check(exe.exists()) { "فایل اجرایی sing-box (libsingbox.so) داخل APK نیست" }

        val home = File(context.filesDir, "singbox").apply { mkdirs() }
        val mixed = freePort()
        controllerPort = freePort()
        secret = UUID.randomUUID().toString()
        val config = File(home, "config.json")
        config.writeText(prepareConfig(rawJson, mixed, controllerPort, secret, usesModernDns(exe), dnsEnabled))
        lastTotal = 0L to 0L
        synchronized(tail) { tail.clear() }

        val p = ProcessBuilder(exe.absolutePath, "run", "-c", config.absolutePath, "-D", home.absolutePath)
            .redirectErrorStream(true)
            .start()
        process = p
        Thread {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(tail) { tail.addLast(line); while (tail.size > 25) tail.removeFirst() }
                }
            }
        }.apply { isDaemon = true }.start()

        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) {
                val code = runCatching { p.exitValue() }.getOrDefault(-1)
                process = null
                throw IllegalStateException("sing-box بسته شد (کد $code): ${recentLog()}")
            }
            if (portOpen(mixed) && portOpen(controllerPort)) return mixed
            Thread.sleep(250)
        }
        val log = recentLog()
        stop()
        throw IllegalStateException("sing-box در ۳۰ ثانیه آماده نشد: $log")
    }

    /**
     * One-off latency probe: its own process, ports and working directory, so it never touches
     * the live tunnel. Returns ms, or -1 if the profile cannot reach [url].
     */
    fun probe(context: Context, rawJson: String, url: String): Long {
        val exe = File(context.applicationInfo.nativeLibraryDir, "libsingbox.so")
        if (!exe.exists()) return -1
        val dir = File(context.cacheDir, "probe-" + UUID.randomUUID()).apply { mkdirs() }
        var p: Process? = null
        return try {
            val mixed = ProbeSupport.freePort()
            val ctl = ProbeSupport.freePort()
            val config = File(dir, "config.json")
            config.writeText(prepareConfig(rawJson, mixed, ctl, UUID.randomUUID().toString(), usesModernDns(exe)))
            p = ProcessBuilder(exe.absolutePath, "run", "-c", config.absolutePath, "-D", dir.absolutePath)
                .redirectErrorStream(true).start()
            ProbeSupport.drain(p)
            if (!ProbeSupport.waitForPort(p, mixed, 15_000)) -1L else ProbeSupport.delayViaSocks(mixed, url)
        } catch (_: Throwable) {
            -1L
        } finally {
            runCatching { p?.destroyForcibly() }
            runCatching { dir.deleteRecursively() }
        }
    }

    private fun recentLog(): String =
        synchronized(tail) { tail.toList() }.takeLast(6).joinToString(" | ").ifBlank { "بدون خروجی" }

    fun queryTrafficTotal(): Pair<Long, Long> {
        if (controllerPort == 0 || process?.isAlive != true) return lastTotal
        return try {
            val c = URL("http://127.0.0.1:$controllerPort/connections").openConnection() as HttpURLConnection
            c.setRequestProperty("Authorization", "Bearer $secret")
            c.connectTimeout = 800
            c.readTimeout = 1500
            val json = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val o = JSONObject(json)
            val total = o.optLong("uploadTotal") to o.optLong("downloadTotal")
            lastTotal = total
            total
        } catch (_: Throwable) {
            lastTotal
        }
    }

    @Synchronized
    fun stop() {
        val p = process ?: return
        process = null
        runCatching { p.destroyForcibly() }
    }
}
