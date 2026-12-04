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
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.HttpURLConnection
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

internal object FreeConfigBatch {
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
    private const val MAX_CANDIDATES = 300
    private const val TIMEOUT_MS = 2_500

    private fun download(url: String): String {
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
            val decoded = String(Base64.getDecoder().decode(payload), Charsets.UTF_8)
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
        onHealthy: suspend (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val sourceDone = AtomicInteger(0)
        onProgress("آماده‌سازی دریافت از ${sources.size} منبع…")
        val lists = coroutineScope {
            sources.mapIndexed { index, source ->
                async {
                    val parsed = runCatching { parse(runInterruptible { download(source) }) }.getOrDefault(emptyList())
                    coroutineContext.ensureActive()
                    val done = sourceDone.incrementAndGet()
                    onProgress("دریافت منابع: $done از ${sources.size} • ${parsed.size} کانفیگ از منبع ${index + 1}")
                    parsed
                }
            }.awaitAll()
        }
        val unique = LinkedHashMap<String, Pair<String, Int>>()
        lists.flatten().forEach { (link, endpoint) -> unique.putIfAbsent(link, endpoint) }
        val candidates = unique.entries.take(MAX_CANDIDATES)
        if (candidates.isEmpty()) {
            onProgress("کانفیگ قابل‌آزمایشی از منابع دریافت نشد.")
            return@withContext
        }
        val completed = AtomicInteger(0)
        val healthy = AtomicInteger(0)
        val total = candidates.size
        val semaphore = Semaphore(24)
        onProgress("تعداد $total کانفیگ پیدا شد؛ آزمایش اتصال TCP شروع شد.")
        coroutineScope {
            candidates.map { (link, endpoint) ->
                async {
                    semaphore.withPermit {
                        val started = System.nanoTime()
                        val latency = runCatching {
                            runInterruptible {
                                Socket().use { it.connect(InetSocketAddress(endpoint.first, endpoint.second), TIMEOUT_MS) }
                                (System.nanoTime() - started) / 1_000_000
                            }
                        }.getOrDefault(-1L)
                        coroutineContext.ensureActive()
                        if (latency in 1..TIMEOUT_MS.toLong()) {
                            healthy.incrementAndGet()
                            onHealthy(link)
                        }
                        val done = completed.incrementAndGet()
                        onProgress("$done از $total بررسی شد • ${healthy.get()} اتصال TCP پاسخ‌گو")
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
