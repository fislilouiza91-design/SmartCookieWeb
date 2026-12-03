package com.nexa.vpn

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val bg = Color.rgb(7, 19, 33)
    private val panel = Color.rgb(15, 34, 51)
    private val cyan = Color.rgb(53, 198, 212)
    private lateinit var regionPicker: Spinner
    private val regions = listOf(
        "Automatic" to "", "Algeria" to "DZ", "France" to "FR",
        "Germany" to "DE", "United Kingdom" to "GB", "United States" to "US",
        "Canada" to "CA", "Netherlands" to "NL", "Spain" to "ES",
        "Italy" to "IT", "Sweden" to "SE", "Japan" to "JP",
        "Singapore" to "SG", "Australia" to "AU", "India" to "IN",
        "Brazil" to "BR", "Turkey" to "TR", "Poland" to "PL"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0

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
        val statusCard = card()
        statusCard.orientation = LinearLayout.VERTICAL
        statusCard.addView(TextView(this).apply {
            text = "PRIVATE CONNECTION"
            textSize = 11f
            letterSpacing = .16f
            setTextColor(cyan)
        })
        statusCard.addView(TextView(this).apply {
            text = "Not connected"
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(9), 0, dp(5))
        })
        statusCard.addView(TextView(this).apply {
            text = "Psiphon network engine"
            textSize = 13f
            setTextColor(Color.LTGRAY)
        })
        root.addView(statusCard, marginParams(-1, -2, 0, 0, 0, 18))

        root.addView(sectionLabel("EXIT LOCATION"))
        val countryCard = card()
        countryCard.orientation = LinearLayout.VERTICAL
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
        val typeCard = card()
        typeCard.orientation = LinearLayout.VERTICAL
        typeCard.addView(TextView(this).apply {
            text = "Psiphon network"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        typeCard.addView(TextView(this).apply {
            text = "Residential and Datacenter providers can be added when verified server sources are connected."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(7), 0, 0)
        })
        root.addView(typeCard, marginParams(-1, -2, 0, 0, 0, 22))

        val connect = Button(this).apply {
            text = "CONNECT"
            isAllCaps = false
            textSize = 16f
            setTextColor(bg)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(cyan))
            setOnClickListener {
                val region = regions[regionPicker.selectedItemPosition]
                Toast.makeText(this@MainActivity,
                    if (region.second.isEmpty()) "Automatic region selected" else "Selected: ${region.first}",
                    Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(connect, marginParams(-1, dp(56), 0, 0, 0, 12))
        root.addView(TextView(this).apply {
            text = "Secure tunnel setup is the next integration step."
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.GRAY)
        })
        setContentView(root)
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
