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

private enum class Engine { XRAY, CLASH }

fun main() = application { Window(onCloseRequest = ::exitApplication, title = "NovaX") { DesktopUi() } }

@Composable
private fun DesktopUi() {
    var engine by remember { mutableStateOf(Engine.CLASH) }
    var config by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("یک فایل کانفیگ انتخاب کنید.") }
    var running by remember { mutableStateOf(false) }
    val runner = remember { CoreRunner() }
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("NovaX", style = MaterialTheme.typography.headlineLarge)
            Text("کلاینت دسکتاپ • انتخاب موتور مستقل Xray یا Clash")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(engine == Engine.XRAY, { engine = Engine.XRAY; config = null }, label = { Text("Xray") })
                FilterChip(engine == Engine.CLASH, { engine = Engine.CLASH; config = null }, label = { Text("Clash / Mihomo") })
            }
            Button(onClick = {
                val dialog = FileDialog(null as Frame?, "انتخاب کانفیگ", FileDialog.LOAD)
                dialog.isVisible = true
                if (dialog.file != null) {
                    val candidate = File(dialog.directory, dialog.file)
                    try {
                        validate(candidate, engine); config = candidate
                        status = "فایل معتبر: ${candidate.name}"
                    } catch (e: Exception) { status = "خطا: ${e.message}" }
                }
            }) { Text("وارد کردن کانفیگ") }
            Text(config?.absolutePath ?: "فایلی انتخاب نشده است")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !running && config != null, onClick = {
                    try { runner.start(engine, config!!); running = true; status = "هسته اجرا شد." }
                    catch (e: Exception) { status = "اجرا ناموفق: ${e.message}" }
                }) { Text("شروع") }
                OutlinedButton(enabled = running, onClick = {
                    runner.stop(); running = false; status = "هسته متوقف شد."
                }) { Text("توقف") }
            }
            Text(status)
            Text("هسته‌های رسمی Xray و Mihomo در بسته ویندوز قرار می‌گیرند. TUN و تنظیم خودکار پراکسی سیستم هنوز در این نسخه پیاده‌سازی نشده‌اند.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun validate(file: File, engine: Engine) {
    require(file.isFile) { "فایل پیدا نشد" }
    when (engine) {
        Engine.CLASH -> {
            require(file.extension.lowercase() in setOf("yaml", "yml")) { "برای Clash فایل YAML انتخاب کنید" }
            require(Yaml().load<Any>(file.readText()) is Map<*, *>) { "ساختار YAML باید یک شیء باشد" }
        }
        Engine.XRAY -> {
            require(file.extension.lowercase() == "json") { "برای Xray فایل JSON انتخاب کنید" }
            val text = file.readText().trim()
            require(text.startsWith("{") && text.endsWith("}")) { "ساختار JSON معتبر نیست" }
        }
    }
}

private class CoreRunner {
    private var process: Process? = null

    private fun installBundledCore(engine: Engine, home: File): File {
        val name = if (engine == Engine.XRAY) "xray.exe" else "mihomo.exe"
        val target = File(home, "cores/$name")
        if (target.isFile && target.length() > 0L) return target
        val resource = "cores/$name"
        val stream = javaClass.classLoader.getResourceAsStream(resource)
            ?: error("هسته $name داخل بسته برنامه پیدا نشد")
        target.parentFile.mkdirs()
        stream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        return target
    }

    fun start(engine: Engine, config: File) {
        check(process?.isAlive != true) { "یک هسته از قبل فعال است" }
        val home = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
        val binary = installBundledCore(engine, home)
        val target = File(home, if (engine == Engine.XRAY) "config.json" else "config.yaml")
        Files.copy(config.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        val args = if (engine == Engine.XRAY) listOf(binary.absolutePath, "run", "-c", target.absolutePath)
            else listOf(binary.absolutePath, "-d", home.absolutePath, "-f", target.absolutePath)
        process = ProcessBuilder(args).directory(home).redirectErrorStream(true)
            .redirectOutput(File(home, "core.log")).start()
        Thread.sleep(500)
        check(process?.isAlive == true) { "هسته اجرا نشد؛ فایل .novax/core.log را بررسی کنید" }
    }

    fun stop() {
        process?.let { running ->
            running.destroy()
            if (!running.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) running.destroyForcibly()
        }
        process = null
    }
}
