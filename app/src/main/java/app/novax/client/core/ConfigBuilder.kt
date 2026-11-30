package app.novax.client.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object ConfigBuilder {

    private fun arr(vararg s: String) = JSONArray(s.toList())
    private fun isIp(h: String) = h.contains(':') || Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)

    private fun rule(outbound: String, block: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("type", "field").put("outboundTag", outbound).apply(block)

    fun build(p: Profile, s: AppSettings, assetsDir: File): String {
        val hasGeoIp = File(assetsDir, "geoip.dat").exists()
        val hasGeoSite = File(assetsDir, "geosite.dat").exists()

        val outbounds = JSONArray()
        var proxyTag = "proxy"
        val resolveHost: String?

        if (p.type == "json") {
            val src = JSONObject(p.link)
            val ob = src.optJSONArray("outbounds") ?: throw IllegalArgumentException("Config has no outbounds")
            for (i in 0 until ob.length()) outbounds.put(ob.getJSONObject(i))
            proxyTag = outbounds.getJSONObject(0).optString("tag", "proxy").ifBlank { "proxy" }
            resolveHost = p.address.ifBlank { null }
        } else {
            val spec = LinkParser.toSpec(p.link) ?: throw IllegalArgumentException("Unsupported link")
            outbounds.put(proxyOutbound(spec, s))
            if (s.fragment && spec.security == "tls") outbounds.put(fragmentOutbound(s))
            resolveHost = if (s.cleanIp.isNotBlank()) s.cleanIp.trim() else spec.address
        }

        val tags = (0 until outbounds.length()).map { outbounds.getJSONObject(it).optString("tag") }.toSet()
        if ("direct" !in tags) outbounds.put(JSONObject().put("tag", "direct").put("protocol", "freedom").put("settings", JSONObject()))
        if ("block" !in tags) outbounds.put(JSONObject().put("tag", "block").put("protocol", "blackhole").put("settings", JSONObject()))
        if ("dns-out" !in tags) outbounds.put(JSONObject().put("tag", "dns-out").put("protocol", "dns"))

        // ---- DNS ----
        val dnsServers = JSONArray()
        if (resolveHost != null && !isIp(resolveHost)) {
            dnsServers.put(JSONObject().put("address", "localhost").put("domains", arr("full:$resolveHost")))
        }
        if (s.bypassIran) {
            val d = JSONArray().put("regexp:.*\\.ir$")
            if (hasGeoSite) d.put("geosite:category-ir")
            dnsServers.put(JSONObject().put("address", "178.22.122.100").put("domains", d).put("skipFallback", true))
        }
        dnsServers.put(s.remoteDns.ifBlank { "https://1.1.1.1/dns-query" })
        dnsServers.put("1.1.1.1")
        val dns = JSONObject().put("servers", dnsServers).put("queryStrategy", if (s.ipv6) "UseIP" else "UseIPv4")

        // ---- Routing ----
        val rules = JSONArray()
        rules.put(rule("dns-out") { put("inboundTag", arr("tun-in")); put("port", "53") })
        if (s.bypassLan) {
            rules.put(rule("direct") {
                put("ip", arr("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "127.0.0.0/8", "fc00::/7", "fe80::/10"))
            })
        }
        if (s.bypassIran) {
            val d = JSONArray().put("regexp:.*\\.ir$")
            if (hasGeoSite) d.put("geosite:category-ir")
            rules.put(rule("direct") { put("domain", d) })
            if (hasGeoIp) rules.put(rule("direct") { put("ip", arr("geoip:ir")) })
        }
        rules.put(rule(proxyTag) { put("network", "tcp,udp") })
        val routing = JSONObject()
            .put("domainStrategy", if (s.bypassIran) "IPIfNonMatch" else "AsIs")
            .put("rules", rules)

        // ---- Inbound: Xray native TUN, fd handed over by the VpnService ----
        val tun = JSONObject()
            .put("tag", "tun-in")
            .put("protocol", "tun")
            .put("settings", JSONObject().put("name", "xray0").put("MTU", s.mtu).put("userLevel", 8))
            .put("sniffing", JSONObject().put("enabled", true).put("destOverride", arr("http", "tls", "quic")).put("routeOnly", true))

        return JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put("dns", dns)
            .put("inbounds", JSONArray().put(tun))
            .put("outbounds", outbounds)
            .put("routing", routing)
            .toString()
    }

    private fun fragmentOutbound(s: AppSettings) = JSONObject()
        .put("tag", "fragment").put("protocol", "freedom")
        .put("settings", JSONObject().put("fragment", JSONObject()
            .put("packets", s.fragPackets.ifBlank { "tlshello" })
            .put("length", s.fragLength.ifBlank { "10-20" })
            .put("interval", s.fragInterval.ifBlank { "10-20" })))

    private fun proxyOutbound(sp: Spec, s: AppSettings): JSONObject {
        val addr = if (s.cleanIp.isNotBlank()) s.cleanIp.trim() else sp.address
        val settings = JSONObject()
        when (sp.type) {
            "vless" -> settings.put("vnext", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port)
                .put("users", JSONArray().put(JSONObject()
                    .put("id", sp.id).put("encryption", sp.enc.ifBlank { "none" }).put("level", 8)
                    .apply { if (sp.flow.isNotBlank()) put("flow", sp.flow) }))))
            "vmess" -> settings.put("vnext", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port)
                .put("users", JSONArray().put(JSONObject()
                    .put("id", sp.id).put("alterId", sp.alterId).put("security", sp.vmessSecurity).put("level", 8)))))
            "trojan" -> settings.put("servers", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port).put("password", sp.id).put("level", 8)))
            "ss" -> settings.put("servers", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port).put("method", sp.method).put("password", sp.id).put("level", 8)))
        }
        val ob = JSONObject()
            .put("tag", "proxy")
            .put("protocol", if (sp.type == "ss") "shadowsocks" else sp.type)
            .put("settings", settings)
        if (sp.type != "ss") ob.put("streamSettings", stream(sp, s))
        if (s.mux && sp.flow.isBlank() && sp.type != "ss" && sp.network in listOf("tcp", "ws", "httpupgrade")) {
            ob.put("mux", JSONObject().put("enabled", true).put("concurrency", 8))
        }
        return ob
    }

    private fun stream(sp: Spec, s: AppSettings): JSONObject {
        val st = JSONObject().put("network", sp.network)
        val host = sp.host.ifBlank { sp.address }
        val path = sp.path.ifBlank { "/" }
        when (sp.network) {
            "ws" -> st.put("wsSettings", JSONObject().put("path", path).put("headers", JSONObject().put("Host", host)))
            "grpc" -> st.put("grpcSettings", JSONObject().put("serviceName", sp.path).put("multiMode", sp.mode == "multi"))
            "httpupgrade" -> st.put("httpupgradeSettings", JSONObject().put("path", path).put("host", host))
            "xhttp" -> st.put("xhttpSettings", JSONObject().put("path", path).put("host", host).put("mode", sp.mode.ifBlank { "auto" }))
        }
        val sni = s.sniOverride.ifBlank { sp.sni.ifBlank { sp.host.ifBlank { sp.address } } }
        val fp = sp.fp.ifBlank { s.fingerprint.ifBlank { "chrome" } }
        when (sp.security) {
            "tls" -> {
                val tls = JSONObject().put("serverName", sni).put("fingerprint", fp)
                    .put("allowInsecure", sp.allowInsecure || s.allowInsecure)
                if (sp.alpn.isNotBlank()) tls.put("alpn", JSONArray(sp.alpn.split(",").map { it.trim() }))
                st.put("security", "tls").put("tlsSettings", tls)
                if (s.fragment) st.put("sockopt", JSONObject().put("dialerProxy", "fragment"))
            }
            "reality" -> st.put("security", "reality").put("realitySettings", JSONObject()
                .put("serverName", sni).put("fingerprint", fp)
                .put("publicKey", sp.pbk).put("shortId", sp.sid).put("spiderX", sp.spx))
            else -> st.put("security", "none")
        }
        return st
    }
}
