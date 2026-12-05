package app.novax.client.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.data.RemoteSources
import app.novax.client.data.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun FreeScreen(onOpenServers: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val subs by Store.subs.collectAsStateWithLifecycle()
    var scanSource by remember { mutableStateOf<List<String>?>(null) }
    var scanTitle by remember { mutableStateOf("") }
    var subsOpen by remember { mutableStateOf(true) }
    var subList by remember { mutableStateOf(RemoteSources.subscriptions(ctx)) }
    var refreshing by remember { mutableStateOf(false) }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    fun reload() { subList = RemoteSources.subscriptions(ctx) }
    fun toast(message: String) = Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()

    LaunchedEffect(Unit) {
        if (RemoteSources.refresh(ctx)) reload()
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("رایگان", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        Text("فقط دو ابزار در دسترس است: اسکن و آزمایش کانفیگ‌های عمومی، و اشتراک‌های رایگان آماده.", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))

        FreeMethod(Icons.Rounded.Search, "۱) اسکن کانفیگ‌های رایگان", "از منابع عمومی ایرانی و جهانی دریافت می‌کند، موارد تکراری و نامعتبر را کنار می‌گذارد و کانفیگ‌های پاسخ‌گو را جدا می‌کند.", "شروع اسکن") {
            scanTitle = "اسکن کانفیگ‌های عمومی"
            scanSource = RemoteSources.listSources(ctx)
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Link)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("۲) اشتراک‌های رایگان آماده", color = TextHi, fontWeight = FontWeight.SemiBold)
                    Text("منبع را اضافه و همان‌جا دریافت یا به‌روزرسانی کن؛ کانفیگ‌های قبلی تا دریافت نتیجهٔ معتبر حفظ می‌شوند.", color = TextLo, fontSize = 12.sp)
                }
                IconButton(onClick = { subsOpen = !subsOpen }) {
                    Icon(if (subsOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Cyan)
                }
            }
            if (subsOpen) {
                if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
                subList.forEach { (name, url) ->
                    val added = subs.any { it.url == url }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (busyUrl == url) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                        else NovaChip(if (added) "به‌روزرسانی" else "افزودن", true) {
                            if (busyUrl != null) return@NovaChip
                            scope.launch {
                                busyUrl = url
                                try {
                                    val (sub, isNew) = Store.addFreeSubscription(name, url)
                                    val count = Store.refreshSub(sub)
                                    toast(if (count > 0) "$count کانفیگ از «$name» دریافت شد" else "کانفیگ جدیدی دریافت نشد؛ موارد قبلی حفظ شدند")
                                    if (isNew && count > 0) onOpenServers()
                                } catch (e: Exception) {
                                    toast("دریافت ناموفق بود: ${e.message ?: "خطای شبکه"}")
                                } finally { busyUrl = null }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                NovaChip(if (refreshing) "در حال به‌روزرسانی…" else "به‌روزرسانی فهرست منابع", false) {
                    if (!refreshing) scope.launch {
                        refreshing = true
                        val ok = RemoteSources.refresh(ctx)
                        reload()
                        toast(if (ok) "فهرست منابع به‌روز شد" else "به‌روزرسانی آنلاین ممکن نشد")
                        refreshing = false
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    scanSource?.let { sources -> FreeScanDialog(scanTitle, sources, onOpenServers) { scanSource = null } }
}

@Composable
private fun IconBadge(icon: ImageVector) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Accent), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun FreeMethod(icon: ImageVector, title: String, desc: String, action: String, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextHi, fontWeight = FontWeight.SemiBold)
                Text(desc, color = TextLo, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        NovaChip(action, true, onClick)
    }
}

@Composable
private fun FreeScanDialog(title: String, sources: List<String>, onOpenServers: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by Store.freeStatus.collectAsStateWithLifecycle()
    val found by Store.freeFound.collectAsStateWithLifecycle()
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
    fun finish(add: Boolean) {
        job?.cancel(); job = null; running = false
        val n = if (add) Store.addFreeBatch() else { Store.discardFreeBatch(); 0 }
        toast(if (add) (if (n > 0) "$n کانفیگ سالم اضافه شد" else "کانفیگ سالمی پیدا نشد (${Store.freeStatus.value})") else "این نوبت لغو شد")
        onClose()
        if (n > 0) onOpenServers()
    }
    AlertDialog(
        onDismissRequest = { if (!running) onClose() },
        containerColor = DialogBg,
        title = { Text(title, color = TextHi) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("فقط مواردی که آزمایش اولیه را با موفقیت رد کنند برای افزودن پیشنهاد می‌شوند؛ نتیجه به شبکه و سرور مقصد هم بستگی دارد.", color = TextLo, fontSize = 12.sp)
                if (running) {
                    Text(status.ifBlank { "در حال آماده‌سازی…" }, color = TextHi, fontSize = 13.sp)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint, trackColor = Color.White.copy(alpha = 0.10f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("کانفیگ سالم پیدا شده", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(found.size.toString(), color = Mint, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                } else Text("اسکن هر زمان قابل توقف است.", color = TextLo, fontSize = 13.sp)
            }
        },
        confirmButton = {
            if (running) Row {
                TextButton(onClick = { finish(false) }) { Text("لغو و حذف", color = Rose) }
                TextButton(onClick = { finish(true) }) { Text("توقف و افزودن (${found.size})", color = Mint) }
            } else TextButton(onClick = {
                Store.discardFreeBatch(); running = true
                job = scope.launch {
                    try {
                        Store.discoverFree(sources)
                        finish(true)
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        Store.discardFreeBatch(); running = false
                        toast("دریافت ناموفق بود: ${e.message ?: "خطای نامشخص"}")
                    }
                }
            }) { Text("شروع", color = Cyan) }
        },
        dismissButton = { if (!running) TextButton(onClick = onClose) { Text("بستن", color = TextLo) } },
    )
}

@Composable
private fun CleanIpDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<IpResult>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var testIp by remember { mutableStateOf("") }
    var testBusy by remember { mutableStateOf(false) }
    var testMsg by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!running) onClose() },
        containerColor = DialogBg,
        title = { Text("آی‌پی تمیز Cloudflare", color = TextHi) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaField(testIp, { testIp = it }, "تست یک آی‌پی", hint = "مثلاً 104.16.1.1")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaChip(if (testBusy) "در حال تست…" else "تست پینگ", true) {
                        if (testBusy || testIp.isBlank()) return@NovaChip
                        scope.launch {
                            testBusy = true
                            val r = CleanIp.test(testIp.trim())
                            testMsg = if (r.pingMs < 0) "${r.ip}: بسته/بدون پاسخ" else "${r.ip}: ${r.pingMs}ms " + (if (r.verified) "✓ کلودفلر (${r.colo})" else "(کلودفلر تأیید نشد)")
                            testBusy = false
                        }
                    }
                    NovaChip("اعمال", false) { if (testIp.isNotBlank()) { Store.updateSettings { it.copy(cleanIp = testIp.trim()) }; Toast.makeText(ctx, "آی‌پی تمیز: ${testIp.trim()}", Toast.LENGTH_SHORT).show() } }
                }
                if (testMsg.isNotEmpty()) Text(testMsg, color = Cyan, fontSize = 13.sp)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))
                if (running) {
                    Text(progress.ifBlank { "در حال شروع…" }, color = TextHi, fontSize = 13.sp)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint, trackColor = Color.White.copy(alpha = 0.10f))
                }
                val r = results
                if (r != null) {
                    if (r.isEmpty()) Text("آی‌پی بازی پیدا نشد؛ شبکه را عوض کن یا دوباره اسکن کن.", color = Amber, fontSize = 13.sp)
                    else {
                        Text("یکی را برای اعمال لمس کن (در WARP هم همین آی‌پی پر می‌شود):", color = TextLo, fontSize = 12.sp)
                        r.forEach { x ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.06f))
                                .clickable { Store.updateSettings { it.copy(cleanIp = x.ip) }; Toast.makeText(ctx, "آی‌پی تمیز: ${x.ip}", Toast.LENGTH_SHORT).show(); onClose() }
                                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(x.ip, color = TextHi)
                                    Text(if (x.verified) "✓ کلودفلر تأییدشده" else "TCP باز", color = if (x.verified) Mint else TextLo, fontSize = 11.sp)
                                }
                                PingChip(x.pingMs)
                            }
                        }
                    }
                } else if (!running) Text("حدود ۷۰۰ آی‌پی از همهٔ رنج‌های رسمی کلودفلر روی شبکهٔ خودت تست می‌شود.", color = TextLo, fontSize = 13.sp)
            }
        },
        confirmButton = {
            if (running) TextButton(onClick = { job?.cancel(); running = false }) { Text("توقف", color = Rose) }
            else TextButton(onClick = {
                running = true; results = null
                job = scope.launch {
                    try { results = CleanIp.scan { d, t, g -> progress = "تست شد: $d از $t • باز: $g" } }
                    catch (_: CancellationException) { }
                    running = false
                }
            }) { Text(if (results == null) "شروع اسکن" else "اسکن دوباره", color = Cyan) }
        },
        dismissButton = { if (!running) TextButton(onClick = onClose) { Text("بستن", color = TextLo) } },
    )
}
