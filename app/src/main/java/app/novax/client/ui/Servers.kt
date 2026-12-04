package app.novax.client.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.R
import app.novax.client.core.LinkParser
import app.novax.client.core.Profile
import app.novax.client.data.Store
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

class PortraitCaptureActivity : com.journeyapps.barcodescanner.CaptureActivity()

@Composable
fun ServersScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val profiles by Store.profiles.collectAsStateWithLifecycle()
    val subs by Store.subs.collectAsStateWithLifecycle()
    val expandedSubs by Store.expandedSubs.collectAsStateWithLifecycle()
    val sel by Store.selectedId.collectAsStateWithLifecycle()
    val pings by Store.pings.collectAsStateWithLifecycle()
    val st by Store.settings.collectAsStateWithLifecycle()
    val shown = remember(profiles, pings, st.sortByPing) { Store.sortedProfiles(profiles, pings, st.sortByPing) }
    var menu by remember { mutableStateOf(false) }
    var subDialog by remember { mutableStateOf(false) }
    var wgDialog by remember { mutableStateOf(false) }
    var freeDialog by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var busySub by remember { mutableStateOf<String?>(null) }
    var busyAll by remember { mutableStateOf(false) }
    var busyPingSub by remember { mutableStateOf<String?>(null) }
    var busyPingOne by remember { mutableStateOf<String?>(null) }
    var configExpanded by remember { mutableStateOf(true) }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    fun toastImport(n: Int) =
        toast(if (n > 0) ctx.getString(R.string.imported_n, n) else ctx.getString(R.string.nothing_imported))

    fun refresh(sub: app.novax.client.core.Subscription) {
        scope.launch {
            busySub = sub.id
            try {
                val n = Store.refreshSub(sub)
                toast(if (n > 0) ctx.getString(R.string.updated_n, n) else ctx.getString(R.string.nothing_imported))
            } catch (e: Exception) { toast(ctx.getString(R.string.update_failed)) }
            busySub = null
        }
    }

    fun pingSub(subId: String) {
        if (busyPingSub != null || testing) return
        scope.launch {
            busyPingSub = subId
            try { Store.pingSub(subId) } catch (_: Exception) { }
            busyPingSub = null
        }
    }

    fun pingOne(profileId: String) {
        if (busyPingOne == profileId) return
        scope.launch {
            busyPingOne = profileId
            try { Store.pingOne(profileId) } catch (_: Exception) { }
            busyPingOne = null
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { r ->
        val c = r.contents
        if (c != null) toastImport(Store.importText(c))
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readBytes()
                    if (bytes.size > 2_000_000) "" else String(bytes, Charsets.UTF_8)
                }
            }.getOrNull()
            if (text.isNullOrBlank()) toast(ctx.getString(R.string.nothing_imported))
            else toastImport(Store.importText(text.removePrefix("\uFEFF")))
        }
    }

    fun paste() {
        val text = clipboard.getText()?.text
        if (text.isNullOrBlank()) { toast(ctx.getString(R.string.clipboard_empty)); return }
        val t = text.trim()
        if (t.startsWith("http", true) && !t.contains('\n') && !t.contains(' ')) {
            refresh(Store.addSub("", t))
        } else toastImport(Store.importText(t))
    }

    fun refreshAll() {
        if (busyAll) return
        scope.launch {
            busyAll = true
            var failed = 0
            try {
                subs.forEach { sub ->
                    busySub = sub.id
                    try { Store.refreshSub(sub) } catch (_: Exception) { failed++ }
                }
                toast(ctx.getString(if (failed == 0) R.string.update_all_done else R.string.update_failed))
            } finally {
                busySub = null
                busyAll = false
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.servers), color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { refreshAll() }, enabled = subs.isNotEmpty() && !busyAll) {
                if (busyAll) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Refresh, stringResource(R.string.update_all), tint = if (subs.isNotEmpty()) Cyan else TextLo)
            }
            IconButton(onClick = {
                if (!testing) scope.launch {
                    testing = true
                    try {
                        Store.pings.value = emptyMap()
                        Store.pingAll()
                    } catch (_: Exception) {
                        toast("Server test failed. Check your connection and try again.")
                    } finally {
                        testing = false
                    }
                }
            }) {
                if (testing) CircularProgressIndicator(Modifier.size(22.dp), color = Cyan, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Speed, stringResource(R.string.test_all), tint = Cyan)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.Add, null, tint = TextHi) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.free_configs), color = Mint) },
                        leadingIcon = { Icon(Icons.Rounded.CardGiftcard, null, tint = Mint) },
                        onClick = { menu = false; freeDialog = true })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.paste_clipboard)) },
                        leadingIcon = { Icon(Icons.Rounded.ContentPaste, null) },
                        onClick = { menu = false; paste() })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scan_qr)) },
                        leadingIcon = { Icon(Icons.Rounded.QrCodeScanner, null) },
                        onClick = {
                            menu = false
                            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("").setBeepEnabled(false).setOrientationLocked(false)
                                .setCaptureActivity(PortraitCaptureActivity::class.java))
                        })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.import_file)) },
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                        onClick = { menu = false; filePicker.launch(arrayOf("*/*")) })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.add_wireguard)) },
                        leadingIcon = { Icon(Icons.Rounded.VpnKey, null) },
                        onClick = { menu = false; wgDialog = true })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.add_subscription)) },
                        leadingIcon = { Icon(Icons.Rounded.Link, null) },
                        onClick = { menu = false; subDialog = true })
                    DropdownMenuItem(
                        text = { Text(stringResource(if (st.sortByPing) R.string.sort_original else R.string.sort_ping)) },
                        leadingIcon = { Icon(Icons.Rounded.Sort, null) },
                        onClick = { menu = false; Store.updateSettings { it.copy(sortByPing = !it.sortByPing) } })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.select_best)) },
                        leadingIcon = { Icon(Icons.Rounded.Star, null) },
                        onClick = { menu = false; Store.bestProfile()?.let { Store.select(it.id) } ?: toast(ctx.getString(R.string.test_first)) })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete_failed)) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) },
                        onClick = { menu = false; toast(ctx.getString(R.string.deleted_n, Store.deleteFailed())) })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.export_all)) },
                        leadingIcon = { Icon(Icons.Rounded.IosShare, null) },
                        onClick = { menu = false; clipboard.setText(AnnotatedString(Store.exportAll())); toast(ctx.getString(R.string.copied)) })
                }
            }
        }
        Text(stringResource(R.string.ping_note), color = TextLo, fontSize = 11.sp, modifier = Modifier.padding(start = 20.dp))

        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(subs, key = { "subscription-${it.id}" }) { sub ->
                val expanded = expandedSubs[sub.id] ?: true
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { Store.setSubscriptionExpanded(sub.id, !expanded) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Violet)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.Link, null, tint = Violet, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(sub.name, color = TextHi, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${shown.count { it.subId == sub.id }}", color = TextLo, fontSize = 11.sp)
                        if (busyPingSub == sub.id) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                        else IconButton(onClick = { pingSub(sub.id) }, modifier = Modifier.size(36.dp), enabled = busyPingSub == null && !testing) {
                            Icon(Icons.Rounded.Speed, stringResource(R.string.test_all), tint = Cyan)
                        }
                        if (busySub == sub.id) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                        else IconButton(onClick = { refresh(sub) }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Refresh, stringResource(R.string.update_subscription), tint = Cyan)
                        }
                        var subMenu by remember(sub.id) { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { subMenu = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.MoreVert, null, tint = TextLo)
                            }
                            DropdownMenu(expanded = subMenu, onDismissRequest = { subMenu = false }) {
                                if (sub.url != "novax://free") {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.copy_sub_link)) },
                                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                        onClick = {
                                            subMenu = false
                                            clipboard.setText(AnnotatedString(sub.url))
                                            toast(ctx.getString(R.string.copied))
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.delete), color = Rose) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Rose) },
                                    onClick = { subMenu = false; Store.deleteSub(sub.id) },
                                )
                            }
                        }
                    }
                    if (expanded) {
                        val subProfiles = shown.filter { it.subId == sub.id }
                        if (subProfiles.isEmpty()) Text(stringResource(R.string.no_subscription_nodes), color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                        else subProfiles.forEach { p ->
                            ServerRow(p, selected = (sel ?: profiles.firstOrNull()?.id) == p.id, ping = pings[p.id], isBridge = st.bridgeLink.trim() == p.link, busyPing = busyPingOne == p.id, onPing = { pingOne(p.id) })
                        }
                    }
                }
            }
            val localProfiles = shown.filter { it.subId == null }
            if (localProfiles.isNotEmpty()) item(key = "local-config") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clickable { configExpanded = !configExpanded }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (configExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Cyan)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Rounded.FolderOpen, null, tint = Cyan)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.local_config_group), color = TextHi, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text("${localProfiles.size}", color = TextLo, fontSize = 11.sp)
                    }
                    if (configExpanded) localProfiles.forEach { p ->
                        ServerRow(p, selected = (sel ?: profiles.firstOrNull()?.id) == p.id, ping = pings[p.id], isBridge = st.bridgeLink.trim() == p.link, busyPing = busyPingOne == p.id, onPing = { pingOne(p.id) })
                    }
                }
            }
            if (profiles.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 56.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(84.dp).clip(RoundedCornerShape(28.dp)).background(Accent), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Dns, null, tint = Color.White, modifier = Modifier.size(40.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(stringResource(R.string.empty_title), color = TextHi, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.empty_hint), color = TextLo, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    NovaChip(stringResource(R.string.paste_clipboard), true) { paste() }
                }
            }
        }
    }

    if (freeDialog) {
        val status by Store.freeStatus.collectAsStateWithLifecycle()
        val found by Store.freeFound.collectAsStateWithLifecycle()
        var running by remember { mutableStateOf(false) }
        var canceling by remember { mutableStateOf(false) }
        var freeJob by remember { mutableStateOf<Job?>(null) }
        AlertDialog(
            onDismissRequest = { if (!running) freeDialog = false },
            containerColor = Color(0xFF141A2E),
            title = { Text(stringResource(R.string.free_configs), color = TextHi) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.free_intro), color = TextLo, fontSize = 13.sp)
                    Text(stringResource(R.string.free_warning), color = Amber, fontSize = 13.sp)
                    if (running || canceling) {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Text(if (canceling) "در حال لغو؛ کمی صبر کن…" else status.ifBlank { "در حال آماده‌سازی منابع…" }, color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Mint,
                                trackColor = Color.White.copy(alpha = 0.10f),
                            )
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("کانفیگ سالم پیدا شده", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text(found.size.toString(), color = Mint, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("موارد پیدا‌شده هنوز ذخیره نشده‌اند؛ خودت انتخاب می‌کنی اضافه شوند یا دور ریخته شوند.", color = TextLo, fontSize = 11.sp)
                        }
                    } else if (found.isNotEmpty()) {
                        Text("${found.size} کانفیگ سالم در نوبت قبلی آمادهٔ افزودن است.", color = Mint, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                if (running || canceling) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !canceling, onClick = {
                            canceling = true
                            val current = freeJob
                            current?.cancel()
                            scope.launch {
                                current?.join()
                                Store.discardFreeBatch()
                                running = false
                                freeJob = null
                                canceling = false
                                freeDialog = false
                                toast("این نوبت لغو شد؛ هیچ کانفیگی اضافه نشد.")
                            }
                        }) { Text("لغو و حذف این نوبت", color = Rose) }
                        TextButton(enabled = !canceling, onClick = {
                            canceling = true
                            val current = freeJob
                            current?.cancel()
                            scope.launch {
                                current?.join()
                                val n = Store.addFreeBatch()
                                running = false
                                freeJob = null
                                canceling = false
                                freeDialog = false
                                toast(if (n > 0) ctx.getString(R.string.free_added_n, n) else ctx.getString(R.string.free_none))
                            }
                        }) { Text("لغو و افزودن (${found.size})", color = Mint) }
                    }
                } else {
                    TextButton(enabled = !canceling, onClick = {
                        Store.discardFreeBatch()
                        running = true
                        freeJob = scope.launch {
                            try {
                                Store.discoverFree()
                                val n = Store.addFreeBatch()
                                toast(if (n > 0) ctx.getString(R.string.free_added_n, n) else ctx.getString(R.string.free_none))
                                freeDialog = false
                            } catch (_: kotlinx.coroutines.CancellationException) {
                                // The staged batch remains available for the green action; red clears it.
                            } catch (e: Exception) {
                                Store.discardFreeBatch()
                                toast("دریافت ناموفق بود: ${e.message ?: "خطای نامشخص"}")
                            } finally {
                                running = false
                                freeJob = null
                            }
                        }
                    }) { Text(stringResource(R.string.free_start), color = Cyan) }
                }
            },
            dismissButton = {
                if (!running && !canceling) {
                    TextButton(onClick = { freeDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) }
                }
            },
        )
    }

    if (wgDialog) {
        var name by remember { mutableStateOf("") }
        var endpoint by remember { mutableStateOf("") }
        var priv by remember { mutableStateOf("") }
        var addr by remember { mutableStateOf("") }
        var pub by remember { mutableStateOf("") }
        var psk by remember { mutableStateOf("") }
        var mtu by remember { mutableStateOf("") }
        var reserved by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { wgDialog = false },
            containerColor = Color(0xFF141A2E),
            title = { Text(stringResource(R.string.add_wireguard), color = TextHi) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NovaField(name, { name = it }, stringResource(R.string.sub_name))
                    NovaField(endpoint, { endpoint = it }, stringResource(R.string.wg_endpoint), hint = "example.com:51820")
                    NovaField(priv, { priv = it }, stringResource(R.string.wg_private_key))
                    NovaField(addr, { addr = it }, stringResource(R.string.wg_address), hint = "172.16.0.2/32, fd00::2/128")
                    NovaField(pub, { pub = it }, stringResource(R.string.wg_public_key))
                    NovaField(psk, { psk = it }, stringResource(R.string.wg_psk))
                    NovaField(mtu, { mtu = it }, "MTU", number = true)
                    NovaField(reserved, { reserved = it }, "Reserved", hint = "1,2,3")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val conf = buildString {
                        appendLine("[Interface]")
                        appendLine("PrivateKey = ${priv.trim()}")
                        appendLine("Address = ${addr.trim()}")
                        if (mtu.isNotBlank()) appendLine("MTU = ${mtu.trim()}")
                        if (reserved.isNotBlank()) appendLine("Reserved = ${reserved.trim()}")
                        appendLine("[Peer]")
                        appendLine("PublicKey = ${pub.trim()}")
                        if (psk.isNotBlank()) appendLine("PresharedKey = ${psk.trim()}")
                        appendLine("Endpoint = ${endpoint.trim()}")
                        appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
                    }
                    val parsed = LinkParser.parseAny(conf)
                    toastImport(Store.addProfiles(parsed))
                    wgDialog = false
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { wgDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }

    if (subDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { subDialog = false },
            containerColor = Color(0xFF141A2E),
            title = { Text(stringResource(R.string.add_subscription), color = TextHi) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NovaField(name, { name = it }, stringResource(R.string.sub_name))
                    NovaField(url, { url = it }, stringResource(R.string.sub_url))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (url.isNotBlank()) {
                        val s = Store.addSub(name, url)
                        refresh(s)
                        subDialog = false
                    }
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { subDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}

@Composable
private fun ServerRow(p: Profile, selected: Boolean, ping: Long?, isBridge: Boolean, busyPing: Boolean = false, onPing: () -> Unit = {}) {
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    GlassCard(
        Modifier.fillMaxWidth(),
        onClick = { Store.select(p.id) },
        borderBrush = if (selected) null else null,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(protoColor(p.type).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { Text(protoLabel(p.type), color = protoColor(p.type), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = TextHi, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(profileSubtitle(p), color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isBridge) Text(stringResource(R.string.bridge_badge), color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            if (busyPing) CircularProgressIndicator(Modifier.size(18.dp), color = Cyan, strokeWidth = 2.dp)
            else IconButton(onClick = onPing, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Speed, stringResource(R.string.test_all), tint = Cyan, modifier = Modifier.size(18.dp))
            }
            PingChip(ping)
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, null, tint = TextLo) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.copy_link)) },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                        onClick = { menu = false; clipboard.setText(AnnotatedString(p.link)) })
                    DropdownMenuItem(
                        text = { Text(stringResource(if (isBridge) R.string.unset_bridge else R.string.set_bridge)) },
                        leadingIcon = { Icon(Icons.Rounded.Hub, null) },
                        onClick = {
                            menu = false
                            Store.updateSettings { if (isBridge) it.copy(bridgeLink = "") else it.copy(bridgeLink = p.link, bridgeOn = true) }
                        })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.rename)) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; rename = true })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.duplicate)) },
                        leadingIcon = { Icon(Icons.Rounded.ControlPointDuplicate, null) },
                        onClick = { menu = false; Store.duplicateProfile(p.id) })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete), color = Rose) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Rose) },
                        onClick = { menu = false; Store.deleteProfile(p.id) })
                }
            }
        }
    }
    if (rename) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            containerColor = Color(0xFF141A2E),
            title = { Text(stringResource(R.string.rename), color = TextHi) },
            text = { NovaField(name, { name = it }, stringResource(R.string.sub_name)) },
            confirmButton = {
                TextButton(onClick = { if (name.isNotBlank()) Store.renameProfile(p.id, name.trim()); rename = false }) {
                    Text(stringResource(R.string.save), color = Cyan)
                }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}
