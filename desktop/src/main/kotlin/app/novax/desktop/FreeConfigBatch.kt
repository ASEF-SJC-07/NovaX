package app.novax.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URL
import java.net.HttpURLConnection
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

internal object FreeConfigBatch {
    val freeSubs = listOf(
        "ترکیبی ایران (Telegram Collector)" to "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/mix",
        "ایران • میلاد طحانیان" to "https://raw.githubusercontent.com/miladtahanian/Config-Collector/main/mixed_iran.txt",
        "ایران • IranianConfigCollectors" to "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/all.txt",
        "جهانی • MatinGhanbari" to "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
        "جهانی • mahdibland" to "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge.txt",
        "جهانی • ALIILAPRO" to "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/sub.txt",
        "جهانی • barry-far" to "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "تأییدشده • 0xRadikal" to "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/verified/configs.txt",
    )
    val listSources: List<String> get() = sources

    /** free-sources.json from the repo (same file the Android app reads); empty map when offline. */
    private fun remoteJson(): Map<*, *> = runCatching {
        val base = javaClass.getResourceAsStream("/remote.txt")?.readBytes()?.toString(Charsets.UTF_8)?.trim().orEmpty()
        if (!base.startsWith("http")) return@runCatching emptyMap<Any, Any>()
        val c = java.net.URL(base).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 10_000
        org.yaml.snakeyaml.Yaml().load<Any>(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) as? Map<*, *> ?: emptyMap<Any, Any>()
    }.getOrDefault(emptyMap<Any, Any>())

    /** Built-in list sources + "sources" from free-sources.json. */
    fun listSourcesNow(): List<String> =
        (sources + ((remoteJson()["sources"] as? List<*>).orEmpty().map { it.toString() }.filter { it.startsWith("http") })).distinct()

