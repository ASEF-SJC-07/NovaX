package app.novax.client.core

import android.content.Context
import org.json.JSONObject
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.UUID

/**
 * Runs the official Mihomo executable (packaged as libmihomo.so) as a child process.
 *
 * Why a process and not an AAR: Mihomo's gomobile AAR and the Xray AAR both ship a
 * libgojni.so with the same name, and only one of them can exist in an APK. Dropping the
 * Mihomo one left its native methods missing (UnsatisfiedLinkError on libclash.Libclash._init).
 * A separate executable has no such conflict.
 *
 * Mihomo only exposes a local mixed (SOCKS/HTTP) port; the Xray TUN inbound forwards every
 * packet to that port, so all of the YAML's groups/rules/providers keep working.
 * The child shares the app UID, which the VPN builder excludes, so Mihomo's own sockets
 * never loop back into the tunnel.
 */
object MihomoBridge {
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

    @Suppress("UNCHECKED_CAST")
    private fun prepareConfig(raw: String, mixedPort: Int, ctlPort: Int, key: String, useLocalGeo: Boolean, dnsEnabled: Boolean = true): String {
        val loaded = Yaml(SafeConstructor(LoaderOptions())).load<Any>(raw) as? Map<Any?, Any?>
            ?: throw IllegalArgumentException("فایل YAML معتبر نیست")
        val root = LinkedHashMap<Any?, Any?>(loaded)
        listOf("port", "socks-port", "redir-port", "tproxy-port", "tun", "authentication",
            "external-controller-unix", "external-controller-tls", "external-ui", "external-ui-name", "external-ui-url")
            .forEach { root.remove(it) }
        root["mixed-port"] = mixedPort
        root["allow-lan"] = false
        root["bind-address"] = "127.0.0.1"
        root["external-controller"] = "127.0.0.1:$ctlPort"
        root["secret"] = key
        if (useLocalGeo && root["geodata-mode"] == null) root["geodata-mode"] = true

        if (dnsEnabled) {
            // Go on Android has no system resolver, so provide Mihomo DNS only when enabled.
            val dns = LinkedHashMap<Any?, Any?>((root["dns"] as? Map<Any?, Any?>) ?: emptyMap())
            dns.remove("listen")
            if (dns["enable"] != true) dns["enable"] = true
            if ((dns["nameserver"] as? List<*>).isNullOrEmpty()) dns["nameserver"] = listOf("https://1.1.1.1/dns-query", "8.8.8.8")
            if ((dns["default-nameserver"] as? List<*>).isNullOrEmpty()) dns["default-nameserver"] = listOf("1.1.1.1", "8.8.8.8")
            root["dns"] = dns
        } else root.remove("dns")

        val options = DumperOptions().apply { defaultFlowStyle = DumperOptions.FlowStyle.BLOCK }
        return Yaml(options).dump(root)
    }

    /** Starts Mihomo with [rawYaml] and returns the local mixed port once it accepts connections. */
    @Synchronized
    fun start(context: Context, rawYaml: String, geoDir: File, dnsEnabled: Boolean = true): Int {
        stop()
        val exe = File(context.applicationInfo.nativeLibraryDir, "libmihomo.so")
        check(exe.exists()) { "فایل اجرایی Mihomo (libmihomo.so) داخل APK نیست" }

        val home = File(context.filesDir, "mihomo").apply { mkdirs() }
        var useLocalGeo = false
        val geoip = File(geoDir, "geoip.dat")
        val geosite = File(geoDir, "geosite.dat")
        if (geoip.exists() && geosite.exists()) {
            runCatching {
                geoip.copyTo(File(home, "geoip.dat"), overwrite = true)
                geosite.copyTo(File(home, "geosite.dat"), overwrite = true)
                useLocalGeo = true
            }
        }

        val mixed = freePort()
        controllerPort = freePort()
        secret = UUID.randomUUID().toString()
        val config = File(home, "config.yaml")
        config.writeText(prepareConfig(rawYaml, mixed, controllerPort, secret, useLocalGeo, dnsEnabled))
        lastTotal = 0L to 0L
        synchronized(tail) { tail.clear() }

        val p = ProcessBuilder(exe.absolutePath, "-d", home.absolutePath, "-f", config.absolutePath)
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

        val deadline = System.currentTimeMillis() + 40_000
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) {
                val code = runCatching { p.exitValue() }.getOrDefault(-1)
                process = null
                throw IllegalStateException("Mihomo بسته شد (کد $code): ${recentLog()}")
            }
            if (portOpen(mixed) && portOpen(controllerPort)) return mixed
            Thread.sleep(250)
        }
        val log = recentLog()
        stop()
        throw IllegalStateException("Mihomo در ۴۰ ثانیه آماده نشد: $log")
    }

    /**
     * One-off latency probe: its own process, ports and working directory, so it never touches
     * the live tunnel. Returns ms, or -1 if the profile cannot reach [url].
     */
    fun probe(context: Context, rawYaml: String, geoDir: File, url: String): Long {
        val exe = File(context.applicationInfo.nativeLibraryDir, "libmihomo.so")
        if (!exe.exists()) return -1
        val dir = File(context.cacheDir, "probe-" + UUID.randomUUID()).apply { mkdirs() }
        var p: Process? = null
        return try {
            var useLocalGeo = false
            val geoip = File(geoDir, "geoip.dat")
            val geosite = File(geoDir, "geosite.dat")
            if (geoip.exists() && geosite.exists()) {
                runCatching {
                    android.system.Os.symlink(geoip.absolutePath, File(dir, "geoip.dat").absolutePath)
                    android.system.Os.symlink(geosite.absolutePath, File(dir, "geosite.dat").absolutePath)
                    useLocalGeo = true
                }
            }
            val mixed = ProbeSupport.freePort()
            val ctl = ProbeSupport.freePort()
            val config = File(dir, "config.yaml")
            config.writeText(prepareConfig(rawYaml, mixed, ctl, UUID.randomUUID().toString(), useLocalGeo))
            p = ProcessBuilder(exe.absolutePath, "-d", dir.absolutePath, "-f", config.absolutePath)
                .redirectErrorStream(true).start()
            ProbeSupport.drain(p)
            if (!ProbeSupport.waitForPort(p, mixed, 20_000)) -1L else ProbeSupport.delayViaSocks(mixed, url)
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
