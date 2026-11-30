package app.novax.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.BuildConfig
import app.novax.client.R
import app.novax.client.core.AppSettings
import app.novax.client.core.CoreBridge
import app.novax.client.data.Store

private val FINGERPRINTS = listOf("chrome", "firefox", "safari", "ios", "android", "edge", "random", "randomized")
private val DNS_PRESETS = listOf(
    "Cloudflare" to "https://1.1.1.1/dns-query",
    "Google" to "https://8.8.8.8/dns-query",
    "Quad9" to "https://9.9.9.9/dns-query",
    "AdGuard" to "https://94.140.14.14/dns-query",
)

@Composable
fun SettingsScreen(onPickApps: () -> Unit) {
    val st by Store.settings.collectAsStateWithLifecycle()
    fun upd(f: (AppSettings) -> AppSettings) = Store.updateSettings(f)

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.settings), color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))

        SectionCard(R.string.sec_cf, Icons.Rounded.Cloud) {
            SwitchRow(stringResource(R.string.fragment), stringResource(R.string.fragment_desc), st.fragment) { v -> upd { it.copy(fragment = v) } }
            AnimatedVisibility(st.fragment) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaField(st.fragPackets, { v -> upd { it.copy(fragPackets = v) } }, stringResource(R.string.frag_packets), Modifier.weight(1.2f))
                    NovaField(st.fragLength, { v -> upd { it.copy(fragLength = v) } }, stringResource(R.string.frag_length), Modifier.weight(1f))
                    NovaField(st.fragInterval, { v -> upd { it.copy(fragInterval = v) } }, stringResource(R.string.frag_interval), Modifier.weight(1f))
                }
            }
            NovaField(st.cleanIp, { v -> upd { it.copy(cleanIp = v) } }, stringResource(R.string.clean_ip), hint = stringResource(R.string.clean_ip_hint))
            NovaField(st.sniOverride, { v -> upd { it.copy(sniOverride = v) } }, stringResource(R.string.sni_override))
            Text(stringResource(R.string.fingerprint), color = TextLo, fontSize = 12.sp)
            ChipRow(FINGERPRINTS, FINGERPRINTS.indexOf(st.fingerprint)) { i -> upd { it.copy(fingerprint = FINGERPRINTS[i]) } }
            SwitchRow(stringResource(R.string.allow_insecure), null, st.allowInsecure) { v -> upd { it.copy(allowInsecure = v) } }
        }

        SectionCard(R.string.sec_tunnel, Icons.Rounded.Lan) {
            NovaField(st.mtu.toString(), { v -> v.toIntOrNull()?.let { m -> upd { it.copy(mtu = m.coerceIn(576, 9000)) } } },
                stringResource(R.string.mtu), number = true)
            SwitchRow(stringResource(R.string.ipv6), null, st.ipv6) { v -> upd { it.copy(ipv6 = v) } }
            SwitchRow(stringResource(R.string.mux), null, st.mux) { v -> upd { it.copy(mux = v) } }
            Text(stringResource(R.string.remote_dns), color = TextLo, fontSize = 12.sp)
            ChipRow(DNS_PRESETS.map { it.first }, DNS_PRESETS.indexOfFirst { it.second == st.remoteDns }) { i ->
                upd { it.copy(remoteDns = DNS_PRESETS[i].second) }
            }
            NovaField(st.remoteDns, { v -> upd { it.copy(remoteDns = v) } }, "DoH URL")
        }

        SectionCard(R.string.sec_routing, Icons.Rounded.AltRoute) {
            SwitchRow(stringResource(R.string.bypass_lan), null, st.bypassLan) { v -> upd { it.copy(bypassLan = v) } }
            SwitchRow(stringResource(R.string.bypass_iran), stringResource(R.string.bypass_iran_desc), st.bypassIran) { v -> upd { it.copy(bypassIran = v) } }
            Text(stringResource(R.string.per_app), color = TextLo, fontSize = 12.sp)
            val modes = listOf(R.string.per_app_off, R.string.per_app_only, R.string.per_app_bypass).map { stringResource(it) }
            ChipRow(modes, st.perAppMode) { i -> upd { it.copy(perAppMode = i) } }
            AnimatedVisibility(st.perAppMode != 0) {
                NovaChip(stringResource(R.string.choose_apps, st.apps.size), true, onPickApps)
            }
        }

        SectionCard(R.string.sec_about, Icons.Rounded.Info) {
            val core = remember { CoreBridge.version() }
            Text("NovaX ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = TextHi)
            Text("${stringResource(R.string.core_version)}: $core", color = TextLo, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
    }
}
