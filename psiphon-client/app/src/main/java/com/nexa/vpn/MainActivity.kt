package com.nexa.vpn

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val bg = Color.rgb(27, 26, 34)
    private val panel = Color.rgb(42, 40, 53)
    private val panelStroke = Color.rgb(66, 62, 78)
    private val muted = Color.rgb(170, 165, 183)
    private val purple = Color.rgb(112, 70, 255)
    private val pink = Color.rgb(231, 119, 160)
    private val aqua = Color.rgb(43, 232, 191)

    private lateinit var regionPicker: Spinner
    private lateinit var statusText: TextView
    private lateinit var detailText: TextView
    private lateinit var ipText: TextView
    private lateinit var connectButton: Button
    private lateinit var mapView: MapBackdrop
    private lateinit var scrollView: ScrollView
    private var connectedOrStarting = false
    private var verified = false
    private var pendingRegion = ""
    private val VPN_REQUEST_CODE = 741
    private val CONFIG_REQUEST_CODE = 742
    private val io = Executors.newSingleThreadExecutor()

    private val regions = listOf(
        "Automatique — serveur le plus rapide" to "", "Algérie" to "DZ",
        "France" to "FR", "Allemagne" to "DE", "Royaume-Uni" to "GB",
        "États-Unis" to "US", "Canada" to "CA", "Pays-Bas" to "NL",
        "Espagne" to "ES", "Italie" to "IT", "Suède" to "SE",
        "Japon" to "JP", "Singapour" to "SG", "Australie" to "AU",
        "Inde" to "IN", "Brésil" to "BR", "Turquie" to "TR", "Pologne" to "PL"
    )

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != PsiphonService.ACTION_STATE) return
            val state = intent.getStringExtra(PsiphonService.EXTRA_STATE).orEmpty()
            val detail = intent.getStringExtra(PsiphonService.EXTRA_DETAIL).orEmpty()
            detailText.text = detail
            when (state) {
                "CONNECTED" -> {
                    verified = true
                    val ip = Regex("\\d{1,3}(?:\\.\\d{1,3}){3}").find(detail)?.value
                    if (ip != null) ipText.text = "IP de sortie  ·  $ip"
                    setUiState(true, "Vous êtes protégé")
                }
                "CONNECTING", "WAITING" -> {
                    verified = false
                    setUiState(true, if (state == "WAITING") "En attente du réseau…" else "Connexion en cours…")
                }
                "DISCONNECTED" -> {
                    verified = false
                    setUiState(false, "Vous n’êtes pas protégé")
                    loadCurrentIp()
                }
                "ERROR" -> {
                    verified = false
                    setUiState(false, "Connexion impossible")
                }
                "REGIONS" -> {
                    val available = detail.split(',').filter { it.isNotBlank() }
                    if (available.isNotEmpty()) detailText.text = "Régions Psiphon disponibles : " + available.joinToString()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(77, 48, 65)
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        scrollView = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(18))
        }

        val mapFrame = FrameLayout(this).apply {
            background = rounded(Color.rgb(50, 42, 59), 26)
            clipToOutline = true
        }
        mapView = MapBackdrop(this)
        mapFrame.addView(mapView, FrameLayout.LayoutParams(-1, dp(390)))
        val mapOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(18), dp(14), 0)
        }
        val logo = TextView(this).apply {
            text = "NEXA  VPN"
            textSize = 13f
            letterSpacing = .24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        mapOverlay.addView(logo)
        statusText = TextView(this).apply {
            text = "Vous n’êtes pas protégé"
            textSize = 22f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        mapOverlay.addView(statusText)
        val ipPill = TextView(this).apply {
            text = "Adresse IP publique en cours de lecture…"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = rounded(Color.argb(205, 34, 31, 44), 18)
        }
        ipText = ipPill
        mapOverlay.addView(ipPill)
        mapFrame.addView(mapOverlay, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        content.addView(mapFrame, margin(-1, dp(390), 0, 0, 0, 20))

        content.addView(TextView(this).apply {
            text = "Connexion gratuite"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(0, dp(0), 0, dp(12))
        })

        val serverCard = card().apply { orientation = LinearLayout.VERTICAL }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lightning = TextView(this).apply {
            text = "ϟ"
            textSize = 26f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(25, 34, 39))
            background = rounded(aqua, 10)
        }
        heading.addView(lightning, LinearParams(dp(48), dp(42)))
        val headingTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }
        headingTexts.addView(TextView(this).apply {
            text = "Serveur gratuit le plus rapide"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        headingTexts.addView(TextView(this).apply {
            text = "Sélection automatique parmi les régions disponibles"
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(3), 0, 0)
        })
        heading.addView(headingTexts, LinearParams(0, -2, 1f))
        serverCard.addView(heading)
        regionPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, regions.map { it.first })
            setSelection(0)
        }
        serverCard.addView(regionPicker, margin(-1, dp(48), 0, dp(12), 0, 0))
        detailText = TextView(this).apply {
            text = "Réseau Psiphon · prêt à démarrer"
            textSize = 12f
            setTextColor(muted)
            setPadding(0, 0, 0, dp(12))
        }
        serverCard.addView(detailText)
        connectButton = Button(this).apply {
            text = "Se connecter"
            isAllCaps = false
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.rgb(111, 72, 255), Color.rgb(132, 62, 245))).apply { cornerRadius = dp(15).toFloat() }
            stateListAnimator = null
            setOnClickListener { toggleTunnel() }
        }
        serverCard.addView(connectButton, margin(-1, dp(58), 0, dp(4), 0, 0))
        content.addView(serverCard, margin(-1, -2, 0, 0, 0, 18))

        val plus = TextView(this).apply {
            text = "Découvrez Nexa Plus"
            textSize = 14f
            setTextColor(muted)
            setPadding(0, dp(4), 0, dp(12))
        }
        content.addView(plus)
        val typeCard = card().apply { orientation = LinearLayout.VERTICAL }
        typeCard.addView(TextView(this).apply {
            text = "Réseau Psiphon"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        typeCard.addView(TextView(this).apply {
            text = "Les serveurs résidentiels et datacenter seront activés uniquement après configuration de fournisseurs réels et vérifiés."
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(5), 0, 0)
        })
        content.addView(typeCard, margin(-1, -2, 0, 0, 0, 10))
        scrollView.addView(content)
        page.addView(scrollView, LinearParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(8), dp(4), dp(6))
            background = rounded(Color.rgb(40, 38, 51), 0).apply {
                cornerRadii = floatArrayOf(dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), 0f, 0f, 0f, 0f)
            }
        }
        val tabs = listOf("⌂" to "Accueil", "◎" to "Pays", "▤" to "Profils", "⚙" to "Paramètres")
        tabs.forEachIndexed { index, pair ->
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(3))
                setOnClickListener {
                    when (index) {
                        0 -> scrollView.smoothScrollTo(0, 0)
                        1 -> showCountryDialog()
                        2 -> showInfo("Profils", "Les profils de connexion seront disponibles lorsque les profils de serveurs seront configurés.")
                        3 -> showSettings()
                    }
                }
            }
            tab.addView(TextView(this).apply {
                text = pair.first
                textSize = 25f
                gravity = Gravity.CENTER
                setTextColor(if (index == 0) Color.rgb(155, 119, 255) else muted)
            })
            tab.addView(TextView(this).apply {
                text = pair.second
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(if (index == 0) Color.rgb(155, 119, 255) else muted)
            })
            bottom.addView(tab, LinearParams(0, -2, 1f))
        }
        page.addView(bottom, LinearParams(-1, dp(72)))
        setContentView(page)
        loadCurrentIp()
    }

    private fun loadCurrentIp() {
        io.execute {
            val result = runCatching { URL("https://api4.ipify.org").readText().trim() }.getOrNull()
            runOnUiThread {
                if (!verified && result != null) ipText.text = "IP actuelle  ·  $result"
                else if (!verified) ipText.text = "Adresse IP publique indisponible"
            }
        }
    }

    private fun showCountryDialog() {
        val names = regions.map { it.first }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choisir un pays")
            .setSingleChoiceItems(names, regionPicker.selectedItemPosition) { dialog, which ->
                regionPicker.setSelection(which)
                dialog.dismiss()
                scrollView.smoothScrollTo(0, dp(390))
            }.setNegativeButton("Fermer", null).show()
    }

    private fun showSettings() {
        AlertDialog.Builder(this)
            .setTitle("Paramètres Nexa VPN")
            .setMessage("Pour activer le réseau Psiphon, importez le fichier JSON officiel de configuration fourni pour votre client. Ces paramètres sont conservés uniquement dans l’espace privé de l’application.")
            .setPositiveButton("Importer la configuration") { _, _ ->
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                }
                startActivityForResult(pick, CONFIG_REQUEST_CODE)
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun showInfo(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun toggleTunnel() {
        if (connectedOrStarting) {
            val stopIntent = Intent(this, PsiphonService::class.java).setAction(PsiphonService.ACTION_STOP)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(stopIntent) else startService(stopIntent)
            verified = false
            setUiState(true, "Déconnexion…")
            return
        }
        pendingRegion = regions[regionPicker.selectedItemPosition].second
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) startActivityForResult(prepareIntent, VPN_REQUEST_CODE)
        else startTunnelService()
    }

    @Deprecated("Use system VPN consent flow")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VPN_REQUEST_CODE) {
            if (resultCode == RESULT_OK) startTunnelService()
            else {
                setUiState(false, "Autorisation requise")
                detailText.text = "L’autorisation VPN Android n’a pas été accordée"
            }
        }
        if (requestCode == CONFIG_REQUEST_CODE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalStateException("Impossible de lire le fichier")
                val config = org.json.JSONObject(json)
                val required = listOf("ClientVersion", "PropagationChannelId", "SponsorId",
                    "RemoteServerListSignaturePublicKey", "ServerEntrySignaturePublicKey")
                val missing = required.filter { config.optString(it).isBlank() }
                val urls = config.optJSONArray("RemoteServerListURLs")
                if (missing.isNotEmpty() || urls == null || urls.length() == 0) {
                    val absent = missing + if (urls == null || urls.length() == 0) listOf("RemoteServerListURLs") else emptyList()
                    throw IllegalArgumentException("Configuration incomplète : " + absent.joinToString())
                }
                openFileOutput("psiphon-config.json", MODE_PRIVATE).use { it.write(json.toByteArray(Charsets.UTF_8)) }
                detailText.text = "Configuration Psiphon importée et vérifiée"
                showInfo("Configuration enregistrée", "Les paramètres officiels ont été enregistrés localement. Vous pouvez maintenant essayer la connexion.")
            } catch (e: Exception) {
                showInfo("Import impossible", e.message ?: "Fichier de configuration invalide")
            }
        }
    }

    private fun startTunnelService() {
        val startIntent = Intent(this, PsiphonService::class.java)
            .setAction(PsiphonService.ACTION_START)
            .putExtra(PsiphonService.EXTRA_REGION, pendingRegion)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(startIntent) else startService(startIntent)
        verified = false
        setUiState(true, "Connexion en cours…")
        detailText.text = "Préparation du tunnel Psiphon"
    }

    private fun setUiState(active: Boolean, label: String) {
        connectedOrStarting = active
        statusText.text = label
        statusText.setTextColor(if (verified) aqua else Color.WHITE)
        mapView.setConnected(verified)
        connectButton.text = when {
            verified -> "Se déconnecter"
            active -> "Annuler la connexion"
            else -> "Se connecter"
        }
        connectButton.isEnabled = true
        connectButton.alpha = if (active && !verified) .82f else 1f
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

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun card() = LinearLayout(this).apply {
        setPadding(dp(16), dp(17), dp(16), dp(16))
        background = rounded(panel, 20, panelStroke)
        elevation = dp(2).toFloat()
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun margin(w: Int, h: Int, l: Int, t: Int, r: Int, b: Int) =
        LinearLayout.LayoutParams(w, h).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

    private fun LinearParams(w: Int, h: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private class MapBackdrop(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(71, 66, 85); style = Paint.Style.FILL }
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(105, 189, 174, 201); style = Paint.Style.STROKE; strokeWidth = 1.2f }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private var active = false

        fun setConnected(value: Boolean) { active = value; invalidate() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawColor(Color.rgb(54, 43, 60))
            val wash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.LinearGradient(0f, 0f, 0f, h, Color.rgb(119, 76, 94), Color.rgb(28, 27, 37), android.graphics.Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w, h, wash)
            val land = listOf(
                floatArrayOf(.02f,.25f,.12f,.18f,.21f,.22f,.26f,.34f,.22f,.43f,.18f,.57f,.11f,.62f,.04f,.51f),
                floatArrayOf(.38f,.24f,.48f,.18f,.60f,.22f,.70f,.18f,.84f,.24f,.97f,.35f,.90f,.49f,.78f,.46f,.68f,.56f,.57f,.46f,.46f,.50f),
                floatArrayOf(.31f,.58f,.43f,.54f,.55f,.58f,.62f,.71f,.55f,.91f,.45f,.95f,.36f,.78f,.27f,.69f),
                floatArrayOf(.77f,.56f,.84f,.53f,.93f,.59f,.98f,.72f,.88f,.78f,.81f,.69f)
            )
            land.forEach { points ->
                val path = Path()
                path.moveTo(points[0] * w, points[1] * h)
                var i = 2
                while (i < points.size) { path.lineTo(points[i] * w, points[i + 1] * h); i += 2 }
                path.close()
                canvas.drawPath(path, fill)
                canvas.drawPath(path, border)
            }
            val cx = w * .5f
            val cy = h * .70f
            glow.color = if (active) Color.argb(90, 49, 235, 190) else Color.argb(105, 232, 117, 161)
            canvas.drawCircle(cx, cy, dp(88).toFloat(), glow)
            glow.color = if (active) Color.argb(55, 49, 235, 190) else Color.argb(60, 232, 117, 161)
            canvas.drawCircle(cx, cy, dp(112).toFloat(), glow)
            canvas.drawCircle(cx, cy, dp(13).toFloat(), marker)
            marker.color = if (active) Color.rgb(43, 232, 191) else Color.rgb(224, 112, 154)
            canvas.drawCircle(cx, cy, dp(7).toFloat(), marker)
            marker.color = Color.WHITE
        }

        private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    }
}
