package app.novax.desktop

import org.yaml.snakeyaml.Yaml
import java.net.HttpURLConnection
import java.net.URL

internal object Update {
    class Info(val tag: String, val url: String, val current: String)

    private fun res(name: String) = Update::class.java.getResourceAsStream("/$name")?.readBytes()?.toString(Charsets.UTF_8)?.trim().orEmpty()
    private fun nums(v: String) = Regex("\\d+").findAll(v.substringBefore('-')).map { it.value.toInt() }.toList()

    val currentVersion: String get() = res("version.txt").ifBlank { "dev" }

    /** Returns the newer release (if any) from the project's GitHub "latest release". */
    fun latest(): Info? = runCatching {
        val repo = Regex("raw.githubusercontent.com/([^/]+/[^/]+)/").find(res("remote.txt"))?.groupValues?.get(1) ?: return null
        val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 10_000
        @Suppress("UNCHECKED_CAST")
        val j = Yaml().load<Any>(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) as Map<String, Any?>
        val tag = j["tag_name"]?.toString().orEmpty()
        val a = nums(tag); val b = nums(currentVersion)
        val newer = b.isNotEmpty() && (a.zip(b).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: (a.size > b.size))
        if (newer) Info(tag, j["html_url"]?.toString().orEmpty(), currentVersion) else null
    }.getOrNull()
}
