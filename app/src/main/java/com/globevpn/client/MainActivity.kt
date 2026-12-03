package com.globevpn.client

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import de.blinkt.openvpn.VpnProfile
import de.blinkt.openvpn.core.ConfigParser
import de.blinkt.openvpn.core.ConnectionStatus
import de.blinkt.openvpn.core.OpenVPNService
import de.blinkt.openvpn.core.ProfileManager
import de.blinkt.openvpn.core.VPNLaunchHelper
import de.blinkt.openvpn.core.VpnStatus
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private data class Relay(
        val host: String, val ip: String, val country: String, val code: String,
        val speed: Long, val ping: Long, val sessions: Int, val config: String
    )

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val relays = mutableListOf<Relay>()
    private val favorites = mutableSetOf<String>()
    private var selected: Relay? = null
    private var pending: Relay? = null
    private var connectedAt = 0L
    private var downloadRate = 0L
    private var uploadRate = 0L
    private var latestState = "DISCONNECTED"
    private var selectedCountry = "All countries"

    private lateinit var root: LinearLayout
    private lateinit var statusLabel: TextView
    private lateinit var statusDetail: TextView
    private lateinit var connectButton: Button
    private lateinit var serverSummary: TextView
    private lateinit var speedSummary: TextView
    private lateinit var search: EditText
    private lateinit var countryButton: Button
    private lateinit var serverList: LinearLayout
    private lateinit var loading: ProgressBar
    private lateinit var durationLabel: TextView

    private val stateListener = object : VpnStatus.StateListener {
        override fun updateState(state: String?, logmessage: String?, localizedResId: Int,
                                 level: ConnectionStatus?, intent: Intent?) {
            main.post {
                latestState = state ?: "UNKNOWN"
                val connected = level == ConnectionStatus.LEVEL_CONNECTED
                if (connected && connectedAt == 0L) connectedAt = SystemClock.elapsedRealtime()
                if (!connected && level == ConnectionStatus.LEVEL_NOTCONNECTED) connectedAt = 0L
                statusLabel.text = if (connected) "PROTECTED" else stateLabel(level)
                statusDetail.text = logmessage?.takeIf { it.isNotBlank() } ?: latestState.replace('_', ' ')
                connectButton.text = if (connected || VpnStatus.isVPNActive()) "DISCONNECT" else "CONNECT"
                connectButton.setBackgroundColor(if (connected) Color.rgb(190, 65, 72) else Color.rgb(34, 190, 145))
            }
        }
        override fun setConnectedVPN(uuid: String?) { }
    }

    private val byteListener = object : VpnStatus.ByteCountListener {
        override fun updateByteCount(input: Long, output: Long, diffIn: Long, diffOut: Long) {
            main.post {
                downloadRate = diffIn.coerceAtLeast(0L)
                uploadRate = diffOut.coerceAtLeast(0L)
                speedSummary.text = "↓ ${formatRate(downloadRate)}     ↑ ${formatRate(uploadRate)}"
            }
        }
    }

    private val clock = object : Runnable {
        override fun run() {
            if (connectedAt > 0L) {
                val seconds = ((SystemClock.elapsedRealtime() - connectedAt) / 1000L).coerceAtLeast(0L)
                durationLabel.text = String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)
            } else durationLabel.text = "00:00:00"
            main.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 17, 31)
        window.navigationBarColor = Color.rgb(8, 17, 31)
        window.decorView.systemUiVisibility = 0
        getSharedPreferences("globevpn", MODE_PRIVATE).getStringSet("favorites", emptySet())
            ?.let { favorites.addAll(it) }
        buildUi()
        main.post(clock)
        loadServers()
    }

    private fun buildUi() {
        val page = ScrollView(this).apply { setBackgroundColor(Color.rgb(8, 17, 31)); isFillViewport = true }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }
        page.addView(root)
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header.addView(text("GlobeVPN", 29, Color.WHITE, true))
        header.addView(text("YOUR CONNECTION. YOUR CONTROL.", 10, Color.rgb(133, 158, 184), true).apply {
            letterSpacing = 0.12f; setPadding(0, dp(4), 0, dp(18))
        })
        root.addView(header)

        val statusCard = card(Color.rgb(17, 34, 55))
        statusCard.orientation = LinearLayout.VERTICAL
        statusCard.addView(text("CONNECTION STATUS", 10, Color.rgb(136, 163, 190), true))
        statusLabel = text("NOT CONNECTED", 21, Color.WHITE, true).apply { setPadding(0, dp(9), 0, dp(3)) }
        statusCard.addView(statusLabel)
        statusDetail = text("Choose a server to start a private tunnel.", 12, Color.rgb(177, 194, 211), false)
        statusCard.addView(statusDetail)
        val metrics = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(18), 0, 0)
        }
        val timeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        timeCol.addView(text("SESSION TIME", 9, Color.rgb(136, 163, 190), true))
        durationLabel = text("00:00:00", 17, Color.WHITE, true).apply { setPadding(0, dp(5), 0, 0) }
        timeCol.addView(durationLabel)
        val speedCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        speedCol.addView(text("LIVE TRAFFIC", 9, Color.rgb(136, 163, 190), true))
        speedSummary = text("↓ 0 KB/s     ↑ 0 KB/s", 14, Color.WHITE, true).apply { setPadding(0, dp(7), 0, 0) }
        speedCol.addView(speedSummary)
        metrics.addView(timeCol); metrics.addView(speedCol)
        statusCard.addView(metrics)
        root.addView(statusCard, margin(top = 4, bottom = 14))

        connectButton = Button(this).apply {
            text = "CONNECT"
            textSize = 16f
            setTextColor(Color.rgb(5, 25, 34))
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setBackgroundColor(Color.rgb(34, 190, 145))
            setOnClickListener {
                if (VpnStatus.isVPNActive()) disconnect() else {
                    val chosen = selected ?: relays.firstOrNull()
                    if (chosen == null) {
                        statusLabel.text = "NO SERVER"
                        statusDetail.text = "Wait for the server list to load, then select a country and server."
                    } else {
                        pending = chosen
                        statusLabel.text = "PREPARING"
                        statusDetail.text = "Preparing secure connection to " + chosen.country + " (" + chosen.ip + ")…"
                        connectButton.text = "PREPARING…"
                        requestVpnPermission()
                    }
                }
            }
        }
        root.addView(connectButton, LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(12) })

        val serverCard = card(Color.rgb(17, 34, 55))
        serverCard.orientation = LinearLayout.VERTICAL
        serverCard.addView(text("SELECTED SERVER", 10, Color.rgb(136, 163, 190), true))
        serverSummary = text("No server selected", 16, Color.WHITE, true).apply { setPadding(0, dp(7), 0, dp(3)) }
        serverCard.addView(serverSummary)
        serverCard.addView(text("Public volunteer servers are not audited. Avoid sensitive accounts and banking.", 11, Color.rgb(177, 194, 211), false))
        root.addView(serverCard, margin(bottom = 20))

        val section = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        titleCol.addView(text("VPN LOCATIONS", 18, Color.WHITE, true))
        titleCol.addView(text("Community OpenVPN servers", 11, Color.rgb(133, 158, 184), false))
        section.addView(titleCol)
        val refresh = Button(this).apply { text = "REFRESH"; textSize = 10f; setOnClickListener { loadServers() } }
        section.addView(refresh)
        root.addView(section, margin(bottom = 10))

        search = EditText(this).apply {
            hint = "Search country, city or IP"
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(120, 143, 165))
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(Color.rgb(17, 34, 55), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderServers() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        countryButton = Button(this).apply {
            text = "CHOOSE COUNTRY  •  ALL COUNTRIES  ▾"
            textSize = 14f
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.WHITE)
            setBackground(rounded(Color.rgb(17, 34, 55), dp(12)))
            setOnClickListener { showCountryPicker() }
        }
        root.addView(countryButton, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(10) })
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(10) })
        loading = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(loading)
        serverList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(serverList)
        setContentView(page)
    }

    private fun showCountryPicker() {
        val countries = listOf("All countries") + relays.map { it.country }
            .filter { it.isNotBlank() }.distinct().sorted()
        val current = countries.indexOf(selectedCountry).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Choose VPN country")
            .setSingleChoiceItems(countries.toTypedArray(), current) { dialog, which ->
                selectedCountry = countries[which]
                countryButton.text = "CHOOSE COUNTRY  •  " + selectedCountry.toUpperCase(Locale.US) + "  ▾"
                if (selectedCountry != "All countries") {
                    selected = relays.filter { it.country == selectedCountry }
                        .sortedWith(compareByDescending<Relay> { it.speed }.thenBy { if (it.ping < 0) Long.MAX_VALUE else it.ping })
                        .firstOrNull()
                    updateSelected()
                } else if (selected != null && relays.none { it.ip == selected?.ip }) {
                    selected = relays.firstOrNull()
                    updateSelected()
                }
                renderServers()
                dialog.dismiss()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun renderServers() {
        if (!::serverList.isInitialized) return
        serverList.removeAllViews()
        val q = search.text.toString().trim().toLowerCase(Locale.US)
        val visible = relays.filter {
            (selectedCountry == "All countries" || it.country == selectedCountry) &&
                (q.isEmpty() || it.country.toLowerCase(Locale.US).contains(q) ||
                    it.code.toLowerCase(Locale.US).contains(q) || it.host.toLowerCase(Locale.US).contains(q) || it.ip.contains(q))
        }.sortedWith(compareBy<Relay> { it.country }.thenByDescending { favorites.contains(it.ip) }.thenByDescending { it.speed })
        visible.take(100).forEach { relay ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = rounded(if (selected?.ip == relay.ip) Color.rgb(27, 67, 82) else Color.rgb(17, 34, 55), dp(13))
                isClickable = true
                isFocusable = true
                setOnClickListener { selected = relay; updateSelected(); renderServers() }
                setOnLongClickListener { toggleFavorite(relay); true }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val name = text(flag(relay.code) + "  " + relay.country, 15, Color.WHITE, true)
            top.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(text(if (favorites.contains(relay.ip)) "★" else "☆", 18, Color.rgb(255, 205, 92), true))
            item.addView(top)
            item.addView(text(
                relay.ip + "  •  " + (if (relay.ping >= 0) relay.ping.toString() + " ms" else "ping n/a") +
                    "  •  " + String.format(Locale.US, "%.1f Mbps", relay.speed / 1000000.0) +
                    "  •  " + relay.sessions + " users",
                11, Color.rgb(150, 174, 196), false
            ).apply { setPadding(0, dp(5), 0, 0) })
            serverList.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        if (visible.isEmpty() && !loading.isShown) {
            serverList.addView(text("No matching servers. Try another search.", 13, Color.rgb(150, 174, 196), false))
        }
    }

    private fun updateSelected() {
        val relay = selected ?: return
        serverSummary.text = flag(relay.code) + "  " + relay.country + "\n" + relay.host + "  •  " + relay.ip
    }

    private fun toggleFavorite(relay: Relay) {
        if (!favorites.add(relay.ip)) favorites.remove(relay.ip)
        getSharedPreferences("globevpn", MODE_PRIVATE).edit().putStringSet("favorites", HashSet(favorites)).apply()
        renderServers()
    }

    private fun loadServers() {
        if (!::loading.isInitialized) return
        loading.visibility = View.VISIBLE
        worker.execute {
            try {
                val connection = URL("https://www.vpngate.net/api/iphone/").openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 20000
                val body = try {
                    if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP " + connection.responseCode)
                    BufferedReader(InputStreamReader(connection.inputStream, "UTF-8")).use { it.readText() }
                } finally { connection.disconnect() }
                val result = parseServers(body).sortedWith(compareByDescending<Relay> { it.speed }.thenBy { if (it.ping < 0) Long.MAX_VALUE else it.ping })
                main.post {
                    relays.clear()
                    relays.addAll(result)
                    val countries = result.map { it.country }.filter { it.isNotBlank() }.distinct().sorted()
                    if (selectedCountry != "All countries" && selectedCountry !in countries) selectedCountry = "All countries"
                    countryButton.text = "CHOOSE COUNTRY  •  " + selectedCountry.toUpperCase(Locale.US) + "  ▾"
                    if (selected == null) selected = result.firstOrNull()
                    updateSelected()
                    loading.visibility = View.GONE
                    statusDetail.text = "Loaded " + result.size + " community relays. Select one to connect."
                    renderServers()
                }
            } catch (e: Exception) {
                main.post {
                    loading.visibility = View.GONE
                    statusDetail.text = "Server directory unavailable: " + (e.message ?: "network error")
                    renderServers()
                }
            }
        }
    }

    private fun parseServers(body: String): List<Relay> {
        val lines = body.lines()
        val marker = lines.indexOfFirst { it.trim() == "*vpn_servers" }
        if (marker < 0 || marker + 1 >= lines.size) return emptyList()
        val headers = parseCsv(lines[marker + 1]).mapIndexed { i, value ->
            if (i == 0) value.removePrefix("#").trim() else value.trim()
        }
        val indexes = headers.withIndex().associate { it.value to it.index }
        fun value(row: List<String>, key: String): String = row.getOrNull(indexes[key] ?: -1)?.trim().orEmpty()
        return lines.drop(marker + 2).mapNotNull { line ->
            if (line.isBlank() || line.startsWith("*")) return@mapNotNull null
            val row = parseCsv(line)
            val encoded = value(row, "OpenVPN_ConfigData_Base64")
            if (encoded.isBlank()) return@mapNotNull null
            try {
                val raw = String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT), Charsets.UTF_8)
                Relay(
                    value(row, "HostName"), value(row, "IP"), value(row, "CountryLong"), value(row, "CountryShort"),
                    value(row, "Speed").toLongOrNull() ?: 0L, value(row, "Ping").toLongOrNull() ?: -1L,
                    value(row, "NumVpnSessions").toIntOrNull() ?: 0, sanitizeConfig(raw)
                )
            } catch (_: Exception) { null }
        }
    }

    private fun parseCsv(line: String): List<String> {
        val values = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { values.add(cell.toString()); cell.setLength(0) }
                else -> cell.append(ch)
            }
            i++
        }
        values.add(cell.toString())
        return values
    }

    private fun sanitizeConfig(raw: String): String {
        val blocked = setOf("daemon", "log", "log-append", "writepid", "management", "plugin",
            "up", "down", "route-up", "ipchange", "client-connect", "client-disconnect", "auth-user-pass")
        val output = StringBuilder()
        var skipAuthBlock = false
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.equals("<auth-user-pass>", true)) { skipAuthBlock = true; return@forEach }
            if (skipAuthBlock) {
                if (trimmed.equals("</auth-user-pass>", true)) skipAuthBlock = false
                return@forEach
            }
            val directive = trimmed.split(Regex("\\s+"), limit = 2).first().toLowerCase(Locale.US)
            if (directive !in blocked && trimmed.isNotEmpty()) output.append(line).append('\n')
        }
        output.append("<auth-user-pass>\nvpn\nvpn\n</auth-user-pass>\n")
        return output.toString()
    }

    private fun askConnect(relay: Relay) {
        AlertDialog.Builder(this)
            .setTitle("Connect to " + relay.country + "?")
            .setMessage(relay.host + " • " + relay.ip + "\nReported speed: " +
                String.format(Locale.US, "%.1f Mbps", relay.speed / 1000000.0) +
                "\n\nThis is a volunteer-operated VPN server. Its operator may monitor or log traffic.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CONNECT") { _, _ -> pending = relay; requestVpnPermission() }
            .show()
    }

    private fun requestVpnPermission() {
        try {
            val permissionIntent = VpnService.prepare(this)
            if (permissionIntent != null) {
                statusDetail.text = "Waiting for Android VPN permission…"
                startActivityForResult(permissionIntent, REQUEST_VPN)
            } else startPendingVpn()
        } catch (e: Exception) {
            statusLabel.text = "CONNECTION FAILED"
            statusDetail.text = "Could not request VPN permission: " + (e.message ?: "unknown error")
            connectButton.text = "CONNECT"
        }
    }

    private fun startPendingVpn() {
        val relay = pending ?: return
        try {
            val parser = ConfigParser()
            parser.parseConfig(StringReader(relay.config))
            val profile: VpnProfile = parser.convertProfile()
            profile.mName = "GlobeVPN - " + relay.country + " - " + relay.host
            profile.mAuthenticationType = VpnProfile.TYPE_USERPASS
            profile.mUsername = "vpn"
            profile.mPassword = "vpn"
            profile.mAuthRetry = VpnProfile.AUTH_RETRY_NOINTERACT
            profile.mOverrideDNS = true
            profile.mDNS1 = "1.1.1.1"
            profile.mDNS2 = "1.0.0.1"
            ProfileManager.setTemporaryProfile(this, profile)
            selected = relay
            updateSelected()
            statusLabel.text = "CONNECTING"
            statusDetail.text = "Starting OpenVPN tunnel to " + relay.country + " (" + relay.ip + ")…"
            connectButton.text = "CONNECTING…"
            VPNLaunchHelper.startOpenVpn(profile, this)
        } catch (e: Exception) {
            statusLabel.text = "CONNECTION FAILED"
            statusDetail.text = "OpenVPN could not start: " + (e.message ?: e.javaClass.simpleName)
            connectButton.text = "CONNECT"
        }
    }

    private fun disconnect() {
        try {
            val stop = Intent(this, OpenVPNService::class.java).setAction(OpenVPNService.DISCONNECT_VPN)
            startService(stop)
            statusDetail.text = "Disconnect requested…"
        } catch (e: Exception) {
            statusDetail.text = "Unable to stop tunnel: " + (e.message ?: "unknown error")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) startPendingVpn()
            else {
                statusLabel.text = "NOT CONNECTED"
                statusDetail.text = "Android VPN permission was denied or cancelled."
                connectButton.text = "CONNECT"
                pending = null
            }
        }
    }

    override fun onStart() {
        super.onStart()
        VpnStatus.addStateListener(stateListener)
        VpnStatus.addByteCountListener(byteListener)
    }

    override fun onStop() {
        VpnStatus.removeStateListener(stateListener)
        VpnStatus.removeByteCountListener(byteListener)
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacks(clock)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun stateLabel(level: ConnectionStatus?): String = when (level) {
        ConnectionStatus.LEVEL_CONNECTED -> "PROTECTED"
        ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED,
        ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET,
        ConnectionStatus.LEVEL_START -> "CONNECTING"
        ConnectionStatus.LEVEL_AUTH_FAILED -> "AUTHENTICATION FAILED"
        else -> "NOT CONNECTED"
    }

    private fun formatRate(bytes: Long): String =
        if (bytes >= 1024L * 1024L) String.format(Locale.US, "%.1f MB/s", bytes / 1048576.0)
        else String.format(Locale.US, "%.0f KB/s", bytes / 1024.0)

    private fun flag(code: String): String {
        if (code.length != 2) return "🌐"
        return try {
            val upper = code.toUpperCase(Locale.US)
            String(Character.toChars(0x1F1E6 + (upper[0] - 'A'))) +
                String(Character.toChars(0x1F1E6 + (upper[1] - 'A')))
        } catch (_: Exception) { "🌐" }
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun card(color: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(color, dp(18))
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }

    private fun margin(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object { private const val REQUEST_VPN = 701 }
}
