package app.novax.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.yaml.snakeyaml.Yaml
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.Base64
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Engine { XRAY, CLASH, SINGBOX }

fun main() = application { Window(onCloseRequest = ::exitApplication, title = "NovaX") { DesktopUi() } }

@Composable
private fun DesktopUi() {
    var engine by remember { mutableStateOf(Engine.CLASH) }
    var config by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("یک فایل کانفیگ انتخاب کنید.") }
    var running by remember { mutableStateOf(false) }
    var tun by remember { mutableStateOf(false) }
    var systemProxy by remember { mutableStateOf(false) }
    var port by remember { mutableStateOf("7890") }
    var pingBusy by remember { mutableStateOf(false) }
    var pingStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val runner = remember { CoreRunner() }

    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("NovaX", style = MaterialTheme.typography.headlineLarge)
            Text("برنامهٔ دسکتاپ • موتورهای Xray، Mihomo و sing-box")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(engine == Engine.XRAY, { if (!running) { engine = Engine.XRAY; config = null; tun = false } }, label = { Text("Xray") })
                FilterChip(engine == Engine.CLASH, { if (!running) { engine = Engine.CLASH; config = null } }, label = { Text("Mihomo") })
                FilterChip(engine == Engine.SINGBOX, { if (!running) { engine = Engine.SINGBOX; config = null; tun = false } }, label = { Text("sing-box / WireGuard") })
            }
            Button(enabled = !running, onClick = {
                val dialog = FileDialog(null as Frame?, "انتخاب کانفیگ", FileDialog.LOAD)
                dialog.isVisible = true
                if (dialog.file != null) {
                    val candidate = File(dialog.directory, dialog.file)
                    try { validate(candidate, engine); config = candidate; status = "فایل معتبر: ${candidate.name}" }
                    catch (e: Exception) { status = "خطا: ${e.message}" }
                }
            }) { Text("وارد کردن کانفیگ") }
            Text(config?.absolutePath ?: "فایلی انتخاب نشده است")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Button(enabled = config != null && !running && !pingBusy, onClick = {
                    val selected = config ?: return@Button
                    pingBusy = true
                    pingStatus = "در حال انجام یک تست TCP..."
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val endpoint = extractEndpoint(selected, engine)
                                val started = System.nanoTime()
                                Socket().use { it.connect(InetSocketAddress(endpoint.first, endpoint.second), 3000) }
                                ((System.nanoTime() - started) / 1_000_000.0).toLong()
                            }
                        }
                        pingStatus = result.fold(
                            onSuccess = { "پینگ TCP: $it ms" },
                            onFailure = { "تست ناموفق: ${it.message ?: "اتصال برقرار نشد"}" }
                        )
                        pingBusy = false
                    }
                }) { Text(if (pingBusy) "در حال تست..." else "تست پینگ") }
                if (pingStatus.isNotBlank()) Text(pingStatus)
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("پورت پراکسی محلی")
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, modifier = Modifier.width(110.dp), singleLine = true)
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = systemProxy, onCheckedChange = { systemProxy = it }, enabled = !running)
                Text("استفاده از پراکسی سیستم Windows")
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = tun, onCheckedChange = { tun = it }, enabled = !running && engine == Engine.CLASH)
                Text("حالت TUN (فقط Mihomo؛ نیازمند اجرای Administrator)")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !running && config != null, onClick = {
                    try {
                        runner.start(engine, config!!, tun, port.toIntOrNull() ?: error("پورت نامعتبر است"))
                        if (systemProxy) runner.enableSystemProxy(port.toIntOrNull() ?: error("پورت نامعتبر است"))
                        running = true
                        status = "هسته فعال است. گزارش اجرا: %USERPROFILE%\\.novax\\core.log"
                    } catch (e: Exception) { runner.stop(); status = "اجرا ناموفق: ${e.message}" }
                }) { Text("شروع") }
                OutlinedButton(enabled = running, onClick = {
                    runner.stop(); running = false; status = "هسته متوقف شد و پراکسی سیستم بازیابی شد."
                }) { Text("توقف") }
            }
            Text(status)
            Text("برای TUN باید برنامه را با Run as administrator اجرا کنید. در حالت TUN، تنظیمات tun در نسخهٔ کاری کانفیگ Mihomo فعال می‌شود.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Read plain or base64-wrapped Mihomo subscription YAML. Keep the decoded text
 * as the actual profile so the native core receives every protocol and rule.
 */
private fun mihomoYamlText(file: File): String {
    val original = file.readText().removePrefix("\uFEFF").trim()
    fun isMihomoProfile(text: String): Boolean = runCatching {
        val root = Yaml().load<Any>(text) as? Map<*, *> ?: return@runCatching false
        (root["proxies"] as? List<*>)?.isNotEmpty() == true ||
            (root["proxy-providers"] as? Map<*, *>)?.isNotEmpty() == true ||
            (root["proxy-groups"] as? List<*>)?.isNotEmpty() == true
    }.getOrDefault(false)
    if (isMihomoProfile(original)) return original
    val compact = original.filterNot(Char::isWhitespace)
    val decoded = runCatching {
        String(Base64.getMimeDecoder().decode(compact), Charsets.UTF_8).removePrefix("\uFEFF").trim()
    }.getOrNull()
    if (decoded != null && isMihomoProfile(decoded)) return decoded
    error("فایل نه YAML معتبر Mihomo است و نه اشتراک Base64 قابل‌خواندن")
}

/**
 * Returns the first usable upstream endpoint from an imported Mihomo YAML or Xray JSON config.
 * SnakeYAML also accepts JSON documents, so no second parser is required.
 */
private fun extractEndpoint(file: File, engine: Engine): Pair<String, Int> {
    val source = when (engine) {
        Engine.CLASH -> mihomoYamlText(file)
        Engine.XRAY -> file.readText()
        Engine.SINGBOX -> if (file.extension.equals("conf", true)) wireGuardConfToSingBoxJson(file) else file.readText()
    }
    val root = Yaml().load<Any>(source) as? Map<*, *>
        ?: error("ساختار کانفیگ قابل خواندن نیست")
    val candidates: List<*> = when (engine) {
        Engine.CLASH -> root["proxies"] as? List<*> ?: emptyList<Any>()
        Engine.XRAY -> root["outbounds"] as? List<*> ?: emptyList<Any>()
        Engine.SINGBOX -> (root["outbounds"] as? List<*> ?: emptyList<Any>()) +
            (root["endpoints"] as? List<*> ?: emptyList<Any>())
    }
    for (candidate in candidates) {
        val item = candidate as? Map<*, *> ?: continue
        val endpoint = when (engine) {
            Engine.CLASH -> item["server"]?.toString() to (item["port"] as? Number)?.toInt()
            Engine.XRAY -> {
                val settings = item["settings"] as? Map<*, *> ?: continue
                val node = (settings["vnext"] as? List<*>)?.firstOrNull() as? Map<*, *>
                    ?: (settings["servers"] as? List<*>)?.firstOrNull() as? Map<*, *>
                    ?: continue
                (node["address"] ?: node["server"])?.toString() to (node["port"] as? Number)?.toInt()
            }
            Engine.SINGBOX -> {
                val peer = (item["peers"] as? List<*>)?.firstOrNull() as? Map<*, *>
                val host = item["server"] ?: item["address"] ?: peer?.get("server") ?: peer?.get("address")
                val port = item["server_port"] ?: item["port"] ?: peer?.get("server_port") ?: peer?.get("port")
                host?.toString() to (port as? Number)?.toInt()
            }
        }
        val host = endpoint.first?.takeIf { it.isNotBlank() } ?: continue
        val port = endpoint.second?.takeIf { it in 1..65535 } ?: continue
        return host to port
    }
    error("هیچ سرور قابل تستی در کانفیگ پیدا نشد")
}

private fun validate(file: File, engine: Engine) {
    require(file.isFile) { "فایل پیدا نشد" }
    when (engine) {
        Engine.CLASH -> {
            require(file.extension.lowercase() in setOf("yaml", "yml")) { "برای Mihomo فایل YAML انتخاب کنید" }
            mihomoYamlText(file)
        }
        Engine.XRAY -> {
            require(file.extension.lowercase() == "json") { "برای Xray فایل JSON انتخاب کنید" }
            val text = file.readText().trim()
            require(text.startsWith("{") && text.endsWith("}")) { "ساختار JSON معتبر نیست" }
        }
        Engine.SINGBOX -> {
            if (file.extension.equals("conf", true)) {
                wireGuardConfToSingBoxJson(file)
            } else {
                require(file.extension.equals("json", true)) { "برای sing-box فایل JSON یا فایل WireGuard با پسوند .conf انتخاب کنید" }
                val root = Yaml().load<Any>(file.readText()) as? Map<*, *>
                    ?: error("ساختار JSON sing-box معتبر نیست")
                require(root["outbounds"] is List<*> || root["endpoints"] is List<*>) {
                    "در فایل sing-box آرایهٔ outbounds یا endpoints پیدا نشد"
                }
            }
        }
    }
}


/** Convert a standard single-peer WireGuard profile into a sing-box 1.14+ endpoint config. */
private fun wireGuardConfToSingBoxJson(file: File, localProxyPort: Int = 7890): String {
    val sections = linkedMapOf<String, MutableMap<String, String>>()
    var section = ""
    file.readLines().forEach { raw ->
        val line = raw.substringBefore("#").substringBefore(";").trim()
        if (line.isEmpty()) return@forEach
        if (line.startsWith("[") && line.endsWith("]")) {
            val nextSection = line.substring(1, line.length - 1).trim().lowercase()
            section = if (nextSection == "peer" && sections.containsKey("peer")) "ignored-peer" else nextSection
            sections.getOrPut(section) { linkedMapOf() }
        } else if (section.isNotEmpty() && "=" in line) {
            val key = line.substringBefore("=").trim().lowercase()
            val value = line.substringAfter("=").trim()
            sections.getOrPut(section) { linkedMapOf() }[key] = value
        }
    }
    val iface = sections["interface"] ?: error("بخش [Interface] در فایل WireGuard پیدا نشد")
    val peer = sections["peer"] ?: error("بخش [Peer] در فایل WireGuard پیدا نشد")
    fun required(map: Map<String, String>, key: String, label: String): String =
        map[key]?.takeIf { it.isNotBlank() } ?: error("$label در فایل WireGuard وجود ندارد")
    fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
    fun array(values: List<String>) = values.joinToString(prefix = "[", postfix = "]") { quote(it) }

    require(localProxyPort in 1..65535) { "پورت پراکسی نامعتبر است" }
    val addresses = required(iface, "address", "Address").split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val privateKey = required(iface, "privatekey", "PrivateKey")
    val publicKey = required(peer, "publickey", "PublicKey")
    val endpoint = required(peer, "endpoint", "Endpoint")
    val split = if (endpoint.startsWith("[")) {
        val close = endpoint.indexOf(']')
        require(close > 0 && endpoint.getOrNull(close + 1) == ':') { "Endpoint نامعتبر است" }
        endpoint.substring(1, close) to endpoint.substring(close + 2)
    } else {
        val colon = endpoint.lastIndexOf(':')
        require(colon > 0) { "Endpoint نامعتبر است" }
        endpoint.substring(0, colon) to endpoint.substring(colon + 1)
    }
    val serverPort = split.second.toIntOrNull()?.takeIf { it in 1..65535 }
        ?: error("پورت Endpoint نامعتبر است")
    val allowed = required(peer, "allowedips", "AllowedIPs").split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val psk = peer["presharedkey"]?.takeIf { it.isNotBlank() }
    val reserved = peer["reserved"]?.split(",")?.map { it.trim().toIntOrNull() ?: error("Reserved نامعتبر است") }
    val keepalive = peer["persistentkeepalive"]?.toIntOrNull()?.takeIf { it > 0 }
    val mtu = iface["mtu"]?.toIntOrNull()?.takeIf { it in 576..9000 }
    return buildString {
        append("{\"log\":{\"level\":\"info\"},")
        append("\"inbounds\":[{\"type\":\"mixed\",\"tag\":\"local-in\",\"listen\":\"127.0.0.1\",\"listen_port\":$localProxyPort}],")
        append("\"endpoints\":[{\"type\":\"wireguard\",\"tag\":\"wg-ep\",\"system\":false,")
        append("\"address\":").append(array(addresses)).append(",")
        append("\"private_key\":").append(quote(privateKey)).append(",")
        if (mtu != null) append("\"mtu\":$mtu,")
        append("\"peers\":[{\"address\":").append(quote(split.first))
        append(",\"port\":$serverPort,\"public_key\":").append(quote(publicKey))
        if (psk != null) append(",\"pre_shared_key\":").append(quote(psk))
        if (reserved != null) {
            require(reserved.size == 3 && reserved.all { it in 0..255 }) { "Reserved باید سه عدد بین ۰ تا ۲۵۵ باشد" }
            append(",\"reserved\":").append(reserved.joinToString(prefix = "[", postfix = "]"))
        }
        append(",\"allowed_ips\":").append(array(allowed))
        if (keepalive != null) append(",\"persistent_keepalive_interval\":$keepalive")
        append("}]}],\"route\":{\"final\":\"wg-ep\"}}")
    }
}

private class CoreRunner {
    private var process: Process? = null
    private val home = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
    private val proxyBackup = File(home, "windows-proxy-backup.txt")
    private val proxyKey = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"

    private fun installBundledCore(engine: Engine): File {
        val name = when (engine) {
            Engine.XRAY -> "xray.exe"
            Engine.CLASH -> "mihomo.exe"
            Engine.SINGBOX -> "sing-box.exe"
        }
        val target = File(home, "cores/$name")
        if (target.isFile && target.length() > 0L) return target
        val stream = javaClass.classLoader.getResourceAsStream("cores/$name")
            ?: error("هسته $name داخل بسته برنامه پیدا نشد")
        target.parentFile.mkdirs()
        stream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        return target
    }

    fun start(engine: Engine, config: File, tun: Boolean, proxyPort: Int) {
        check(process?.isAlive != true) { "یک هسته از قبل فعال است" }
        require(!tun || engine == Engine.CLASH) { "TUN فقط توسط Mihomo پشتیبانی می‌شود" }
        val binary = installBundledCore(engine)
        val target = File(home, when (engine) {
            Engine.CLASH -> "config.yaml"
            Engine.XRAY, Engine.SINGBOX -> "config.json"
        })
        if (engine == Engine.CLASH && tun) {
            @Suppress("UNCHECKED_CAST")
            val root = Yaml().load<MutableMap<String, Any?>>(mihomoYamlText(config))
            @Suppress("UNCHECKED_CAST")
            val tunConfig = (root["tun"] as? MutableMap<String, Any?>) ?: linkedMapOf<String, Any?>().also { root["tun"] = it }
            tunConfig["enable"] = true
            tunConfig.putIfAbsent("stack", "system")
            tunConfig.putIfAbsent("auto-route", true)
            tunConfig.putIfAbsent("strict-route", true)
            target.writeText(Yaml().dump(root))
            check(isAdministrator()) { "برای TUN برنامه را با Run as administrator اجرا کنید." }
        } else {
            when (engine) {
                Engine.CLASH -> target.writeText(mihomoYamlText(config))
                Engine.XRAY -> Files.copy(config.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                Engine.SINGBOX -> {
                    val json = if (config.extension.equals("conf", true)) wireGuardConfToSingBoxJson(config, proxyPort) else config.readText()
                    target.writeText(json)
                }
            }
        }
        // Keep relative provider/cache paths anchored to the directory of the imported
        // profile. The YAML itself is copied into the app workspace so the user's file
        // is never modified.
        val profileDir = config.absoluteFile.parentFile ?: home
        val args = when (engine) {
            Engine.XRAY, Engine.SINGBOX -> listOf(binary.absolutePath, "run", "-c", target.absolutePath)
            Engine.CLASH -> listOf(binary.absolutePath, "-d", profileDir.absolutePath, "-f", target.absolutePath)
        }

        val logFile = File(home, "core.log")
        if (engine == Engine.CLASH || engine == Engine.SINGBOX) {
            val checkLog = File(home, if (engine == Engine.CLASH) "mihomo-check.log" else "singbox-check.log")
            val checkArgs = if (engine == Engine.CLASH)
                listOf(binary.absolutePath, "-t", "-d", profileDir.absolutePath, "-f", target.absolutePath)
            else listOf(binary.absolutePath, "check", "-c", target.absolutePath)
            val checker = ProcessBuilder(checkArgs).directory(profileDir)
                .redirectErrorStream(true).redirectOutput(checkLog).start()
            val completed = checker.waitFor(20, TimeUnit.SECONDS)
            if (!completed) {
                checker.destroyForcibly()
                error("اعتبارسنجی YAML بیش از ۲۰ ثانیه طول کشید؛ گزارش: ${checkLog.absolutePath}")
            }
            if (checker.exitValue() != 0) {
                val detail = checkLog.takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
                error("${if (engine == Engine.CLASH) "Mihomo" else "sing-box"} کانفیگ را نپذیرفت: ${detail.ifBlank { checkLog.absolutePath }}")
            }
        }

        process = ProcessBuilder(args).directory(profileDir).redirectErrorStream(true)
            .redirectOutput(logFile).start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (process?.isAlive == true && System.nanoTime() < deadline) {
            Thread.sleep(200)
        }
        check(process?.isAlive == true) {
            val detail = logFile.takeIf { it.isFile }?.readText()?.takeLast(4000).orEmpty()
            "هسته پس از شروع متوقف شد: ${detail.ifBlank { logFile.absolutePath }}"
        }
    }

    fun enableSystemProxy(port: Int) {
        require(port in 1..65535) { "پورت باید بین 1 و 65535 باشد" }
        check(process?.isAlive == true) { "ابتدا هسته را اجرا کنید" }
        if (!proxyBackup.exists()) {
            val enable = registryValue("ProxyEnable") ?: "0"
            val server = registryValue("ProxyServer") ?: ""
            val override = registryValue("ProxyOverride") ?: ""
            proxyBackup.writeText("$enable\n$server\n$override")
        }
        powershell("New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyEnable -PropertyType DWord -Value 1 -Force | Out-Null; New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyServer -PropertyType String -Value '127.0.0.1:$port' -Force | Out-Null; New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyOverride -PropertyType String -Value '<local>' -Force | Out-Null;")
        powershell("Add-Type -Namespace Win32 -Name Native -MemberDefinition '[DllImport(\"wininet.dll\",SetLastError=true)] public static extern bool InternetSetOption(IntPtr h,int o,IntPtr b,int l);'; [Win32.Native]::InternetSetOption([IntPtr]::Zero,39,[IntPtr]::Zero,0) | Out-Null; [Win32.Native]::InternetSetOption([IntPtr]::Zero,37,[IntPtr]::Zero,0) | Out-Null")
    }

    fun stop() {
        process?.let { running ->
            running.destroy()
            if (!running.waitFor(3, TimeUnit.SECONDS)) running.destroyForcibly()
        }
        process = null
        restoreSystemProxy()
    }

    private fun restoreSystemProxy() {
        if (!proxyBackup.isFile) return
        val values = proxyBackup.readLines()
        if (values.isNotEmpty()) {
            val enabled = values[0].toIntOrNull() ?: 0
            val server = values.getOrElse(1) { "" }.replace("'", "''")
            val override = values.getOrElse(2) { "" }.replace("'", "''")
            powershell("New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyEnable -PropertyType DWord -Value $enabled -Force | Out-Null; if ('$server' -eq '') { Remove-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyServer -ErrorAction SilentlyContinue } else { New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyServer -PropertyType String -Value '$server' -Force | Out-Null }; if ('$override' -eq '') { Remove-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyOverride -ErrorAction SilentlyContinue } else { New-ItemProperty -Path 'Registry::$proxyKey' -Name ProxyOverride -PropertyType String -Value '$override' -Force | Out-Null }")
        }
        proxyBackup.delete()
    }

    private fun registryValue(name: String): String? {
        val p = ProcessBuilder("reg.exe", "query", proxyKey, "/v", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(3, TimeUnit.SECONDS)
        return out.lineSequence().firstOrNull { it.contains(name) }?.trim()?.split(Regex("\\s+"))?.lastOrNull()
    }

    private fun isAdministrator(): Boolean = try {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-Command", "([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)").start()
        p.inputStream.bufferedReader().readText().trim().equals("True", true) && p.waitFor(5, TimeUnit.SECONDS)
    } catch (_: Exception) { false }

    private fun powershell(command: String) {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command).redirectErrorStream(true).start()
        val output = p.inputStream.bufferedReader().readText()
        check(p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0) { "تنظیم پراکسی Windows ناموفق بود: $output" }
    }
}