    /** Built-in subscriptions + "subscriptions" ([{name,url}]) from free-sources.json. */
    fun subsNow(): List<Pair<String, String>> {
        val extra = (remoteJson()["subscriptions"] as? List<*>).orEmpty().mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            val url = m["url"]?.toString()?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            (m["name"]?.toString() ?: url) to url
        }
        return (freeSubs + extra).distinctBy { it.second }
    }

    private val sources = listOf(
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/normal/mix",
        "https://raw.githubusercontent.com/yebekhe/TelegramV2rayCollector/main/sub/base64/mix",
        "https://raw.githubusercontent.com/IranianConfigCollectors/ConfigCollectors/main/configs/all.txt",
        "https://raw.githubusercontent.com/MahsaNetConfigTopic/config/main/xray_final.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/All_Configs_Sub.txt",
        "https://raw.githubusercontent.com/Pawdroid/Free-servers/main/sub"
    )
    private val supported = setOf("vless", "vmess", "trojan", "ss")
    private const val MAX_SOURCE_BYTES = 5_000_000
    private const val MAX_CANDIDATES = 240

    private fun download(url: String): String = downloadOnce(url)

    private fun downloadOnce(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 12_000
        connection.setRequestProperty("User-Agent", "NovaX/1.0")
        connection.instanceFollowRedirects = true
        return connection.inputStream.use { input ->
            val output = StringBuilder()
            val buffer = ByteArray(16_384)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_SOURCE_BYTES) { "Source is too large" }
                output.append(String(buffer, 0, count, Charsets.UTF_8))
            }
            output.toString()
        }
    }

    private fun decodeSubscription(body: String): String {
        val value = body.trim().removePrefix("\uFEFF")
        if (value.contains("://")) return value
        val compact = value.filterNot(Char::isWhitespace)
        return runCatching { String(Base64.getDecoder().decode(compact), Charsets.UTF_8) }
            .recoverCatching { String(Base64.getUrlDecoder().decode(compact), Charsets.UTF_8) }
            .getOrDefault(value)
    }

    private fun endpoint(link: String): Pair<String, Int>? {
        return runCatching {
        val scheme = link.substringBefore("://").lowercase()
        if (scheme !in supported) return null
        if (scheme == "vmess") {
            val payload = link.substringAfter("://").substringBefore('#')
            val decoded = String(Base64.getMimeDecoder().decode(payload.filterNot(Char::isWhitespace)), Charsets.UTF_8)
            val map = org.yaml.snakeyaml.Yaml().load<Any>(decoded) as? Map<*, *> ?: return null
            val host = map["add"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
            val port = map["port"]?.toString()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return host to port
        }
        val uri = URI(link)
        var host = uri.host
        var port = uri.port
        if ((host.isNullOrBlank() || port !in 1..65535) && scheme == "ss") {
            val authority = link.substringAfter("://").substringBefore('#').substringBefore('?')
            val afterAt = authority.substringAfterLast('@', "")
            val target = afterAt.ifBlank { authority.substringBefore('/') }
            val hostPort = target.substringAfterLast('@')
            host = hostPort.substringBeforeLast(':').removeSurrounding("[", "]")
            port = hostPort.substringAfterLast(':', "").toIntOrNull() ?: -1
        }
        if (host.isNullOrBlank() || port !in 1..65535) null else host to port
        }.getOrNull()
    }

    private fun parse(body: String): List<Pair<String, Pair<String, Int>>> {
        val decoded = decodeSubscription(body)
        val links = decoded.lineSequence().map { it.trim() }
            .filter { it.substringBefore("://").lowercase() in supported && "://" in it }
            .distinct().toList()
        return links.mapNotNull { link -> endpoint(link)?.let { link to it } }
    }

    suspend fun run(
        onProgress: suspend (String) -> Unit,
        onHealthy: suspend (String) -> Unit,
        from: List<String> = sources,
    ) = withContext(Dispatchers.IO) {
        val sources = from
        val sourceDone = AtomicInteger(0)
        onProgress("آماده‌سازی دریافت از ${sources.size} منبع…")
        val sourceSemaphore = Semaphore(8)
        val lists = coroutineScope {
            sources.mapIndexed { index, source ->
                async {
                    sourceSemaphore.withPermit {
                        val parsed = runCatching { parse(runInterruptible { download(source) }) }.getOrDefault(emptyList())
                        coroutineContext.ensureActive()
                        val done = sourceDone.incrementAndGet()
                        onProgress("دریافت منابع: $done از ${sources.size} • ${parsed.size} کانفیگ از منبع ${index + 1}")
                        parsed
                    }
                }
            }.awaitAll()
        }
        // Round-robin across providers so the first large feed cannot crowd out every other source.
        val perSource = lists.map { list -> list.distinctBy { it.first }.shuffled() }
        val unique = LinkedHashMap<String, Pair<String, Int>>()
        var offset = 0
        while (unique.size < MAX_CANDIDATES && perSource.any { offset < it.size }) {
            perSource.forEach { list ->
                if (offset < list.size && unique.size < MAX_CANDIDATES) {
                    val item = list[offset]
                    unique.putIfAbsent(item.first, item.second)
                }
            }
            offset++
        }
        val candidates = unique.entries.toList()
        if (candidates.isEmpty()) {
            onProgress("کانفیگ قابل‌آزمایشی از منابع دریافت نشد.")
            return@withContext
        }
        val completed = AtomicInteger(0)
        val healthy = AtomicInteger(0)
        val total = candidates.size
        val semaphore = Semaphore(8)
        val runner = CoreRunner()
        onProgress("تعداد $total کانفیگ پیدا شد؛ آزمایش واقعی با هسته شروع شد.")
        coroutineScope {
            candidates.map { (link, _) ->
                async {
                    semaphore.withPermit {
                        var testConfig: File? = null
                        val latency = runCatching {
                            runInterruptible {
                                val port = ServerSocket(0).use { it.localPort }.coerceAtMost(65534)
                                testConfig = DesktopSubscriptionStore.materializeShare(link, port)
                                runner.probeXray(testConfig!!, port)
                            }
                        }.getOrDefault(-1L)
                        testConfig?.delete()
                        coroutineContext.ensureActive()
                        if (latency > 0) {
                            healthy.incrementAndGet()
                            onHealthy(link)
                        }
                        val done = completed.incrementAndGet()
                        onProgress(done.toString() + " از " + total + " آزمایش شد • " + healthy.get() + " کانفیگ با درخواست HTTPS پاسخ داد")
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun saveToLibrary(links: List<String>): Int = withContext(Dispatchers.IO) {
        if (links.isEmpty()) return@withContext 0
        val home = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
        val file = File(home, "free-configs.txt")
        val existing = if (file.isFile) file.readLines().toMutableSet() else mutableSetOf()
        val fresh = links.distinct().filter { existing.add(it) }
        if (fresh.isNotEmpty()) file.appendText(fresh.joinToString(separator = System.lineSeparator(), postfix = System.lineSeparator()))
        fresh.size
    }

    fun libraryPath(): String = File(System.getProperty("user.home"), ".novax/free-configs.txt").absolutePath
}
