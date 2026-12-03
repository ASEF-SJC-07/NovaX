package app.novax.client.core

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.UUID

object LinkParser {

    fun b64(s: String): String {
        var t = s.trim().filter { !it.isWhitespace() }.replace('-', '+').replace('_', '/')
        while (t.length % 4 != 0) t += "="
        return String(Base64.decode(t, Base64.DEFAULT), Charsets.UTF_8)
    }

    private fun dec(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (e: Exception) { s }
    private fun truthy(s: String?) = s == "1" || s.equals("true", true)

    /** Accepts: share links (one per line), base64 subscription body, Xray JSON (object or array). */
    fun parseAny(text: String): List<Profile> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        if (t.startsWith("{") || t.startsWith("[")) {
            parseJson(t).takeIf { it.isNotEmpty() }?.let { return it }
        }
        parseClashDocument(t)?.let { return it }
        val direct = t.lines().mapNotNull { parseLine(it) }
        if (direct.isNotEmpty()) return direct
        val decoded = runCatching { b64(t) }.getOrNull() ?: return emptyList()
        val d = decoded.trim()
        if (d.startsWith("{") || d.startsWith("[")) {
            parseJson(d).takeIf { it.isNotEmpty() }?.let { return it }
        }
        parseClashDocument(d)?.let { return it }
        return d.lines().mapNotNull { parseLine(it) }
    }

    /**
     * A Clash/Mihomo YAML becomes one server per node, so each can be seen, pinged and picked, and
     * runs on the Xray core directly (no second hop). The whole YAML is only kept as a native
     * Mihomo profile when that is the only way to keep something: provider-based documents, or
     * nodes of a protocol Xray cannot run (Hysteria2, TUIC, WireGuard, plugins, chained dialers).
     */
    private fun parseClashDocument(text: String): List<Profile>? {
        val full = parseClashProfile(text, allowProxyListOnly = true) ?: return null
        val root = runCatching { Yaml(SafeConstructor(LoaderOptions())).load<Any>(text) as? Map<*, *> }
            .getOrNull() ?: return null
        val total = (root["proxies"] as? List<*>)?.size ?: 0
        val hasProviders = !(root["proxy-providers"] as? Map<*, *>).isNullOrEmpty()
        val nodes = parseClashYaml(text)
        if (nodes.isEmpty()) return listOf(full)
        if (nodes.size >= total && !hasProviders) return nodes
        return nodes + full.copy(name = "Clash / Mihomo · کامل")
    }

    /** Preserve complete Clash documents so groups, rules, providers and DNS reach Mihomo unchanged. */
    private fun parseClashProfile(text: String, allowProxyListOnly: Boolean = false): Profile? = runCatching {
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        val root = yaml.load<Any>(text) as? Map<*, *> ?: return null
        val proxies = root["proxies"] as? List<*>
        val groups = root["proxy-groups"] as? List<*>
        val providers = root["proxy-providers"] as? Map<*, *>
        val hasInlineNodes = !proxies.isNullOrEmpty()
        val hasProviders = !providers.isNullOrEmpty()
        val hasRouting = !groups.isNullOrEmpty() || root["rules"] is List<*> || hasProviders
        // Keep complete Mihomo documents with groups/rules/providers intact. If a
        // plain proxy list contains protocols we cannot flatten, the caller may
        // explicitly retain the original YAML as a native Mihomo profile.
        if (!(hasInlineNodes || hasProviders) || (!hasRouting && !allowProxyListOnly)) return null
        Profile(
            id = UUID.randomUUID().toString(),
            name = root["name"]?.toString()?.takeIf { it.isNotBlank() } ?: "Clash / Mihomo",
            link = text,
            type = "clash",
            address = "Mihomo",
            port = 0,
        )
    }.getOrNull()

