package app.novax.client.data

import android.content.Context
import android.util.Base64
import app.novax.client.R
import app.novax.client.core.AppSettings
import app.novax.client.core.ConfigBuilder
import app.novax.client.core.CoreBridge
import app.novax.client.core.LinkParser
import app.novax.client.core.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * Collects publicly shared V2Ray-style configs from several community lists, tests every candidate
 * and keeps the fastest working ones.
 *
 * These lists are run by strangers: a free server's operator can see or tamper with any traffic that
 * is not end-to-end encrypted. The UI says so before the first run. Sources that are offline are
 * skipped; edit [SOURCES] to add or remove lists.
 */
object FreeConfigs {
    /** Marker URL of the built-in "free configs" subscription group. */
    const val SUB_URL = "novax://free"
    const val SUB_NAME = "کانفیگ رایگان"

    val SOURCES = listOf(
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
        "https://raw.githubusercontent.com/ebrasha/free-v2ray-public-list/main/V2Ray-Config-By-EbraSha.txt",
        "https://raw.githubusercontent.com/Danialsamadi/v2go/main/AllConfigsSub.txt",
        "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge_base64.txt",
        "https://raw.githubusercontent.com/Pawdroid/Free-servers/main/sub",
        "https://raw.githubusercontent.com/ermaozi/get_subscribe/main/subscribe/v2ray.txt",
    )

    private val NATIVE_TYPES = setOf("vless", "vmess", "trojan", "ss")
    private const val MAX_BYTES_PER_SOURCE = 6_000_000
    private const val PER_SOURCE = 120        // candidates taken from each list, so no single list dominates
    private const val MAX_CANDIDATES = 480
    private const val TARGET_WORKING = 40     // stop testing once this many work, and keep at most this many
    private const val TEST_BUDGET_MS = 90_000L
    private const val MAX_LATENCY_MS = 4_000L

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "NovaX/1.0")
        return c.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_BYTES_PER_SOURCE) break   // a truncated last line is simply ignored
                out.write(buf, 0, n)
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }
    }

    /** Plain link lists and Base64-wrapped lists. Parsed line by line: these files can be megabytes. */
    private fun parse(body: String): List<Profile> {
        var text = body.trim().removePrefix("\uFEFF")
        if (!text.contains("://")) {
            text = runCatching { String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
                ?: runCatching { String(Base64.decode(text, Base64.URL_SAFE), Charsets.UTF_8) }.getOrNull()
                ?: return emptyList()
        }
        return text.lineSequence().mapNotNull { LinkParser.parseLine(it) }.toList()
    }

    private fun tcpPing(host: String, port: Int): Long = try {
        val t0 = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(host, port), 3000) }
        (System.nanoTime() - t0) / 1_000_000
    } catch (_: Exception) { -1 }

    /** Returns the working configs with their latency in ms, fastest first. Empty if nothing worked. */
    suspend fun fetchAndTest(ctx: Context, st: AppSettings, onProgress: (String) -> Unit): List<Pair<Profile, Long>> =
        withContext(Dispatchers.IO) {
            onProgress(ctx.getString(R.string.free_fetching, SOURCES.size))
            val lists = coroutineScope {
                SOURCES.map { url -> async { runCatching { parse(download(url)) }.getOrDefault(emptyList()) } }.awaitAll()
            }
            val seen = HashSet<String>()
            val candidates = ArrayList<Profile>()
            for (list in lists) {
                candidates += list.shuffled()
                    .filter { it.type in NATIVE_TYPES && it.address.isNotBlank() && it.port in 1..65535 && seen.add(it.link) }
                    .take(PER_SOURCE)
            }
            candidates.shuffle()
            val tests = candidates.take(MAX_CANDIDATES)
            if (tests.isEmpty()) return@withContext emptyList()

            // Real delay through the core when available; otherwise only a TCP connect to the server.
            val real = runCatching { CoreBridge.init(ctx); CoreBridge.hasRealDelay() }.getOrDefault(false)
            val dir = CoreBridge.assetsDir(ctx)
            val url = st.pingUrl.ifBlank { "https://www.gstatic.com/generate_204" }
            val sem = Semaphore(if (real) 8 else 32)
            val deadline = System.currentTimeMillis() + TEST_BUDGET_MS
            val working = ArrayList<Pair<Profile, Long>>()
            var tested = 0

            for (batch in tests.chunked(if (real) 24 else 96)) {
                val results = coroutineScope {
                    batch.map { p ->
                        async {
                            sem.withPermit {
                                val ms = if (real) runCatching {
                                    CoreBridge.measureDelay(ConfigBuilder.build(p, st, dir, forTest = true), url)
                                }.getOrDefault(-1L) else tcpPing(p.address, p.port)
                                p to ms
                            }
                        }
                    }.awaitAll()
                }
                tested += batch.size
                working += results.filter { it.second in 1..MAX_LATENCY_MS }
                onProgress(ctx.getString(R.string.free_testing, tested, tests.size, working.size))
                if (working.size >= TARGET_WORKING || System.currentTimeMillis() > deadline) break
            }
            working.sortedBy { it.second }.take(TARGET_WORKING)
        }
}
