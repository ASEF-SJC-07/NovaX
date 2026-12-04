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
                        if (busySub == sub.id) CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                        else IconButton(onClick = { refresh(sub) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Refresh, stringResource(R.string.update_subscription), tint = Cyan) }
                        IconButton(onClick = { Store.deleteSub(sub.id) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Rose) }
                    }
                    if (expanded) {
                        val subProfiles = shown.filter { it.subId == sub.id }
                        if (subProfiles.isEmpty()) Text(stringResource(R.string.no_subscription_nodes), color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                        else subProfiles.forEach { p ->
                            ServerRow(p, selected = (sel ?: profiles.firstOrNull()?.id) == p.id, ping = pings[p.id], isBridge = st.bridgeLink.trim() == p.link)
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
                        ServerRow(p, selected = (sel ?: profiles.firstOrNull()?.id) == p.id, ping = pings[p.id], isBridge = st.bridgeLink.trim() == p.link)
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
        var running by remember { mutableStateOf(false) }
        var freeJob by remember { mutableStateOf<Job?>(null) }
        var liveFound by remember { mutableStateOf(0) }
        val freeCount = remember(profiles, subs) {
            profiles.count { p ->
                subs.any { s -> s.id == p.subId && s.url == app.novax.client.data.FreeConfigs.SUB_URL }
            }
        }
        LaunchedEffect(freeCount, running) {
            if (running) liveFound = freeCount
        }
        AlertDialog(
            onDismissRequest = {
                if (running) {
                    freeJob?.cancel()
                    running = false
                    freeJob = null
                } else {
                    freeDialog = false
                }
            },
            containerColor = Color(0xFF141A2E),
            title = { Text(stringResource(R.string.free_configs), color = TextHi) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.free_intro), color = TextLo, fontSize = 13.sp)
                    Text(stringResource(R.string.free_warning), color = Amber, fontSize = 13.sp)
                    if (running) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = Cyan, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(status.ifBlank { "..." }, color = TextHi, fontSize = 13.sp)
                        }
                        if (liveFound > 0) {
                            Text(
                                stringResource(R.string.free_added_n, liveFound),
                                color = Mint,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (running) {
                    TextButton(onClick = {
                        freeJob?.cancel()
                        running = false
                        freeJob = null
                        toast(
                            if (liveFound > 0) ctx.getString(R.string.free_added_n, liveFound)
                            else ctx.getString(R.string.free_none)
                        )
                    }) { Text(stringResource(R.string.cancel), color = Rose) }
                } else {
                    TextButton(onClick = {
                        running = true
                        liveFound = 0
                        freeJob = scope.launch {
                            val n = try {
                                Store.refreshFree()
                            } catch (_: kotlinx.coroutines.CancellationException) {
                                liveFound
                            } catch (_: Exception) {
                                0
                            }
                            running = false
                            freeJob = null
                            freeDialog = false
                            toast(
                                if (n > 0) ctx.getString(R.string.free_added_n, n)
                                else ctx.getString(R.string.free_none)
                            )
                        }
                    }) { Text(stringResource(R.string.free_start), color = Cyan) }
                }
            },
            dismissButton = {
                if (!running) {
                    TextButton(onClick = { freeDialog = false }) {
                        Text(stringResource(R.string.cancel), color = TextLo)
                    }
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
                    if (parsed.isEmpty()) toast(ctx.getString(R.string.nothing_imported))
                    else {
                        val withName = if (name.isNotBlank()) parsed.map { it.copy(name = name.trim()) } else parsed
                        toastImport(Store.addProfiles(withName))
                        wgDialog = false
                    }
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
                    if (url.isBlank()) return@TextButton
                    val s = Store.addSub(name, url)
                    subDialog = false
                    refresh(s)
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { subDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}

@Composable
private fun ServerRow(p: Profile, selected: Boolean, ping: Long?, isBridge: Boolean) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(p.name) }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Accent.copy(alpha = 0.15f) else Color.Transparent)
            .clickable { Store.select(p.id) }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = { Store.select(p.id) }, colors = RadioButtonDefaults.colors(selectedColor = Cyan))
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, color = TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (isBridge) {
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.bridge_badge), color = Amber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text("${p.type.uppercase()} · ${p.address}:${p.port}", color = TextLo, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            ping == null -> {}
            ping < 0 -> Text("—", color = Rose, fontSize = 12.sp)
            else -> Text("${ping}ms", color = if (ping < 200) Mint else if (ping < 500) Amber else Rose, fontSize = 12.sp)
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.MoreVert, null, tint = TextLo)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.copy_link)) }, onClick = {
                    menu = false; clipboard.setText(AnnotatedString(p.link)); Toast.makeText(ctx, ctx.getString(R.string.copied), Toast.LENGTH_SHORT).show()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; newName = p.name; rename = true })
                DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, onClick = { menu = false; Store.duplicateProfile(p.id) })
                DropdownMenuItem(
                    text = { Text(stringResource(if (isBridge) R.string.unset_bridge else R.string.set_bridge)) },
                    onClick = {
                        menu = false
                        Store.updateSettings { it.copy(bridgeLink = if (isBridge) "" else p.link, bridgeOn = !isBridge || it.bridgeOn) }
                    })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Rose) }, onClick = { menu = false; Store.deleteProfile(p.id) })
            }
        }
    }

    if (rename) {
        AlertDialog(
            onDismissRequest = { rename = false },
            containerColor = Color(0xFF141A2E),
            title = { Text(stringResource(R.string.rename), color = TextHi) },
            text = { NovaField(newName, { newName = it }, stringResource(R.string.sub_name)) },
            confirmButton = {
                TextButton(onClick = {
                    if (newName.isNotBlank()) Store.renameProfile(p.id, newName.trim())
                    rename = false
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}
