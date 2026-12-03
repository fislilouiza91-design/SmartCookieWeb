package com.nexa.vpn

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private val bg = Color.rgb(7, 19, 33)
    private val panel = Color.rgb(15, 34, 51)
    private val cyan = Color.rgb(53, 198, 212)
    private lateinit var regionPicker: Spinner
    private lateinit var statusText: TextView
    private lateinit var detailText: TextView
    private lateinit var connectButton: Button
    private var connectedOrStarting = false
    private var pendingRegion = ""
    private val VPN_REQUEST_CODE = 741

    private val regions = listOf(
        "Automatic" to "", "Algeria" to "DZ", "France" to "FR",
        "Germany" to "DE", "United Kingdom" to "GB", "United States" to "US",
        "Canada" to "CA", "Netherlands" to "NL", "Spain" to "ES",
        "Italy" to "IT", "Sweden" to "SE", "Japan" to "JP",
        "Singapore" to "SG", "Australia" to "AU", "India" to "IN",
        "Brazil" to "BR", "Turkey" to "TR", "Poland" to "PL"
    )

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != PsiphonService.ACTION_STATE) return
            val state = intent.getStringExtra(PsiphonService.EXTRA_STATE).orEmpty()
            val detail = intent.getStringExtra(PsiphonService.EXTRA_DETAIL).orEmpty()
            detailText.text = detail
            when (state) {
                "CONNECTED" -> setUiState(true, "Connected")
                "CONNECTING", "WAITING" -> setUiState(true, if (state == "WAITING") "Waiting for network" else "Connecting…")
                "DISCONNECTED" -> setUiState(false, "Not connected")
                "ERROR" -> setUiState(false, "Connection failed")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(22))
            setBackgroundColor(bg)
        }
        root.addView(TextView(this).apply {
            text = "NEXA"
            textSize = 14f
            letterSpacing = .32f
            setTextColor(cyan)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Your connection,\nyour way."
            textSize = 30f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(22))
        })

        val statusCard = card().apply { orientation = LinearLayout.VERTICAL }
        statusCard.addView(sectionLabel("PRIVATE CONNECTION"))
        statusText = TextView(this).apply {
            text = "Not connected"
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(9), 0, dp(5))
        }
        statusCard.addView(statusText)
        detailText = TextView(this).apply {
            text = "Psiphon network engine"
            textSize = 13f
            setTextColor(Color.LTGRAY)
        }
        statusCard.addView(detailText)
        root.addView(statusCard, marginParams(-1, -2, 0, 0, 0, 18))

        root.addView(sectionLabel("EXIT LOCATION"))
        val countryCard = card().apply { orientation = LinearLayout.VERTICAL }
        countryCard.addView(TextView(this).apply {
            text = "Choose a country"
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        regionPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                regions.map { if (it.first == "Automatic") "Automatic — fastest available" else it.first })
        }
        countryCard.addView(regionPicker, marginParams(-1, dp(52), 0, 10, 0, 0))
        root.addView(countryCard, marginParams(-1, -2, 0, 0, 0, 18))

        root.addView(sectionLabel("SERVER TYPE"))
        val typeCard = card().apply { orientation = LinearLayout.VERTICAL }
        typeCard.addView(TextView(this).apply {
            text = "Psiphon network"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        typeCard.addView(TextView(this).apply {
            text = "Residential and Datacenter options require verified external providers and are not represented as active yet."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(7), 0, 0)
        })
        root.addView(typeCard, marginParams(-1, -2, 0, 0, 0, 22))

        connectButton = Button(this).apply {
            text = "CONNECT"
            isAllCaps = false
            textSize = 16f
            setTextColor(bg)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(cyan))
            setOnClickListener { toggleTunnel() }
        }
        root.addView(connectButton, marginParams(-1, dp(56), 0, 0, 0, 12))
        root.addView(TextView(this).apply {
            text = "Connection status is reported by the Psiphon engine."
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.GRAY)
        })
        setContentView(root)
    }

    private fun toggleTunnel() {
        if (connectedOrStarting) {
            val stopIntent = Intent(this, PsiphonService::class.java).setAction(PsiphonService.ACTION_STOP)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(stopIntent) else startService(stopIntent)
            setUiState(false, "Disconnecting…")
            return
        }
        pendingRegion = regions[regionPicker.selectedItemPosition].second
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            startActivityForResult(prepareIntent, VPN_REQUEST_CODE)
        } else {
            startTunnelService()
        }
    }

    @Deprecated("Use system VPN consent flow")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VPN_REQUEST_CODE) {
            if (resultCode == RESULT_OK) startTunnelService()
            else {
                setUiState(false, "Permission required")
                detailText.text = "Android VPN permission was not granted"
            }
        }
    }

    private fun startTunnelService() {
        val startIntent = Intent(this, PsiphonService::class.java)
            .setAction(PsiphonService.ACTION_START)
            .putExtra(PsiphonService.EXTRA_REGION, pendingRegion)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(startIntent) else startService(startIntent)
        setUiState(true, "Starting…")
        detailText.text = "Preparing Psiphon VPN connection"
    }

    private fun setUiState(active: Boolean, label: String) {
        connectedOrStarting = active
        statusText.text = label
        connectButton.text = if (active) "DISCONNECT" else "CONNECT"
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, stateReceiver,
            IntentFilter(PsiphonService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        runCatching { unregisterReceiver(stateReceiver) }
        super.onStop()
    }

    private fun card() = LinearLayout(this).apply {
        setPadding(dp(17), dp(17), dp(17), dp(17))
        setBackgroundColor(panel)
        elevation = dp(2).toFloat()
    }

    private fun sectionLabel(value: String) = TextView(this).apply {
        text = value
        textSize = 11f
        letterSpacing = .12f
        setTextColor(cyan)
        setPadding(dp(2), 0, 0, dp(9))
    }

    private fun marginParams(w: Int, h: Int, l: Int, t: Int, r: Int, b: Int) =
        LinearLayout.LayoutParams(w, h).apply { setMargins(l, t, r, b) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
