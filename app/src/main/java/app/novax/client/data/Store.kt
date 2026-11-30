package app.novax.client.data

import android.content.Context
import android.content.SharedPreferences
import app.novax.client.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

object Store {
    private lateinit var sp: SharedPreferences

    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    val subs = MutableStateFlow<List<Subscription>>(emptyList())
    val selectedId = MutableStateFlow<String?>(null)
    val settings = MutableStateFlow(AppSettings())
    val pings = MutableStateFlow<Map<String, Long>>(emptyMap())

    val vpn = MutableStateFlow<VpnState>(VpnState.Disconnected)
    val speed = MutableStateFlow(0L to 0L)       // up, down  (bytes/s)
    val connectedSince = MutableStateFlow(0L)

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("novax", Context.MODE_PRIVATE)
        profiles.value = loadProfiles()
        subs.value = loadSubs()
        selectedId.value = sp.getString("selected", null)
        settings.value = loadSettings()
    }

    // ---------- selection ----------
    fun selectedProfile(): Profile? =
        profiles.value.firstOrNull { it.id == selectedId.value } ?: profiles.value.firstOrNull()

    fun select(id: String) { selectedId.value = id; sp.edit().putString("selected", id).apply() }

    // ---------- profiles ----------
    fun addProfiles(list: List<Profile>): Int {
        val existing = profiles.value.map { it.link }.toSet()
        val fresh = list.filter { it.link !in existing }
        if (fresh.isNotEmpty()) {
            profiles.value = profiles.value + fresh
            if (selectedId.value == null) select(fresh.first().id)
            saveProfiles()
        }
        return fresh.size
    }

    fun importText(text: String, subId: String? = null): Int =
        addProfiles(LinkParser.parseAny(text).map { it.copy(subId = subId) })

    fun deleteProfile(id: String) {
        profiles.value = profiles.value.filter { it.id != id }
        if (selectedId.value == id) selectedId.value = profiles.value.firstOrNull()?.id
        sp.edit().putString("selected", selectedId.value).apply()
        saveProfiles()
    }

    // ---------- subscriptions ----------
    fun addSub(name: String, url: String): Subscription {
        val u = url.trim()
        val s = Subscription(UUID.randomUUID().toString(), name.ifBlank { runCatching { URL(u).host }.getOrDefault(u) }, u)
        subs.value = subs.value + s
        saveSubs()
        return s
    }

    fun deleteSub(id: String) {
        subs.value = subs.value.filter { it.id != id }
        profiles.value = profiles.value.filter { it.subId != id }
        if (profiles.value.none { it.id == selectedId.value }) selectedId.value = profiles.value.firstOrNull()?.id
        saveSubs(); saveProfiles()
    }

    suspend fun refreshSub(sub: Subscription): Int = withContext(Dispatchers.IO) {
        val body = fetch(sub.url)
        val parsed = LinkParser.parseAny(body).map { it.copy(subId = sub.id) }
        if (parsed.isEmpty()) return@withContext 0
        val oldLink = selectedProfile()?.link
        profiles.value = profiles.value.filter { it.subId != sub.id } + parsed
        val keep = profiles.value.firstOrNull { it.link == oldLink } ?: profiles.value.firstOrNull()
        selectedId.value = keep?.id
        saveProfiles()
        parsed.size
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "NovaX/1.0 (v2rayNG compatible)")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    // ---------- latency (TCP connect) ----------
    suspend fun pingAll() = coroutineScope {
        val sem = Semaphore(8)
        val clean = settings.value.cleanIp.trim()
        profiles.value.map { p ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val host = if (clean.isNotEmpty() && p.type != "json") clean else p.address
                    val ms = tcpPing(host, p.port)
                    pings.update { it + (p.id to ms) }
                }
            }
        }.awaitAll()
    }

    private fun tcpPing(host: String, port: Int): Long {
        if (host.isBlank() || port <= 0) return -1
        return try {
            val t0 = System.nanoTime()
            Socket().use { it.connect(InetSocketAddress(host, port), 3000) }
            (System.nanoTime() - t0) / 1_000_000
        } catch (e: Exception) { -1 }
    }

    // ---------- settings ----------
    fun updateSettings(f: (AppSettings) -> AppSettings) {
        settings.value = f(settings.value)
        sp.edit().putString("settings", settings.value.toJson().toString()).apply()
    }

    // ---------- persistence ----------
    private fun saveProfiles() {
        val a = JSONArray()
        profiles.value.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("link", it.link).put("type", it.type)
                .put("address", it.address).put("port", it.port).put("subId", it.subId ?: JSONObject.NULL))
        }
        sp.edit().putString("profiles", a.toString()).apply()
    }

    private fun loadProfiles(): List<Profile> = try {
        val a = JSONArray(sp.getString("profiles", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Profile(o.getString("id"), o.getString("name"), o.getString("link"), o.getString("type"),
                o.optString("address"), o.optInt("port"), if (o.isNull("subId")) null else o.optString("subId"))
        }
    } catch (e: Exception) { emptyList() }

    private fun saveSubs() {
        val a = JSONArray()
        subs.value.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        sp.edit().putString("subs", a.toString()).apply()
    }

    private fun loadSubs(): List<Subscription> = try {
        val a = JSONArray(sp.getString("subs", "[]"))
        (0 until a.length()).map { val o = a.getJSONObject(it); Subscription(o.getString("id"), o.getString("name"), o.getString("url")) }
    } catch (e: Exception) { emptyList() }

    private fun AppSettings.toJson() = JSONObject()
        .put("fragment", fragment).put("fragPackets", fragPackets).put("fragLength", fragLength).put("fragInterval", fragInterval)
        .put("cleanIp", cleanIp).put("sniOverride", sniOverride).put("fingerprint", fingerprint).put("allowInsecure", allowInsecure)
        .put("mtu", mtu).put("ipv6", ipv6).put("mux", mux).put("remoteDns", remoteDns)
        .put("bypassLan", bypassLan).put("bypassIran", bypassIran).put("perAppMode", perAppMode)
        .put("apps", JSONArray(apps.toList()))

    private fun loadSettings(): AppSettings {
        val j = try { JSONObject(sp.getString("settings", "{}")!!) } catch (e: Exception) { JSONObject() }
        val d = AppSettings()
        return AppSettings(
            fragment = j.optBoolean("fragment", d.fragment),
            fragPackets = j.optString("fragPackets", d.fragPackets),
            fragLength = j.optString("fragLength", d.fragLength),
            fragInterval = j.optString("fragInterval", d.fragInterval),
            cleanIp = j.optString("cleanIp", d.cleanIp),
            sniOverride = j.optString("sniOverride", d.sniOverride),
            fingerprint = j.optString("fingerprint", d.fingerprint),
            allowInsecure = j.optBoolean("allowInsecure", d.allowInsecure),
            mtu = j.optInt("mtu", d.mtu),
            ipv6 = j.optBoolean("ipv6", d.ipv6),
            mux = j.optBoolean("mux", d.mux),
            remoteDns = j.optString("remoteDns", d.remoteDns),
            bypassLan = j.optBoolean("bypassLan", d.bypassLan),
            bypassIran = j.optBoolean("bypassIran", d.bypassIran),
            perAppMode = j.optInt("perAppMode", d.perAppMode),
            apps = j.optJSONArray("apps")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet(),
        )
    }
}
