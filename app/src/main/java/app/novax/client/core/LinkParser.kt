package app.novax.client.core

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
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
        if (t.startsWith("{") || t.startsWith("[")) return parseJson(t)
        val direct = t.lines().mapNotNull { parseLine(it) }
        if (direct.isNotEmpty()) return direct
        val decoded = runCatching { b64(t) }.getOrNull() ?: return emptyList()
        val d = decoded.trim()
        return if (d.startsWith("{") || d.startsWith("[")) parseJson(d) else d.lines().mapNotNull { parseLine(it) }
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