    /**
     * Imports Clash/Mihomo YAML proxy lists. Nodes are converted to share links so the
     * existing Xray core remains the single runtime. Only protocols/transports that can
     * be represented by this app's current Xray core are accepted.
     */
    private fun parseClashYaml(text: String): List<Profile> = runCatching {
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        val root = yaml.load<Any>(text) as? Map<*, *> ?: return emptyList()
        val nodes = root["proxies"] as? List<*> ?: return emptyList()
        nodes.mapNotNull { raw ->
            val node = raw as? Map<*, *> ?: return@mapNotNull null
            val name = node["name"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val link = clashNodeToLink(node, name) ?: return@mapNotNull null
            parseLine(link)?.copy(name = name)
        }
    }.getOrDefault(emptyList())

    private fun clashNodeToLink(n: Map<*, *>, name: String): String? {
        fun value(key: String) = n[key]?.toString().orEmpty()
        fun nested(key: String): Map<*, *> = n[key] as? Map<*, *> ?: emptyMap<Any, Any>()
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val type = value("type").lowercase()
        val server = value("server")
        val port = value("port").toIntOrNull() ?: return null
        if (server.isBlank() || port !in 1..65535) return null
        val fragment = enc(name)
        val uriHost = if (server.contains(':') && !server.startsWith("[")) "[$server]" else server
        // A node dialed through another proxy cannot be flattened without changing its meaning.
        if (n["dialer-proxy"] != null) return null
        val ws = nested("ws-opts")
        val xh = nested("xhttp-opts")
        val rawNetwork = value("network").ifBlank { "tcp" }.lowercase()
        val network = if (rawNetwork == "ws" && ws["v2ray-http-upgrade"]?.toString() == "true") "httpupgrade" else rawNetwork
        if (network !in setOf("tcp", "ws", "grpc", "httpupgrade", "xhttp")) return null
        val wsHeaders = ws["headers"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val grpc = nested("grpc-opts")
        val reality = nested("reality-opts")
        val tls = n["tls"]?.toString()?.toBooleanStrictOrNull() == true || type == "trojan"
        val security = if (reality.isNotEmpty()) "reality" else if (tls) "tls" else "none"
        val sni = value("servername").ifBlank { value("sni") }
        val host = wsHeaders["Host"]?.toString()
            ?: wsHeaders["host"]?.toString()
            ?: xh["host"]?.toString()
            ?: value("ws-headers")
        val path = when (network) {
            "grpc" -> grpc["grpc-service-name"]?.toString().orEmpty()
            "xhttp" -> xh["path"]?.toString().orEmpty()
            else -> ws["path"]?.toString().orEmpty()
        }
        val common = mutableListOf<String>()
        common += "type=$network"
        common += "security=$security"
        if (host.isNotBlank()) common += "host=${enc(host)}"
        if (path.isNotBlank()) common += (if (network == "grpc") "serviceName" else "path") + "=${enc(path)}"
        if (sni.isNotBlank()) common += "sni=${enc(sni)}"
        val fp = value("client-fingerprint")
        if (fp.isNotBlank()) common += "fp=${enc(fp)}"
        val alpn = (n["alpn"] as? List<*>)?.joinToString(",") ?: value("alpn")
        if (alpn.isNotBlank()) common += "alpn=${enc(alpn)}"
        if (n["skip-cert-verify"]?.toString()?.toBooleanStrictOrNull() == true) common += "allowInsecure=1"
        if (reality.isNotEmpty()) {
            reality["public-key"]?.toString()?.let { common += "pbk=${enc(it)}" }
            reality["short-id"]?.toString()?.let { common += "sid=${enc(it)}" }
        }

        return when (type) {
            "ss" -> {
                // SIP002 share URI. Plugin-based SS variants are deliberately rejected.
                if (value("plugin").isNotBlank()) return null
                val method = value("cipher")
                val password = value("password")
                if (method.isBlank() || password.isBlank()) return null
                val credentials = android.util.Base64.encodeToString(
                    "$method:$password".toByteArray(Charsets.UTF_8),
                    android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE
                ).trimEnd('=')
                "ss://$credentials@$uriHost:$port#$fragment"
            }
            "vmess" -> {
                val uuid = value("uuid")
                if (uuid.isBlank()) return null
                val j = JSONObject()
                    .put("v", "2").put("ps", name).put("add", server).put("port", port)
                    .put("id", uuid).put("aid", value("alterId").ifBlank { "0" })
                    .put("scy", value("cipher").ifBlank { "auto" })
                    .put("net", network).put("tls", if (tls) "tls" else "")
                    .put("host", host).put("path", path).put("sni", sni).put("fp", fp)
                    .put("alpn", alpn)
                    .put("allowInsecure", if (n["skip-cert-verify"]?.toString() == "true") "1" else "")
                val encoded = android.util.Base64.encodeToString(j.toString().toByteArray(), android.util.Base64.NO_WRAP)
                "vmess://$encoded"
            }
            "vless", "trojan" -> {
                val credential = if (type == "vless") value("uuid") else value("password")
                if (credential.isBlank()) return null
                if (type == "vless" && value("flow").isNotBlank()) common += "flow=${enc(value("flow"))}"
                val query = common.joinToString("&")
                "$type://${enc(credential)}@$uriHost:$port?$query#$fragment"
            }
            else -> null
        }
    }

    private fun parseJson(t: String): List<Profile> {
        val configs = mutableListOf<JSONObject>()
        try {
            if (t.startsWith("[")) {
                val a = JSONArray(t)
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { configs.add(it) }
            } else configs.add(JSONObject(t))
        } catch (e: Exception) { return emptyList() }
        return configs.filter { it.optJSONArray("outbounds") != null }.map { c ->
            val outs = c.getJSONArray("outbounds")
            var addr = ""; var port = 0
            for (i in 0 until outs.length()) {
                val s = outs.getJSONObject(i).optJSONObject("settings") ?: continue
                val node = s.optJSONArray("vnext")?.optJSONObject(0) ?: s.optJSONArray("servers")?.optJSONObject(0)
                if (node != null) { addr = node.optString("address"); port = node.optInt("port"); break }
            }
            val name = c.optString("remarks").ifBlank { outs.optJSONObject(0)?.optString("tag").orEmpty() }.ifBlank { "JSON config" }
            Profile(UUID.randomUUID().toString(), name, c.toString(), "json", addr, port)
        }
    }

    fun parseLine(raw: String): Profile? {
        val line = raw.trim()
        if (line.isEmpty()) return null
        val spec = try { toSpec(line) } catch (e: Exception) { null } ?: return null
        if (spec.address.isBlank()) return null
        return Profile(
            UUID.randomUUID().toString(),
            spec.name.ifBlank { "${spec.address}:${spec.port}" },
            line, spec.type, spec.address, spec.port,
        )
    }

    fun toSpec(link: String): Spec? {
        val l = link.trim()
        return when {
            l.startsWith("vmess://", true) -> vmess(l)
            l.startsWith("vless://", true) -> vlessLike(l, "vless")
            l.startsWith("trojan://", true) -> vlessLike(l, "trojan")
            l.startsWith("ss://", true) -> shadowsocks(l)
            else -> null
        }
    }

    private fun normNet(n: String): String = when (n.lowercase()) {
        "ws" -> "ws"
        "grpc", "gun" -> "grpc"
        "httpupgrade" -> "httpupgrade"
        "xhttp", "splithttp" -> "xhttp"
        else -> "tcp"
    }

    private fun vmess(link: String): Spec {
        val j = JSONObject(b64(link.substring(8).substringBefore('#')))
        return Spec(
            type = "vmess",
            name = j.optString("ps"),
            address = j.optString("add"),
            port = j.optString("port").toIntOrNull() ?: 443,
            id = j.optString("id"),
            alterId = j.optString("aid", "0").toIntOrNull() ?: 0,
            vmessSecurity = j.optString("scy").ifBlank { "auto" },
            network = normNet(j.optString("net", "tcp")),
            security = if (j.optString("tls") == "tls") "tls" else "none",
            host = j.optString("host"),
            path = j.optString("path"),
            sni = j.optString("sni"),
            fp = j.optString("fp"),
            alpn = j.optString("alpn"),
            mode = j.optString("type"),
            allowInsecure = truthy(j.optString("allowInsecure")),
        )
    }

    private class U(val user: String, val host: String, val port: Int, val q: Map<String, String>, val name: String)

    private fun splitHostPort(hp: String): Pair<String, Int> {
        return if (hp.startsWith("[")) {
            hp.substring(1, hp.indexOf(']')) to (hp.substringAfter("]:", "443").toIntOrNull() ?: 443)
        } else if (hp.contains(':')) {
            hp.substringBeforeLast(':') to (hp.substringAfterLast(':').toIntOrNull() ?: 443)
        } else hp to 443
    }

    private fun parseUri(link: String): U {
        var rest = link.substringAfter("://")
        val name = if ('#' in rest) dec(rest.substringAfter('#')) else ""
        rest = rest.substringBefore('#')
        val query = if ('?' in rest) rest.substringAfter('?') else ""
        rest = rest.substringBefore('?').trimEnd('/')
        val user = if ('@' in rest) dec(rest.substringBeforeLast('@')) else ""
        val (host, port) = splitHostPort(rest.substringAfterLast('@'))
        val q = HashMap<String, String>()
        query.split('&').filter { it.isNotEmpty() }.forEach {
            q[it.substringBefore('=')] = dec(it.substringAfter('=', ""))
        }
        return U(user, host, port, q, name)
    }

    private fun vlessLike(link: String, type: String): Spec {
        val u = parseUri(link)
        val net = normNet(u.q["type"] ?: "tcp")
        return Spec(
            type = type, name = u.name, address = u.host, port = u.port, id = u.user,
            flow = u.q["flow"].orEmpty(),
            enc = u.q["encryption"] ?: "none",
            network = net,
            security = u.q["security"] ?: if (type == "trojan") "tls" else "none",
            host = u.q["host"].orEmpty(),
            path = if (net == "grpc") u.q["serviceName"].orEmpty() else u.q["path"].orEmpty(),
            sni = u.q["sni"] ?: u.q["peer"] ?: "",
            fp = u.q["fp"].orEmpty(),
            alpn = u.q["alpn"].orEmpty(),
            mode = u.q["mode"].orEmpty(),
            pbk = u.q["pbk"].orEmpty(), sid = u.q["sid"].orEmpty(), spx = u.q["spx"].orEmpty(),
            allowInsecure = truthy(u.q["allowInsecure"]) || truthy(u.q["insecure"]),
        )
    }

    private fun shadowsocks(link: String): Spec {
        var body = link.substring(5)
        val name = if ('#' in body) dec(body.substringAfter('#')) else ""
        body = body.substringBefore('#').substringBefore('?').trimEnd('/')
        val method: String; val pass: String; val host: String; val port: Int
        if ('@' in body) {
            val ui = body.substringBeforeLast('@')
            val cred = if (':' in ui) dec(ui) else b64(ui)
            method = cred.substringBefore(':'); pass = cred.substringAfter(':')
            val hp = splitHostPort(body.substringAfterLast('@')); host = hp.first; port = hp.second
        } else {
            val d = b64(body)
            val cred = d.substringBeforeLast('@')
            method = cred.substringBefore(':'); pass = cred.substringAfter(':')
            val hp = splitHostPort(d.substringAfterLast('@')); host = hp.first; port = hp.second
        }
        return Spec(type = "ss", name = name, address = host, port = port, id = pass, method = method)
    }
}
