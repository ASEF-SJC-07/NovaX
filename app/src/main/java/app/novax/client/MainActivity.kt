package app.novax.client

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import app.novax.client.core.VpnState
import app.novax.client.data.Store
import app.novax.client.ui.NovaApp
import app.novax.client.ui.NovaTheme
import app.novax.client.vpn.NovaVpnService

class MainActivity : ComponentActivity() {

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) NovaVpnService.start(this)
        else Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_SHORT).show()
    }
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent { NovaTheme { NovaApp(onToggle = ::toggle) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val data = i?.dataString ?: return
        val n = Store.importText(data)
        Toast.makeText(this, if (n > 0) getString(R.string.imported_n, n) else getString(R.string.nothing_imported), Toast.LENGTH_SHORT).show()
    }

    private fun toggle() {
        when (Store.vpn.value) {
            is VpnState.Connected, is VpnState.Connecting -> NovaVpnService.stop(this)
            else -> {
                if (Store.selectedProfile() == null) {
                    Toast.makeText(this, R.string.no_server, Toast.LENGTH_SHORT).show(); return
                }
                val prep = VpnService.prepare(this)
                if (prep != null) vpnLauncher.launch(prep) else NovaVpnService.start(this)
            }
        }
    }
}
