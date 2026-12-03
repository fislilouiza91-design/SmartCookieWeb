package com.nexa.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.VpnService
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import ca.psiphon.PsiphonTunnel
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class PsiphonService : VpnService(), PsiphonTunnel.HostService, VpnManager.VpnServiceBuilderProvider {
    companion object {
        const val ACTION_START = "com.nexa.vpn.START"
        const val ACTION_STOP = "com.nexa.vpn.STOP"
        const val EXTRA_REGION = "region"
        const val ACTION_STATE = "com.nexa.vpn.STATE"
        const val EXTRA_STATE = "state"
        const val EXTRA_DETAIL = "detail"
        private const val CHANNEL_ID = "nexa_tunnel"
        private const val NOTIFICATION_ID = 41
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val stopping = AtomicBoolean(false)
    private val vpnManager = VpnManager.getInstance()
    @Volatile private var tunnel: PsiphonTunnel? = null
    @Volatile private var selectedRegion: String = ""

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopping.set(true)
                executor.execute {
                    runCatching { tunnel?.stop() }
                    tunnel = null
                    vpnManager.vpnTeardown()
                    vpnManager.unregisterHostService()
                    broadcast("DISCONNECTED", "Tunnel stopped")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_START -> {
                if (tunnel == null) {
                    selectedRegion = intent.getStringExtra(EXTRA_REGION).orEmpty()
                    stopping.set(false)
                    startForeground(NOTIFICATION_ID, notification("Starting secure tunnel…"))
                    broadcast("CONNECTING", "Starting Psiphon")
                    executor.execute { startTunnel() }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startTunnel() {
        try {
            vpnManager.registerHostService(this)
            vpnManager.vpnEstablish()
            val instance = PsiphonTunnel.newPsiphonTunnel(this)
            tunnel = instance
            instance.setVpnMode(true)
            instance.startTunneling("")
        } catch (e: Exception) {
            Log.e("NexaVPN", "Psiphon startup failed", e)
            broadcast("ERROR", e.message ?: "Unable to start Psiphon")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun getContext() = this

    override fun getPsiphonConfig(): String {
        val root = File(filesDir, "psiphon-data").apply { mkdirs() }
        return JSONObject().apply {
            put("DataRootDirectory", root.absolutePath)
            put("LocalHttpProxyPort", 0)
            put("LocalSocksProxyPort", 0)
            put("EmitBytesTransferred", true)
            put("EgressRegion", selectedRegion)
            put("DisableTimeouts", false)
        }.toString()
    }

    override fun bindToDevice(fileDescriptor: Long) {
        if (!protect(fileDescriptor.toInt())) throw IllegalStateException("Unable to protect Psiphon transport socket")
    }

    override fun vpnServiceBuilder(): VpnService.Builder =
        Builder().setSession("Nexa VPN").setMtu(1500)

    override fun onDiagnosticMessage(message: String) {
        Log.i("NexaVPN/Psiphon", message)
    }

    override fun onConnecting() {
        broadcast("CONNECTING", "Negotiating Psiphon connection")
        updateNotification("Connecting to Psiphon network…")
    }

    override fun onConnected() {
        vpnManager.routeThroughTunnel(tunnel?.localSocksProxyPort ?: 0)
        broadcast("CONNECTED", "Psiphon VPN connected")
        updateNotification("Psiphon VPN connected")
    }

    override fun onConnectedServerRegion(region: String) {
        broadcast("CONNECTED", "Connected through $region")
    }

    override fun onAvailableEgressRegions(regions: MutableList<String>) {
        broadcast("REGIONS", regions.joinToString(","))
    }

    override fun onBytesTransferred(sent: Long, received: Long) {
        broadcast("CONNECTED", "↑ $sent B  ↓ $received B")
    }

    override fun onStartedWaitingForNetworkConnectivity() {
        broadcast("WAITING", "Waiting for network")
    }

    override fun onStoppedWaitingForNetworkConnectivity() {
        broadcast("CONNECTING", "Network available; reconnecting")
    }

    private fun broadcast(state: String, detail: String) {
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName)
            .putExtra(EXTRA_STATE, state).putExtra(EXTRA_DETAIL, detail))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "Nexa connection", NotificationManager.IMPORTANCE_LOW
            ))
        }
    }

    private fun notification(message: String): Notification {
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Nexa VPN")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Nexa VPN").setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setOngoing(true).build()
        }
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(message))
    }

    override fun onRevoke() {
        stopping.set(true)
        executor.execute {
            runCatching { tunnel?.stop() }
            tunnel = null
            vpnManager.vpnTeardown()
            vpnManager.unregisterHostService()
            broadcast("DISCONNECTED", "VPN permission revoked")
            stopSelf()
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        stopping.set(true)
        runCatching { vpnManager.vpnTeardown(); vpnManager.unregisterHostService() }
        executor.execute { runCatching { tunnel?.stop() }; tunnel = null }
        executor.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
