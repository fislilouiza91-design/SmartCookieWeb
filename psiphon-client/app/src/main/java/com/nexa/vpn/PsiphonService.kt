package com.nexa.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.VpnService
import android.content.Intent
import android.os.Build
import android.util.Log
import ca.psiphon.PsiphonTunnel
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import javax.net.ssl.HttpsURLConnection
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
    private val verifiedTunnel = AtomicBoolean(false)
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
                verifiedTunnel.set(false)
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
                    verifiedTunnel.set(false)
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
            // Validate network-issued client identity and signed server-list settings
            // before creating a VPN interface. Empty placeholders must never look connected.
            getPsiphonConfig()
            vpnManager.registerHostService(this)
            vpnManager.vpnEstablish()
            val instance = PsiphonTunnel.newPsiphonTunnel(this)
            tunnel = instance
            instance.setVpnMode(true)
            instance.startTunneling("")
        } catch (e: Exception) {
            verifiedTunnel.set(false)
            Log.e("NexaVPN", "Psiphon startup failed", e)
            broadcast("ERROR", e.message ?: "Unable to start Psiphon")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun getContext() = this

    override fun getPsiphonConfig(): String {
        val root = File(filesDir, "psiphon-data").apply { mkdirs() }
        val imported = File(filesDir, "psiphon-config.json")
        val config = if (imported.exists()) {
            runCatching { JSONObject(imported.readText()) }.getOrElse { JSONObject() }
        } else JSONObject()

        // Public Psiphon bootstrap values also used by independent open-source clients.
        // The RSA key authenticates the downloaded server-list; it is not a private key.
        val publicServerListUrl = "https://s3.amazonaws.com//psiphon/web/mjr4-p23r-puwl/server_list_compressed"
        val publicServerListKey = "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVpJfzq/xvL9SBH5rIFnk0RXYEYavax3WS6HOD35eTAqn8AniOwiH+DOkvgSKF2caqk/y1dfq47Pdymtwzp9ikpB1C5OfAysXzBiwVJlCdajBKvBZDerV1cMvRzCKvKwRmvDmHgphQQ7WfXIGbRbmmk6opMBh3roE42KcotLFtqp0RRwLtcBRNtCdsrVsjiI1Lqz/lH+T61sGjSjQ3CHMuZYSQJZo/KrvzgQXpkaCTdbObxHqb6/+i1qaVOfEsvjoiyzTxJADvSytVtcTjijhPEV6XskJVHE1Zgl+7rATr/pDQkw6DPCNBS1+Y6fy7GstZALQXwEDN/qhQI9kWkHijT8ns+i1vGg00Mk/6J75arLhqcodWsdeG/M/moWgqQAnlZAGVtJI1OgeF5fsPpXu4kctOfuZlGjVZXQNW34aOzm8r8S0eVZitPlbhcPiR4gT/aSMz/wd8lZlzZYsje/Jr8u/YtlwjjreZrGRmG8KMOzukV3lLmMppXFMvl4bxv6YFEmIuTsOhbLTwFgh7KYNjodLj/LsqRVfwz31PgWQFTEPICV7GCvgVlPRxnofqKSjgTWI4mxDhBpVcATvaoBl1L/6WLbFvBsoAUBItWwctO2xalKxF5szhGm8lccoc5MZr8kfE0uxMgsxz4er68iCID+rsCAQM="
        fun putDefault(key: String, value: String) {
            if (config.optString(key).isBlank()) config.put(key, value)
        }
        putDefault("ClientVersion", "1")
        putDefault("ClientPlatform", "Android")
        putDefault("PropagationChannelId", "FFFFFFFFFFFFFFFF")
        putDefault("SponsorId", "FFFFFFFFFFFFFFFF")
        putDefault("RemoteServerListSignaturePublicKey", publicServerListKey)

        if (config.optJSONArray("RemoteServerListURLs") == null ||
            config.optJSONArray("RemoteServerListURLs")!!.length() == 0) {
            val encodedUrl = android.util.Base64.encodeToString(
                publicServerListUrl.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP
            )
            config.put("RemoteServerListURLs", JSONArray().put(JSONObject().put("URL", encodedUrl)))
        }

        config.put("DataRootDirectory", root.absolutePath)
        config.put("ClientPlatform", "Android")
        config.put("EgressRegion", selectedRegion)
        config.put("LocalHttpProxyPort", 0)
        config.put("LocalSocksProxyPort", 0)
        config.put("EmitBytesTransferred", true)
        config.put("EmitDiagnosticNotices", true)
        config.put("EmitServerAlerts", true)
        config.put("FrontedMeekCDNScanUseBuiltInSpec", true)
        config.put("InproxyTunnelProtocolPreferProbability", 0.0)
        config.put("InproxyTunnelProtocolSelectionProbability", 0.0)

        // The public bootstrap does not include the optional Inproxy server-entry key.
        // Restrict selection to standard protocols that do not require that key.
        config.put("LimitTunnelProtocols", JSONArray(listOf(
            "SSH", "OSSH", "TLS-OSSH", "UNFRONTED-MEEK-OSSH",
            "UNFRONTED-MEEK-HTTPS-OSSH", "UNFRONTED-MEEK-SESSION-TICKET-OSSH",
            "QUIC-OSSH", "SHADOWSOCKS-OSSH", "FRONTED-MEEK-OSSH",
            "FRONTED-MEEK-CDN-OSSH", "FRONTED-MEEK-HTTP-OSSH",
            "FRONTED-MEEK-CDN-HTTP-OSSH", "FRONTED-MEEK-QUIC-OSSH",
            "FRONTED-MEEK-CDN-QUIC-OSSH"
        )))
        config.put("DisableTimeouts", false)

        val required = listOf("ClientVersion", "PropagationChannelId", "SponsorId",
            "RemoteServerListSignaturePublicKey")
        val missing = required.filter { config.optString(it).isBlank() }
        if (missing.isNotEmpty()) {
            throw IllegalStateException("Psiphon bootstrap configuration is incomplete: " + missing.joinToString())
        }
        return config.toString()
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
        if (stopping.get()) return
        // A Psiphon handshake alone is not proof that Android traffic is routed.
        // Start tun2socks, then make a real HTTPS request through the device VPN route.
        executor.execute {
            try {
                val socksPort = tunnel?.localSocksProxyPort ?: 0
                if (!vpnManager.routeThroughTunnel(socksPort)) {
                    throw IllegalStateException("The tun2socks packet router did not start")
                }
                val exitIp = verifyRoutedInternet()
                verifiedTunnel.set(true)
                broadcast("CONNECTED", "Verified VPN exit IP: $exitIp")
                updateNotification("Connected • exit IP $exitIp")
            } catch (e: Exception) {
                Log.e("NexaVPN", "End-to-end VPN verification failed", e)
                verifiedTunnel.set(false)
                runCatching { tunnel?.stop() }
                tunnel = null
                vpnManager.vpnTeardown()
                vpnManager.unregisterHostService()
                broadcast("ERROR", e.message ?: "VPN traffic verification failed")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun verifyRoutedInternet(): String {
        val connection = (URL("https://api4.ipify.org").openConnection() as HttpsURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val ip = connection.inputStream.bufferedReader().use { it.readText().trim() }
            val validIp = ip.matches(Regex("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$"))
            if (connection.responseCode != 200 || !validIp) {
                throw IllegalStateException("VPN route did not return a valid public IP")
            }
            return ip
        } finally {
            connection.disconnect()
        }
    }

    override fun onConnectedServerRegion(region: String) {
        if (verifiedTunnel.get()) {
            broadcast("CONNECTED", "Verified VPN route through $region")
        } else {
            broadcast("CONNECTING", "Psiphon server selected: $region; verifying traffic")
        }
    }

    override fun onAvailableEgressRegions(regions: MutableList<String>) {
        broadcast("REGIONS", regions.joinToString(","))
    }

    override fun onBytesTransferred(sent: Long, received: Long) {
        val state = if (verifiedTunnel.get()) "CONNECTED" else "CONNECTING"
        broadcast(state, "↑ $sent B  ↓ $received B")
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
        verifiedTunnel.set(false)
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
        verifiedTunnel.set(false)
        runCatching { vpnManager.vpnTeardown(); vpnManager.unregisterHostService() }
        executor.execute { runCatching { tunnel?.stop() }; tunnel = null }
        executor.shutdown()
        super.onDestroy()
    }
}
