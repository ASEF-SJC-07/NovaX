package app.novax.client.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier

@Composable
fun NovaApp(onToggle: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showApps by remember { mutableStateOf(false) }
    NovaBackground {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeScreen(onToggle) { tab = 1 }
                    1 -> ServersScreen()
                    else -> SettingsScreen(onPickApps = { showApps = true })
                }
            }
            BottomBar(tab) { tab = it }
        }
        if (showApps) AppPicker { showApps = false }
    }
}
