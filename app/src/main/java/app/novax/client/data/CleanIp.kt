package app.novax.client.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random

/** Finds Cloudflare IPs that actually answer from the user's network (free "clean IP" scanner). */
object CleanIp {
    // (base address, number of /24 blocks to sample from) inside well-known Cloudflare ranges.
    private val RANGES = listOf(
        intArrayOf(104, 16, 32), intArrayOf(104, 17, 32), intArrayOf(104, 18, 32), intArrayOf(104, 19, 16),
        intArrayOf(104, 20, 16), intArrayOf(104, 21, 16), intArrayOf(172, 64, 32), intArrayOf(172, 67, 8),
        intArrayOf(188, 114, 16), intArrayOf(162, 159, 64), intArrayOf(141, 101, 64),
    )

    private fun randomIp(): String {
        val r = RANGES.random()
        return "${r[0]}.${r[1] + Random.nextInt(r[2].coerceAtMost(8))}.${Random.nextInt(256)}.${Random.nextInt(1, 255)}"
    }

    private fun probe(ip: String): Long = try {
        val t0 = System.nanoTime()
        val c = URL("http://$ip/cdn-cgi/trace").openConnection() as HttpURLConnection
        c.connectTimeout = 1_800; c.readTimeout = 1_800; c.instanceFollowRedirects = false
        val ok = c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }.contains("colo=")
        if (ok) (System.nanoTime() - t0) / 1_000_000 else -1
    } catch (_: Exception) { -1 }

    suspend fun scan(samples: Int = 160, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Pair<String, Long>> =
        withContext(Dispatchers.IO) {
            val ips = generateSequence { randomIp() }.distinct().take(samples).toList()
            val sem = Semaphore(32)
            var done = 0
            val res = coroutineScope {
                ips.map { ip ->
                    async {
                        sem.withPermit {
                            ensureActive()
                            val ms = probe(ip)
                            synchronized(this@CleanIp) { done++; onProgress(done, ips.size) }
                            if (ms > 0) ip to ms else null
                        }
                    }
                }.awaitAll()
            }
            res.filterNotNull().sortedBy { it.second }.take(8)
        }
}
