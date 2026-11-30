package app.novax.client.vpn

import android.content.Intent
import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.novax.client.MainActivity
import app.novax.client.core.VpnState
import app.novax.client.data.Store
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/** Quick-settings tile: one tap connect / disconnect from the notification shade. */
class NovaTile : TileService() {
    private var job: Job? = null

    override fun onStartListening() {
        job = CoroutineScope(Dispatchers.Main).launch { Store.vpn.collectLatest { update(it) } }
    }

    override fun onStopListening() { job?.cancel(); job = null }

    private fun update(s: VpnState) {
        val t = qsTile ?: return
        t.state = when (s) { is VpnState.Connected, is VpnState.Connecting -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        t.updateTile()
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        when (Store.vpn.value) {
            is VpnState.Connected, is VpnState.Connecting -> NovaVpnService.stop(this)
            else -> {
                if (VpnService.prepare(this) == null && Store.selectedProfile() != null) NovaVpnService.start(this)
                else {
                    val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 2, i, android.app.PendingIntent.FLAG_IMMUTABLE))
                    } else startActivityAndCollapse(i)
                }
            }
        }
    }
}
