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
    private lateinit var appCtx: Context

    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    val subs = MutableStateFlow<List<Subscription>>(emptyList())
    /** Live progress text of the free-configs run (testing 120 / 480 ...). */
    val freeStatus = MutableStateFlow("")
    val expandedSubs = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val selectedId = MutableStateFlow<String?>(null)
    val settings = MutableStateFlow(AppSettings())
    val pings = MutableStateFlow<Map<String, Long>>(emptyMap())
    val pingQuality = MutableStateFlow<Map<String, PingQuality>>(emptyMap())

    val vpn = MutableStateFlow<VpnState>(VpnState.Disconnected)
    val speed = MutableStateFlow(0L to 0L)       // up, down  (bytes/s)
    val connectedSince = MutableStateFlow(0L)
    val total = MutableStateFlow(0L to 0L)       // up, down  (bytes since connect)
    val outboundTraffic = MutableStateFlow<Map<String, Pair<Long, Long>>>(emptyMap()) // cumulative Xray bytes by outbound tag

    /** Lower is better; untested after tested, failed last. */
    private fun pingKey(ms: Long?): Long = when { ms == null -> Long.MAX_VALUE - 1; ms < 0 -> Long.MAX_VALUE; else -> ms }

    fun sortedProfiles(list: List<Profile>, p: Map<String, Long>, byPing: Boolean): List<Profile> =
        if (!byPing || p.isEmpty()) list else list.sortedBy { pingKey(p[it.id]) }

    fun bestProfile(): Profile? = profiles.value
        .filter { (pingQuality.value[it.id]?.latencyMs ?: pings.value[it.id] ?: -1) > 0 }
        .minByOrNull { pingQuality.value[it.id]?.score ?: (pings.value[it.id] ?: Long.MAX_VALUE).toDouble() }

    fun radarRanking(limit: Int = 3): List<Pair<Profile, PingQuality>> =
        profiles.value.mapNotNull { profile ->
            pingQuality.value[profile.id]?.takeIf { it.latencyMs > 0 }?.let { profile to it }
        }.sortedBy { it.second.score }.take(limit)

    fun findProfile(id: String?): Profile? = profiles.value.firstOrNull { it.id == id }

    fun renameProfile(id: String, name: String) {
        profiles.value = profiles.value.map { if (it.id == id) it.copy(name = name) else it }
        saveProfiles()
    }

    fun duplicateProfile(id: String) {
        val p = findProfile(id) ?: return
        profiles.value = profiles.value + p.copy(id = UUID.randomUUID().toString(), name = p.name + " (2)", subId = null)
        saveProfiles()
    }

    fun deleteFailed(): Int {
        val bad = profiles.value.filter { (pings.value[it.id] ?: 0) < 0 }.map { it.id }.toSet()
        if (bad.isEmpty()) return 0
        profiles.value = profiles.value.filter { it.id !in bad }
        if (profiles.value.none { it.id == selectedId.value }) select(profiles.value.firstOrNull()?.id ?: "")
        saveProfiles()
        return bad.size
    }

    fun exportAll(): String = profiles.value.filter { it.type !in setOf("json", "clash", "singbox") }.joinToString("\n") { it.link }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        sp = ctx.getSharedPreferences("novax", Context.MODE_PRIVATE)
        profiles.value = loadProfiles()
        subs.value = loadSubs()
        expandedSubs.value = loadExpandedSubs()
        selectedId.value = sp.getString("selected", null)
        migrateFragmentDefault()
        settings.value = loadSettings()
    }

    /**
     * One-time settings migration: keep the Fragment TLS control available,
     * but start it disabled for existing installations as well as fresh ones.
     * Other saved settings are preserved.
     */
    private fun migrateFragmentDefault() {
        val migrationKey = "migration_fragment_default_off_v1"
        if (sp.getBoolean(migrationKey, false)) return

        val json = try {
            JSONObject(sp.getString("settings", "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        json.put("fragment", false)
        sp.edit()
            .putString("settings", json.toString())
            .putBoolean(migrationKey, true)
            .apply()
    }

    // ---------- selection ----------
    fun selectedProfile(): Profile? =
        profiles.value.firstOrNull { it.id == selectedId.value } ?: profiles.value.firstOrNull()

    fun select(id: String) { selectedId.value = id; sp.edit().putString("selected", id).apply() }

    // ---------- profiles ----------
    fun addProfiles(list: List<Profile>): Int {
        // Keep the same node independently when it belongs to a different source.
        // Manual imports (subId=null) live in the single local "Config" group.
        val fresh = list.filter { candidate ->
            profiles.value.none { it.link == candidate.link && it.subId == candidate.subId }
        }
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

    fun setSubscriptionExpanded(id: String, expanded: Boolean) {
        expandedSubs.value = expandedSubs.value + (id to expanded)
        saveExpandedSubs()
    }

    fun deleteSub(id: String) {
        subs.value = subs.value.filter { it.id != id }
        expandedSubs.value = expandedSubs.value - id
        saveExpandedSubs()
        profiles.value = profiles.value.filter { it.subId != id }
        if (profiles.value.none { it.id == selectedId.value }) selectedId.value = profiles.value.firstOrNull()?.id
        saveSubs(); saveProfiles()
    }

    /** The built-in free configs group, created on first use. */
    private fun freeSub(): Subscription =
        subs.value.firstOrNull { it.url == FreeConfigs.SUB_URL }
            ?: Subscription(UUID.randomUUID().toString(), FreeConfigs.SUB_NAME, FreeConfigs.SUB_URL)
                .also { subs.value = subs.value + it; saveSubs() }

    /** Fetches free configs from several public lists, tests them and replaces the group's contents. */
    suspend fun refreshFree(): Int = withContext(Dispatchers.IO) {
        val sub = freeSub()
        val results = try {
            FreeConfigs.fetchAndTest(appCtx, settings.value) { freeStatus.value = it }
        } finally {
            freeStatus.value = ""
        }
        if (results.isEmpty()) return@withContext 0
        val parsed = results.map { it.first.copy(subId = sub.id) to it.second }
        val oldLink = selectedProfile()?.link
        profiles.value = profiles.value.filter { it.subId != sub.id } + parsed.map { it.first }
        pings.update { it + parsed.associate { (p, ms) -> p.id to ms } }
        val keep = profiles.value.firstOrNull { it.link == oldLink } ?: profiles.value.firstOrNull()
        selectedId.value = keep?.id
        saveProfiles()
        parsed.size
    }

    suspend fun refreshSub(sub: Subscription): Int = withContext(Dispatchers.IO) {
        if (sub.url == FreeConfigs.SUB_URL) return@withContext refreshFree()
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

    // ---------- latency ----------
    /**
     * One latency probe per server. A single result is shown immediately;
     * jitter is unavailable from one sample, so it is intentionally not estimated.
     */
    suspend fun pingAll() = coroutineScope {
        pings.value = emptyMap()
        pingQuality.value = emptyMap()
        val st = settings.value
        val coreReal = runCatching { CoreBridge.init(appCtx); CoreBridge.hasRealDelay() }.getOrDefault(false)
        val real = st.realPing && coreReal
        val sem = Semaphore(if (real) 6 else 12)
        // Mihomo / sing-box probes each start a short-lived process, so only a few run at once.
        val externalSem = Semaphore(3)
        val pingUrl = st.pingUrl.ifBlank { "https://www.gstatic.com/generate_204" }
        val clean = st.cleanIp.trim()
        val dir = CoreBridge.assetsDir(appCtx)
        profiles.value.map { p ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    // WireGuard is UDP: without the core's real-delay test there is nothing to measure.
                    if (p.type == "wireguard" && !coreReal) return@withPermit
                    val latency = when {
                        // Whole Mihomo / sing-box profiles: measured through a short-lived process.
                        p.type == "clash" -> externalSem.withPermit { MihomoBridge.probe(appCtx, p.link, dir, pingUrl) }
                        p.type == "singbox" -> externalSem.withPermit { SingBoxBridge.probe(appCtx, p.link, pingUrl) }
                        real || p.type == "wireguard" -> runCatching {
                            CoreBridge.measureDelay(ConfigBuilder.build(p, st, dir, forTest = true), pingUrl)
                        }.getOrDefault(-1L)
                        else -> {
                            val host = if (clean.isNotEmpty() && p.type != "json") clean else p.address
                            tcpPing(host, p.port)
                        }
                    }
                    val successful = latency > 0
                    val quality = PingQuality(
                        latencyMs = latency,
                        jitterMs = -1L,
                        packetLossPercent = if (successful) 0 else 100,
                        successfulSamples = if (successful) 1 else 0,
                    )
                    pings.update { it + (p.id to latency) }
                    pingQuality.update { it + (p.id to quality) }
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

    fun resetSettings() {
        val keep = settings.value
        settings.value = AppSettings(apps = keep.apps, perAppMode = keep.perAppMode, bridgeLink = keep.bridgeLink)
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

    private fun saveExpandedSubs() {
        val json = JSONObject()
        expandedSubs.value.forEach { (id, expanded) -> json.put(id, expanded) }
        sp.edit().putString("expanded_subscriptions", json.toString()).apply()
    }

    private fun loadExpandedSubs(): Map<String, Boolean> = try {
        val json = JSONObject(sp.getString("expanded_subscriptions", "{}") ?: "{}")
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                put(id, json.optBoolean(id, true))
            }
        }
    } catch (_: Exception) { emptyMap() }

    private fun AppSettings.toJson() = JSONObject()
        .put("fragment", fragment).put("fragPackets", fragPackets).put("fragLength", fragLength).put("fragInterval", fragInterval)
        .put("cleanIp", cleanIp).put("sniOverride", sniOverride).put("fingerprint", fingerprint).put("allowInsecure", allowInsecure)
        .put("mtu", mtu).put("ipv6", ipv6).put("mux", mux).put("remoteDns", remoteDns)
        .put("bypassLan", bypassLan).put("bypassIran", bypassIran).put("perAppMode", perAppMode)
        .put("apps", JSONArray(apps.toList()))
        .put("bridgeOn", bridgeOn).put("bridgeLink", bridgeLink).put("bridgeMode", bridgeMode).put("bridgeDns", bridgeDns)
        .put("bridgeUdp", bridgeUdp).put("bridgeFallback", bridgeFallback).put("bridgeDomains", bridgeDomains)
        .put("blockQuic", blockQuic).put("blockAds", blockAds).put("sniffing", sniffing).put("muxConcurrency", muxConcurrency)
        .put("logLevel", logLevel).put("sortByPing", sortByPing).put("autoBest", autoBest).put("realPing", realPing)
        .put("pingUrl", pingUrl).put("autoReconnect", autoReconnect).put("notifSpeed", notifSpeed)
        .put("domesticDns", domesticDns).put("directDomains", directDomains).put("blockDomains", blockDomains)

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
            bridgeOn = j.optBoolean("bridgeOn", d.bridgeOn),
            bridgeLink = j.optString("bridgeLink", d.bridgeLink),
            bridgeMode = j.optInt("bridgeMode", d.bridgeMode),
            bridgeDns = j.optBoolean("bridgeDns", d.bridgeDns),
            bridgeUdp = j.optBoolean("bridgeUdp", d.bridgeUdp),
            bridgeFallback = j.optBoolean("bridgeFallback", d.bridgeFallback),
            bridgeDomains = j.optString("bridgeDomains", d.bridgeDomains),
            blockQuic = j.optBoolean("blockQuic", d.blockQuic),
            blockAds = j.optBoolean("blockAds", d.blockAds),
            sniffing = j.optBoolean("sniffing", d.sniffing),
            muxConcurrency = j.optInt("muxConcurrency", d.muxConcurrency),
            logLevel = j.optString("logLevel", d.logLevel),
            sortByPing = j.optBoolean("sortByPing", d.sortByPing),
            autoBest = j.optBoolean("autoBest", d.autoBest),
            realPing = j.optBoolean("realPing", d.realPing),
            pingUrl = j.optString("pingUrl", d.pingUrl),
            autoReconnect = j.optBoolean("autoReconnect", d.autoReconnect),
            notifSpeed = j.optBoolean("notifSpeed", d.notifSpeed),
            domesticDns = j.optString("domesticDns", d.domesticDns),
            directDomains = j.optString("directDomains", d.directDomains),
            blockDomains = j.optString("blockDomains", d.blockDomains),
        )
    }
}
