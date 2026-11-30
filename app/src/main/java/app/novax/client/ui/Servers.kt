package app.novax.client.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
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
import app.novax.client.core.Profile
import app.novax.client.data.Store
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch

class PortraitCaptureActivity : com.journeyapps.barcodescanner.CaptureActivity()

@Composable
fun ServersScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val profiles by Store.profiles.collectAsStateWithLifecycle()
    val subs by Store.subs.collectAsStateWithLifecycle()
    val sel by Store.selectedId.collectAsStateWithLifecycle()
    val pings by Store.pings.collectAsStateWithLifecycle()
    val st by Store.settings.collectAsStateWithLifecycle()
    val shown = remember(profiles, pings, st.sortByPing) { Store.sortedProfiles(profiles, pings, st.sortByPing) }
    var menu by remember { mutableStateOf(false) }
    var subDialog by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var busySub by remember { mutableStateOf<String?>(null) }
    var busyAll by remember { mutableStateOf(false) }
    val expandedSubs = remember { mutableStateMapOf<String, Boolean>() }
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
                        Modifier.fillMaxWidth().clickable { expandedSubs[sub.id] = !expanded }.padding(vertical = 4.dp),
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
                    if (url.isNotBlank()) refresh(Store.addSub(name, url))
                    subDialog = false
                }) { Text(stringResource(R.string.save), color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { subDialog = false }) { Text(stringResource(R.string.cancel), color = TextLo) } },
        )
    }
}

@Composable
private fun ServerRow(p: Profile, selected: Boolean, ping: Long?, isBridge: Boolean) {
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    GlassCard(
        Modifier.fillMaxWidth(),
        onClick = { Store.select(p.id) },
        borderBrush = if (selected) Accent else null,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(protoColor(p.type).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { Text(p.type.take(2).uppercase(), color = protoColor(p.type), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = TextHi, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${p.type} · ${p.address}:${p.port}", color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isBridge) Text(stringResource(R.string.bridge_badge), color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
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
