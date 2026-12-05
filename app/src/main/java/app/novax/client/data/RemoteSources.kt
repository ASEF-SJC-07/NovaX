package app.novax.client.data

import android.content.Context
import app.novax.client.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Free-source lists that can change WITHOUT an app update:
 *  - remote: free-sources.json in the project's GitHub repo (cached on the device)
 *  - local: channels the user added by hand in the Free tab
 *  - built-in: the defaults compiled into the app
 */
object RemoteSources {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("novax_remote", Context.MODE_PRIVATE)

    val hasRemote: Boolean get() = BuildConfig.REMOTE_SOURCES_URL.isNotBlank()

    suspend fun refresh(c: Context): Boolean = withContext(Dispatchers.IO) {
        if (!hasRemote) return@withContext false
        runCatching {
            val con = URL(BuildConfig.REMOTE_SOURCES_URL).openConnection() as HttpURLConnection
            con.connectTimeout = 10_000
            con.readTimeout = 15_000
            try {
                val body = con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                JSONObject(body)
                prefs(c).edit().putString("json", body).apply()
                true
            } finally { con.disconnect() }
        }.getOrDefault(false)
    }

    private fun json(c: Context): JSONObject? =
        runCatching { JSONObject(prefs(c).getString("json", "")!!) }.getOrNull()

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }

    fun listSources(c: Context): List<String> =
        (FreeConfigs.SOURCES + strings(json(c)?.optJSONArray("sources"))).distinct()

    fun subscriptions(c: Context): List<Pair<String, String>> {
        val extra = json(c)?.optJSONArray("subscriptions")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                o.optString("name", url) to url
            }
        }.orEmpty()
        return (FreeConfigs.FREE_SUBS + extra).distinctBy { it.second }
    }

}
