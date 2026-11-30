package app.novax.client.vpn

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.novax.client.MainActivity
import app.novax.client.R
import app.novax.client.core.*
import app.novax.client.data.Store
import kotlinx.coroutines.*

class NovaVpnService : VpnService() {

    companion object {
        const val ACTION_START = "app.novax.client.START"
        const val ACTION_STOP = "app.novax.client.STOP"
        private const val CH = "novax_vpn"
        private const val NID = 1

        fun start(ctx: Context) = ContextCompat.startForegroundService(
            ctx, Intent(ctx, NovaVpnService::class.java).setAction(ACTION_START))

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, NovaVpnService::class.java).setAction(ACTION_STOP))
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var starting: Job? = null
    private var statsJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutdown(); return START_NOT_STICKY }
        startForegroundCompat(getString(R.string.connecting))
        starting?.cancel()
        starting = scope.launch { connect() }
        return START_NOT_STICKY
    }

    private suspend fun connect() {
        var goFd = -1
        Store.vpn.value = VpnState.Connecting
        try {
            cleanupCore()
            val profile = Store.selectedProfile() ?: error("No server selected")
            val st = Store.settings.value
            CoreBridge.init(applicationContext)
            val cfg = ConfigBuilder.build(profile, st, CoreBridge.assetsDir(this))
            val pfd = buildTun(st) ?: error("VPN permission was revoked")
            tun = pfd
            goFd = pfd.dup().detachFd()          // the core owns (and closes) this duplicate
            currentCoroutineContext().ensureActive()
            CoreBridge.start(cfg, goFd)
            Store.connectedSince.value = System.currentTimeMillis()
            Store.vpn.value = VpnState.Connected
            startStats(profile.name)
        } catch (e: CancellationException) {
            cleanupCore(); throw e
        } catch (e: Throwable) {
            Log.e("NovaX", "connect failed", e)
            if (goFd >= 0) runCatching { ParcelFileDescriptor.adoptFd(goFd).close() }
            cleanupCore()
            Store.vpn.value = VpnState.Error(e.message ?: e.javaClass.simpleName)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildTun(st: AppSettings): ParcelFileDescriptor? {
        val b = Builder().setSession("NovaX").setMtu(st.mtu)
            .addAddress("10.10.14.1", 30).addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1").addDnsServer("8.8.8.8")
        if (st.ipv6) {
            b.addAddress("fd10:14::1", 126).addRoute("::", 0).addDnsServer("2606:4700:4700::1111")
        }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        if (st.perAppMode == 1 && st.apps.isNotEmpty()) {
            st.apps.forEach { runCatching { b.addAllowedApplication(it) } }
        } else {
            if (st.perAppMode == 2) st.apps.forEach { runCatching { b.addDisallowedApplication(it) } }
            // The core's own sockets must never enter the tunnel.
            runCatching { b.addDisallowedApplication(packageName) }
        }
        b.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        return b.establish()
    }

    private fun startStats(name: String) {
        statsJob?.cancel()
        statsJob = scope.launch {
            val uid = Process.myUid()
            var lastRx = TrafficStats.getUidRxBytes(uid)
            var lastTx = TrafficStats.getUidTxBytes(uid)
            var n = 0
            val nm = getSystemService(NotificationManager::class.java)
            while (isActive) {
                delay(1000)
                val rx = TrafficStats.getUidRxBytes(uid); val tx = TrafficStats.getUidTxBytes(uid)
                val up = (tx - lastTx).coerceAtLeast(0); val down = (rx - lastRx).coerceAtLeast(0)
                lastRx = rx; lastTx = tx
                Store.speed.value = up to down
                if (++n % 3 == 0) nm.notify(NID, notif("$name   ↓ ${fmtBytes(down)}/s   ↑ ${fmtBytes(up)}/s"))
            }
        }
    }

    private fun cleanupCore() {
        statsJob?.cancel()
        CoreBridge.stop()
        runCatching { tun?.close() }
        tun = null
    }

    private fun shutdown() {
        starting?.cancel()
        scope.launch {
            cleanupCore()
            Store.speed.value = 0L to 0L
            Store.vpn.value = VpnState.Disconnected
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onRevoke() { shutdown() }

    override fun onDestroy() {
        cleanupCore()
        scope.cancel()
        if (Store.vpn.value !is VpnState.Error) Store.vpn.value = VpnState.Disconnected
        super.onDestroy()
    }

    // ---------- notification ----------
    private fun startForegroundCompat(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "VPN", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, NID, notif(text),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }

    private fun notif(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, NovaVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, getString(R.string.notif_disconnect), stop)
            .build()
    }
}
