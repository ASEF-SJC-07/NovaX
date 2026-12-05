package app.novax.client.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
import app.novax.client.data.CleanIp
import app.novax.client.data.IpResult
import app.novax.client.data.FreeConfigs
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
    var subsOpen by remember { mutableStateOf(false) }
    var warpBusy by remember { mutableStateOf(false) }
    var warpEp by remember { mutableIntStateOf(0) }
    val st by Store.settings.collectAsStateWithLifecycle()
    var warpIp by remember(st.cleanIp) { mutableStateOf(st.cleanIp) }
    var channels by remember { mutableStateOf(RemoteSources.telegramChannels(ctx)) }
    var local by remember { mutableStateOf(RemoteSources.localChannels(ctx)) }
    var newChannel by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var cleanDialog by remember { mutableStateOf(false) }
    val warpEndpoints = remember { RemoteSources.warpEndpoints(ctx) }
    var subList by remember { mutableStateOf(RemoteSources.subscriptions(ctx)) }
    fun reload() { channels = RemoteSources.telegramChannels(ctx); local = RemoteSources.localChannels(ctx); subList = RemoteSources.subscriptions(ctx) }
    LaunchedEffect(Unit) { if (RemoteSources.refresh(ctx)) reload() }
    var busyUrl by remember { mutableStateOf<String?>(null) }
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("رایگان", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        Text("چند روش رایگان برای پیدا کردن اتصال؛ هرکدام جدا کار می‌کنند. نتیجه‌ها در بخش «سرورها» یا «اشتراک‌ها» ذخیره می‌شوند.", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))

        FreeMethod(Icons.Rounded.Search, "۱) اسکن کانفیگ رایگان", "از ده‌ها لیست عمومی (ایرانی و جهانی) کانفیگ می‌گیرد، تست می‌کند و فقط سالم‌ها را نگه می‌دارد.", "شروع اسکن") {
            scanTitle = "اسکن لیست‌های عمومی"; scanSource = RemoteSources.listSources(ctx)
        }
        FreeMethod(Icons.Rounded.Send, "۲) کانال‌های تلگرام", "کانفیگ‌های تازهٔ کانال‌های عمومی تلگرام را از طریق t.me/s می‌خواند؛ نیازی به نصب تلگرام نیست.", "اسکن کانال‌ها") {
            scanTitle = "اسکن کانال‌های تلگرام"; scanSource = RemoteSources.telegramUrls(ctx)
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Text("کانال‌های تلگرام (${channels.size})", color = TextHi, fontWeight = FontWeight.SemiBold)
            Text(
                if (RemoteSources.hasRemote) "لیست از فایل telegram-channels.txt در گیت‌هاب هم به‌روز می‌شود؛ بدون آپدیت برنامه برای همه اعمال می‌شود. اگر آن فایل خالی باشد یا خطی به اسم All test داشته باشد، کانال‌های پیش‌فرض هم استفاده می‌شوند."
                else "لیست آنلاین فقط در نسخه‌های ساخته‌شده توسط GitHub Actions فعال است.",
                color = TextLo, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            var tgProxy by remember { mutableStateOf(RemoteSources.telegramProxy(ctx)) }
            NovaField(tgProxy, { tgProxy = it; RemoteSources.setTelegramProxy(ctx, it) }, "آدرس Worker تلگرام (اختیاری)", hint = "https://novax-tg.xxx.workers.dev؛ برای عبور از فیلتر t.me")
            Spacer(Modifier.height(8.dp))
            NovaField(newChannel, { newChannel = it }, "افزودن کانال", hint = "@name یا لینک t.me/name را بچسبان")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NovaChip("افزودن", true) {
                    if (RemoteSources.addLocalChannel(ctx, newChannel)) { newChannel = ""; reload(); toast("کانال اضافه شد") }
                    else toast("نام کانال معتبر نیست")
                }
                if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                else NovaChip("به‌روزرسانی لیست آنلاین", false) {
                    scope.launch { refreshing = true; toast(if (RemoteSources.refresh(ctx)) "لیست به‌روز شد" else "دریافت لیست آنلاین ممکن نشد"); reload(); refreshing = false }
                }
            }
            if (local.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("کانال‌های خودت (برای حذف لمس کن)", color = TextLo, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    local.forEach { ch -> NovaChip("$ch ✕", false) { RemoteSources.removeLocalChannel(ctx, ch); reload() } }
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Link)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("۳) اشتراک‌های رایگان آماده", color = TextHi, fontWeight = FontWeight.SemiBold)
                    Text("با یک لمس به بخش اشتراک‌ها اضافه می‌شوند و خودکار به‌روز می‌شوند.", color = TextLo, fontSize = 12.sp)
                }
                IconButton(onClick = { subsOpen = !subsOpen }) {
                    Icon(if (subsOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Cyan)
                }
            }
            if (subsOpen) subList.forEach { (name, url) ->
                val added = subs.any { it.url == url }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (busyUrl == url) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                    else NovaChip(if (added) "اضافه شده ✓" else "افزودن", !added) {
                        if (busyUrl != null) return@NovaChip
                        scope.launch {
                            busyUrl = url
                            try {
                                val (sub, isNew) = Store.addFreeSubscription(name, url)
                                val n = Store.refreshSub(sub)
                                toast(if (n > 0) "$n سرور از «$name» دریافت شد" else "سروری پیدا نشد")
                                if (isNew && n > 0) onOpenServers()
                            } catch (_: Exception) { toast("دریافت ناموفق بود؛ اینترنت را بررسی کن") }
                            busyUrl = null
                        }
                    }
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Cloud)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("۴) Cloudflare WARP", color = TextHi, fontWeight = FontWeight.SemiBold)
                    Text("یک اکانت رایگان WARP می‌سازد و به‌صورت سرور WireGuard اضافه می‌کند. اگر وصل نشد، آی‌پی دیگری را امتحان کن.", color = TextLo, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            ChipRow(listOf("خودکار (بهترین)") + warpEndpoints.map { it.substringBefore(":") + ":" + it.substringAfter(":") }, warpEp) { warpEp = it }
            Spacer(Modifier.height(8.dp))
            NovaField(warpIp, { warpIp = it }, "آی‌پی دلخواه (اختیاری)", hint = "مثلاً آی‌پی تمیز کلودفلر؛ پورت نزنی همهٔ پورت‌ها تست می‌شود")
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (warpBusy) CircularProgressIndicator(Modifier.size(22.dp), color = Cyan, strokeWidth = 2.dp)
                else NovaChip("ساخت و افزودن WARP", true) {
                    scope.launch {
                        warpBusy = true
                        try {
                            val custom = warpIp.trim()
                            val eps = when {
                                custom.isNotEmpty() && custom.contains(":") -> listOf(custom)
                                custom.isNotEmpty() -> listOf(2408, 500, 4500, 854, 1701, 3138, 8854).map { "$custom:$it" }
                                warpEp == 0 -> warpEndpoints
                                else -> listOf(warpEndpoints[warpEp - 1])
                            }
                            val (n, ep) = Store.addWarp(eps)
                            toast(if (n > 0) "WARP اضافه شد ($ep)؛ در سرورها انتخابش کن" else "قبلاً اضافه شده")
                            if (n > 0) onOpenServers()
                        } catch (e: Exception) { toast("ساخت WARP ناموفق بود: ${e.message ?: "خطا"}") }
                        warpBusy = false
                    }
                }
            }
        }
        FreeMethod(Icons.Rounded.Public, "۵) اسکنر آی‌پی تمیز Cloudflare", "آی‌پی‌های کلودفلر را از شبکهٔ خودت تست می‌کند و بهترین را به‌عنوان «آی‌پی تمیز» در تنظیمات می‌گذارد. فقط برای کانفیگ‌های پشت Cloudflare اثر دارد.", "شروع اسکن آی‌پی") {
            cleanDialog = true
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Dns)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("۶) DNS ضدتحریم", color = TextHi, fontWeight = FontWeight.SemiBold)
                    Text("رایگان؛ سایت‌های تحریمی (گیت‌هاب، گوگل‌پلی و...) را بدون VPN هم باز می‌کند. با یک لمس اعمال می‌شود.", color = TextLo, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("شکن" to "178.22.122.100", "۴۰۳" to "10.202.10.202", "الکترو" to "78.157.42.100", "رادار" to "10.202.10.10", "بگذر" to "185.55.226.26").forEach { (n, ip) ->
                    NovaChip(if (st.domesticDns == ip) "$n ✓" else n, st.domesticDns == ip) {
                        Store.updateSettings { it.copy(domesticDns = ip) }; toast("DNS روی $n تنظیم شد")
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (cleanDialog) CleanIpDialog { cleanDialog = false }
    scanSource?.let { src -> FreeScanDialog(scanTitle, src, onOpenServers) { scanSource = null } }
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
                Text("این کانفیگ‌ها توسط ما رد یا تأیید نمی‌شوند.", color = Amber, fontSize = 13.sp)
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
