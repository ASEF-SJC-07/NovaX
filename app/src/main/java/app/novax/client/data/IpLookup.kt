package app.novax.client.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class IpDetails(
    val ip: String,
    val country: String,
    val countryCode: String,
) {
    val flag: String
        get() = countryCode.uppercase().takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
            ?.map { String(Character.toChars(0x1F1E6 + it.code - 'A'.code)) }?.joinToString("")
            .orEmpty()
}

object IpLookup {
    fun fetch(): IpDetails? = runCatching {
        val connection = (URL("https://ipwho.is/").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4000
            readTimeout = 4000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (!json.optBoolean("success", false)) return null
            val ip = json.optString("ip").trim()
            if (ip.isBlank()) return null
            IpDetails(ip, json.optString("country", "Unknown"), json.optString("country_code", ""))
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
