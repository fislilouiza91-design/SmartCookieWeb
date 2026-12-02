package com.cookiegames.smartcookie.view

import android.annotation.TargetApi
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.MailTo
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.webkit.*
import android.widget.*
import androidx.core.content.FileProvider
import androidx.webkit.WebViewFeature
import com.cookiegames.smartcookie.AppTheme
import com.cookiegames.smartcookie.BuildConfig
import com.cookiegames.smartcookie.R
import com.cookiegames.smartcookie.adblock.AdBlocker
import com.cookiegames.smartcookie.adblock.allowlist.AllowListModel
import com.cookiegames.smartcookie.browser.JavaScriptChoice
import com.cookiegames.smartcookie.browser.SiteBlockChoice
import com.cookiegames.smartcookie.constant.FILE
import com.cookiegames.smartcookie.controller.UIController
import com.cookiegames.smartcookie.database.javascript.JavaScriptDatabase
import com.cookiegames.smartcookie.database.javascript.JavaScriptRepository
import com.cookiegames.smartcookie.di.DatabaseScheduler
import com.cookiegames.smartcookie.di.injector
import com.cookiegames.smartcookie.extensions.resizeAndShow
import com.cookiegames.smartcookie.extensions.snackbar
import com.cookiegames.smartcookie.js.*
import com.cookiegames.smartcookie.log.Logger
import com.cookiegames.smartcookie.preference.UserPreferences
import com.cookiegames.smartcookie.ssl.SslState
import com.cookiegames.smartcookie.ssl.SslWarningPreferences
import com.cookiegames.smartcookie.utils.IntentUtils
import com.cookiegames.smartcookie.utils.ProxyUtils
import com.cookiegames.smartcookie.utils.Utils
import com.cookiegames.smartcookie.utils.Utils.buildErrorPage
import com.cookiegames.smartcookie.utils.isSpecialUrl
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.Observable
import io.reactivex.Scheduler
import io.reactivex.subjects.PublishSubject
import java.io.*
import java.net.HttpURLConnection
import java.net.URISyntaxException
import java.net.URL
import java.util.*
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import javax.inject.Inject
import kotlin.math.abs

class SmartCookieWebClient(
        private val activity: Activity,
        private val smartCookieView: SmartCookieView
) : WebViewClient() {

    private val uiController: UIController
    private val intentUtils = IntentUtils(activity)
    private val emptyResponseByteArray: ByteArray = byteArrayOf()
    private var urlLoaded = ""
    private var lastBlockedDomain = ""

    private var knownUndetectedVideoUrls: Array<String> = arrayOf("xvideos.com")

    private var badsslList: MutableList<String> = ArrayList()
    private var badsslErrors: MutableList<SslError> = ArrayList<SslError>()

    private val titleBlocked = activity.getString(R.string.blocked_title)
    private val reloadBlocked = activity.getString(R.string.error_reload)

    private var zoomed = false
    private var first = true
    private var initScale = 0f

    private var color = "<style>body{background-color:#424242 !important;} h1{color:#ffffff !important;} .error-code{color:#e6e6e6 !important;}</style>"

    @Inject internal lateinit var proxyUtils: ProxyUtils
    @Inject internal lateinit var userPreferences: UserPreferences
    @Inject internal lateinit var sslWarningPreferences: SslWarningPreferences
    @Inject internal lateinit var whitelistModel: AllowListModel
    @Inject internal lateinit var logger: Logger
    @Inject internal lateinit var textReflowJs: TextReflow
    @Inject internal lateinit var invertPageJs: InvertPage
    @Inject internal lateinit var darkMode: DarkMode
    @Inject internal lateinit var translate: Translate
    @Inject internal lateinit var noAMP: BlockAMP
    @Inject internal lateinit var cookieBlock: CookieBlock
    @Inject internal lateinit var blockAds: BlockAds
    @Inject internal lateinit var setWidenView: SetWidenViewport
    @Inject internal lateinit var javascriptRepository: JavaScriptRepository
    @Inject @field:DatabaseScheduler internal lateinit var databaseScheduler: Scheduler
    private var adBlock: AdBlocker

    @Volatile private var isRunning = false
    private var zoomScale = 0.0f

    private var currentUrl: String = ""

    var sslState: SslState = SslState.None
        private set(value) {
            sslStateSubject.onNext(value)
            field = value
        }

    private var whitelistIntent = false

    private val sslStateSubject: PublishSubject<SslState> = PublishSubject.create()

    init {
        activity.injector.inject(this)
        uiController = activity as UIController
        adBlock = chooseAdBlocker()
    }

    fun sslStateObservable(): Observable<SslState> = sslStateSubject.hide()

    fun updatePreferences() {
        adBlock = chooseAdBlocker()
    }

    fun setWhitelist(a: Boolean){
        whitelistIntent = a
    }

    private fun chooseAdBlocker(): AdBlocker = if (userPreferences.adBlockEnabled) {
        activity.injector.provideBloomFilterAdBlocker()
    } else {
        activity.injector.provideNoOpAdBlocker()
    }

    private fun shouldRequestBeBlocked(pageUrl: String, requestUrl: String) =
        !whitelistModel.isUrlAllowedAds(pageUrl) && adBlock.isAd(requestUrl)

    fun exists(URLName: String): Boolean {

        try {
            HttpURLConnection.setFollowRedirects(false)
            val con = URL(URLName)
                    .openConnection() as HttpURLConnection
            con.requestMethod = "HEAD"
            var response = con.responseCode
            if(response == HttpURLConnection.HTTP_OK || response == HttpURLConnection.HTTP_NOT_FOUND || response == HttpURLConnection.HTTP_MOVED_PERM) {
                return true
            }
            return false
        }
        catch (e: Exception) {
            e.printStackTrace()
            return false
        }

    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (shouldRequestBeBlocked(currentUrl, request.url.toString())) {
            val empty = ByteArrayInputStream(emptyResponseByteArray)
            if(request.isForMainFrame && request.url.host.toString() != lastBlockedDomain){
                if(userPreferences.useTheme == AppTheme.LIGHT){
                    color = ""
                }
                lastBlockedDomain = request.url.host.toString()
                return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(Utils.buildBlockPage(activity, color, activity.resources.getString(R.string.page_blocked), activity.resources.getString(R.string.page_blocked_adblocker), request.url.toString(), true).toByteArray()))
            }
            else if(request.isForMainFrame){
                return null
            }

            return WebResourceResponse("text/plain", "utf-8", empty)
        }
        return super.shouldInterceptRequest(view, request)
    }

    @Suppress("OverridingDeprecatedMember")
    @TargetApi(Build.VERSION_CODES.KITKAT_WATCH)
    override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse? {
        if (shouldRequestBeBlocked(currentUrl, url)) {
            val empty = ByteArrayInputStream(emptyResponseByteArray)
            return WebResourceResponse("text/plain", "utf-8", empty)
        }
        if(url.contains("detectPopBlock.js")){
            val empty = ByteArrayInputStream(emptyResponseByteArray)
            return WebResourceResponse("text/plain", "utf-8", empty)
        }
        return null
    }

    var name: String? = null
    var version: String? = null
    var author: String? = null
    var description: String? = null
    val include = ArrayList<Pattern>(0)

    private fun installExtension(text: String){
        val tx = text.replace("""\"""", """"""")
                .replace("\\n", System.lineSeparator())
                .replace("\\t", "")
                .replace("\\u003C", "<")
                .replace("""/"""", """"""")
                .replace("""//"""", """/"""")
                .replace("""\\'""", """\'""")
                .replace("""\\""""", """\""""")

        val headerRegex = Pattern.compile("\\s*//\\s*==UserScript==\\s*", Pattern.CASE_INSENSITIVE)
        val headerEndRegex = Pattern.compile("\\s*//\\s*==/UserScript==\\s*", Pattern.CASE_INSENSITIVE)
        val mainRegex = Pattern.compile("\\s*//\\s*@(\\S+)(?:\\s+(.*))?", Pattern.CASE_INSENSITIVE)

        val reader = BufferedReader(StringReader(tx))

        if (reader.readLine()?.let { headerRegex.matcher(it).matches() } != true) {
            Log.d(TAG, "Header (start) parser error")
        }

        reader.forEachLine { line ->
            val matcher = mainRegex.matcher(line)
            if (!matcher.matches()) {
                if (headerEndRegex.matcher(line).matches()) {
                    return@forEachLine
                }
            } else {
                val field = matcher.group(1)
                val value = matcher.group(2)
                if(field != null){
                    parseLine(field, value)
                }
            }
        }

        val metadataRegex: Pattern = Pattern.compile("==UserScript==(.*?)==\\/UserScript==", Pattern.DOTALL)

        val metadataMatcher: Matcher = metadataRegex.matcher(text)
        var code = ""

        if (metadataMatcher.find()) {
            code = text.replace(metadataMatcher.group(0), "")
        }

        val inc = TextUtils.join(",", include)

        javascriptRepository.addJavaScriptIfNotExists(JavaScriptDatabase.JavaScriptEntry(name!!, "", version, author, inc, "", "", "", code, ""))
                .subscribeOn(databaseScheduler)
                .subscribe { aBoolean: Boolean? ->
                    if (!aBoolean!!) {
                        logger.log("SmartCookieWebClient", "error saving script to database")
                    }
                }
    }

    private fun parseLine(field: String?, value: String?) {
        if ("name".equals(field, ignoreCase = true)) {
            name = value
        } else if ("version".equals(field, ignoreCase = true)) {
            version = value
        } else if ("author".equals(field, ignoreCase = true)) {
            author = value
        } else if ("description".equals(field, ignoreCase = true)) {
            description = value
        } else if ("include".equals(field, ignoreCase = true)) {
            urlToPattern(value)?.let {
                include.add(it)
            }
        } else if ("match".equals(field, ignoreCase = true) && value != null) {
            val urlPattern = "^" + value.replace("?", "\\?").replace(".", "\\.")
                    .replace("*", ".*").replace("+", ".+")
                    .replace("://.*\\.", "://((?![\\./]).)*\\.").replace("^\\.\\*://".toRegex(), "https?://")
            urlToParsedPattern(urlPattern)?.let {
                include.add(it)
            }
        }
    }

    val TLD_REGEX = "^([^:]+://[^/]+)\\\\.tld(/.*)?\$".toRegex()
    val schemeContainsPattern = Pattern.compile("^\\w+:", Pattern.CASE_INSENSITIVE)

    private fun urlToPattern(patternUrl: String?): Pattern? {
        if (patternUrl == null) return null
        try {
            val builder = StringBuilder(patternUrl)
            builder.toString().replace("?", "\\?").replace(".", "\\.").replace("*", ".*?").replace("+", ".+?")
            var converted = builder.toString()

            if (converted.contains(".tld", true)) {
                converted = TLD_REGEX.replaceFirst(converted, "$1(.[a-z]{1,6}){1,3}$2")
            }

            return if (schemeContainsPattern.matcher(converted).find())
                Pattern.compile("^$converted")
            else
                Pattern.compile("^\\w+://$converted")
        } catch (e: PatternSyntaxException) {
            Log.d(TAG, "Error: " + e)
        }

        return null
    }

    private fun urlToParsedPattern(patternUrl: String): Pattern? {
        try {
            val converted = if (patternUrl.contains(".tld", true)) {
                TLD_REGEX.replaceFirst(patternUrl, "$1(.[a-z]{1,6}){1,3}$2")
            } else {
                patternUrl
            }
            return Pattern.compile(converted)
        } catch (e: PatternSyntaxException) {
            Log.d(TAG, "Error: " + e)
        }

        return null
    }

    override fun onPageFinished(view: WebView, url: String) {
        // AliExpress Find Similar uses the currently selected SKU image.
        // Inject only on AliExpress product detail pages.
        if (isAliExpressProductPage(url) && userPreferences.javaScriptEnabled) {
            view.evaluateJavascript(FIND_SIMILAR_SCRIPT, null)
        }

        if(url.contains(BuildConfig.APPLICATION_ID + "/files/homepage.html")  || url.contains(BuildConfig.APPLICATION_ID + "/files/incognito.html")) {
            val preferenceArray = arrayListOf(userPreferences.link1, userPreferences.link2, userPreferences.link3, userPreferences.link4)
            for(i in 1..4){
                view.evaluateJavascript("javascript:(function() {"
                        + "link" + i + "var = '" + preferenceArray[i - 1] + "';"
                        + "})();", null)
            }
        }

        if(url.contains(".user.js") && view.isShown){
            val builder = MaterialAlertDialogBuilder(activity)
            builder.setTitle(activity.resources.getString(R.string.install_userscript))
            builder.setMessage(activity.resources.getString(R.string.install_userscript_description))
            builder.setPositiveButton(R.string.yes){ dialog, which ->
                view.evaluateJavascript("""(function() {
                return document.body.innerText;
                })()""".trimMargin()) {
                    val extensionSource = it.substring(1, it.length - 1)
                    installExtension(extensionSource)
                }

            }
            builder.setNegativeButton("No"){ _, _ ->
            }
            val dialog: androidx.appcompat.app.AlertDialog = builder.create()
            dialog.show()
        }

        if (view.isShown) {
            uiController.updateUrl(url, false)

            uiController.setBackButtonEnabled(view.canGoBack())
            uiController.setForwardButtonEnabled(view.canGoForward())
            view.postInvalidate()
        }

        if(userPreferences.forceZoom){
            view.loadUrl(
                    "javascript:(function() { document.querySelector('meta[name=\"viewport\"]').setAttribute(\"content\",\"width=device-width\"); })();"
            )
        }

        if(userPreferences.translateExtension && url.contains("translatetheweb.com/")){
            val lang: String
            if(Build.VERSION.SDK_INT > 20){
                lang = Locale.getDefault().toLanguageTag()
            }
            else{
                lang = Locale.getDefault().displayLanguage
            }
            when(lang){
                "pt-BR" -> view.evaluateJavascript("lang = 'pt'; " + translate.provideJs(), null)
                "pt", "português" -> view.evaluateJavascript("lang = 'pt-PT'; " + translate.provideJs(), null)
                else -> view.evaluateJavascript("lang = '" + lang + "'; " + translate.provideJs(), null)
            }
        }

        if (view.title == null || view.title.isNullOrEmpty()) {
            smartCookieView.titleInfo.setTitle(activity.getString(R.string.untitled))
        } else {
            smartCookieView.titleInfo.setTitle(view.title)
        }
        if (smartCookieView.invertPage) {
            view.evaluateJavascript(invertPageJs.provideJs(), null)
        }
        if (userPreferences.darkModeExtension && !WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            view.evaluateJavascript(darkMode.provideJs(), null)
        }

        if (userPreferences.blockMalwareEnabled) {
            val inputStream: InputStream = activity.assets.open("malware.txt")
            val inputString = inputStream.bufferedReader().use { it.readText() }
            val lines =  inputString.split(",").toTypedArray()
            if (stringContainsItemFromList(url, lines)) {
                view.settings.javaScriptEnabled = true
                if(userPreferences.useTheme == AppTheme.LIGHT){
                    color = ""
                }
                val title = activity.getString(R.string.malware_title)
                val reload = activity.getString(R.string.error_reload)
                val error = activity.getString(R.string.malware_message)

                view.loadDataWithBaseURL(null, Utils.buildErrorPage(color, title, error, reload, false), "text/html; charset=utf-8", "UTF-8", null)
                view.invalidate()
                // The local Nezzer search page needs JavaScript for its Check link action.
        // Preserve the user's JavaScript preference on all external websites.
        val isNezzerSearchHome = url.contains(BuildConfig.APPLICATION_ID + "/files/homepage.html")
        view.settings.javaScriptEnabled = userPreferences.javaScriptEnabled || isNezzerSearchHome
            }


            if (userPreferences.siteBlockChoice === SiteBlockChoice.WHITELIST) run {
                if (userPreferences.siteBlockNames !== "") {
                    val arrayOfURLs = userPreferences.siteBlockNames
                    val strgs: Array<String>
                    if (arrayOfURLs.contains(", ")) {
                        strgs = arrayOfURLs.split(", ".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                    } else if (arrayOfURLs.contains("," + System.getProperty("line.separator").toString())){
                        strgs = arrayOfURLs.split("," + System.getProperty("line.separator").toString().toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                    }  else{
                        strgs = arrayOfURLs.split(",".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                    }
                    if (stringContainsItemFromList(url, strgs)) {
                        if (url.contains("file:///android_asset") or url.contains("about:blank")) {
                            return
                        } else {
                            if(userPreferences.useTheme == AppTheme.LIGHT){
                                color = ""
                            }
                            view.settings.javaScriptEnabled = true
                            view.loadDataWithBaseURL(null,  buildErrorPage(color, titleBlocked, "NET::SITE_BLOCKED_BY_LIST", reloadBlocked, false),  "text/html; charset=utf-8", "UTF-8", null)
                            view.invalidate()
                            view.settings.javaScriptEnabled = userPreferences.javaScriptEnabled
                        }
                    }
                }
            }
            else if (userPreferences.siteBlockChoice === SiteBlockChoice.BLACKLIST) {
                if (userPreferences.siteBlockNames !== "") {
                    val arrayOfURLs = userPreferences.siteBlockNames
                    var strgs: Array<String> = arrayOfURLs.split(",".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                    if (arrayOfURLs.contains(", ")) {
                        strgs = arrayOfURLs.split(", ".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                    }
                    if (!stringContainsItemFromList(url, strgs)) {
                        if (url.contains("file:///android_asset") or url.contains("about:blank")) {
                            return
                        } else {
                            if(userPreferences.useTheme == AppTheme.LIGHT){
                                color = ""
                            }
                            view.settings.javaScriptEnabled = true
                            view.loadDataWithBaseURL(null, buildErrorPage(color, titleBlocked, "NET::SITE_BLOCKED_BY_LIST", reloadBlocked, false), "text/html; charset=utf-8", "UTF-8", null)
                            view.invalidate()
                            view.settings.javaScriptEnabled = userPreferences.javaScriptEnabled
                        }
                    }
                }
                uiController.tabChanged(smartCookieView)
            }
        }
        if(userPreferences.cookieBlockEnabled){
            view.evaluateJavascript(cookieBlock.provideJs(), null)
        }

        if(userPreferences.noAmp){
            view.evaluateJavascript(noAMP.provideJs(), null)
        }

        var jsList = emptyList<JavaScriptDatabase.JavaScriptEntry>()
        javascriptRepository.lastHundredVisitedJavaScriptEntries()
                .subscribe { list ->
                    jsList = list
                }

        for(i in jsList){
            for(x in i.include!!.split(",")){
                if(view.url.matches(x.toRegex())){
                    view.evaluateJavascript(
                            i.code.replace("""\"""", """"""")
                                    .replace("\\n", System.lineSeparator())
                                    .replace("\\t", "")
                                    .replace("\\u003C", "<")
                                    .replace("""/"""", """"""")
                                    .replace("""//"""", """/"""")
                                    .replace("""\\'""", """\'""")
                                    .replace("""\\""""", """\""""")
                            , null)
                    break
                }
            }
        }
    }

        fun stringContainsItemFromList(inputStr: String, items: Array<String>): Boolean {
            for (i in items.indices) {
                if (inputStr.contains(items[i])) {
                    return true
                }
            }
            return false
        }

    override fun onLoadResource(view: WebView?, url: String?) {
        //TODO: explore whether this fixes patchy js load on cached reload
        if(smartCookieView.toggleDesktop){
            view?.evaluateJavascript(setWidenView.provideJs(), null)
        }
        super.onLoadResource(view, url)
    }

    fun isPackageInstalled(packageName: String, packageManager: PackageManager): Boolean {
        return try {
            packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if(isPackageInstalled(activity.resources.getString(R.string.ytdl_package_name), activity.packageManager) && stringContainsItemFromList(url, knownUndetectedVideoUrls)){
            activity.findViewById<FrameLayout>(R.id.download_button).visibility = View.VISIBLE
        }
        else{
            activity.findViewById<FrameLayout>(R.id.download_button).visibility = View.GONE
        }

        if(view.settings?.userAgentString!!.contains("wv")){
            view.settings?.userAgentString = view.settings?.userAgentString?.replace("; wv", "")
        }
        zoomed = false
        first = true
        currentUrl = url
        view.settings.javaScriptEnabled = userPreferences.javaScriptEnabled

        if(userPreferences.noAmp){
            view.evaluateJavascript(noAMP.provideJs(), null)
            if(url.contains("&ampcf=1")){
                view.evaluateJavascript("window.location.replace(\"" + url.replace("&ampcf=1", "") + "\");", null)
            }
        }

        if (userPreferences.forceHTTPSenabled || userPreferences.preferHTTPSenabled) {
            if (url.contains("http://")) {
                if (url.contains("https://")) {
                    //Secure!
                    return
                } else {
                    view.pauseTimers()
                    val newUrl = url.replace("http://", "https://")
                    if (exists(newUrl)) {
                        //Supports HTTPS, but SSL isn't used, so redirect to HTTPS
                        view.resumeTimers()

                        view.loadUrl(newUrl)
                    } else {
                        //No HTTPS support
                        if (userPreferences.forceHTTPSenabled) {
                            view.settings.javaScriptEnabled = true
                            if(userPreferences.useTheme == AppTheme.LIGHT){
                                color = ""
                            }
                            val title = activity.getString(R.string.https_title)
                            val reload = activity.getString(R.string.error_reload)
                            view.loadDataWithBaseURL(null, buildErrorPage(color, title, "NET::ERR_HTTPS_NOT_SUPPORTED", reload, true), "text/html; charset=utf-8", "UTF-8", null)
                            view.invalidate()
                            view.settings.javaScriptEnabled = userPreferences.javaScriptEnabled
                        }
                    }
                }
            }
        }

            if(url.contains(BuildConfig.APPLICATION_ID + "/files/homepage.html")){
                view.evaluateJavascript("""(function() {
                return localStorage.getItem("shouldUpdate");
                })()""".trimMargin()) {
                    if(it.substring(1, it.length - 1) == "yes"){
                        view.evaluateJavascript("""(function() {
                                return localStorage.getItem("link1");
                                })()""".trimMargin()) {
                            userPreferences.link1 = it.substring(1, it.length - 1)
                            view.evaluateJavascript("""(function() {
                                                    localStorage.setItem("shouldUpdate", "no");
                                                    })()"""){}
                        }
                        view.evaluateJavascript("""(function() {
                            return localStorage.getItem("link2");
                            })()""".trimMargin()) {
                            userPreferences.link2 = it.substring(1, it.length - 1)
                            view.evaluateJavascript("""(function() {
                                            localStorage.setItem("shouldUpdate", "no");
                                            })()"""){}
                        }
                        view.evaluateJavascript("""(function() {
                            return localStorage.getItem("link3");
                            })()""".trimMargin()) {
                            userPreferences.link3 = it.substring(1, it.length - 1)
                            view.evaluateJavascript("""(function() {
                                            localStorage.setItem("shouldUpdate", "no");
                                            })()"""){}
                        }
                        view.evaluateJavascript("""(function() {
                            return localStorage.getItem("link4");
                            })()""".trimMargin()) {
                            userPreferences.link4 = it.substring(1, it.length - 1)
                            view.evaluateJavascript("""(function() {
                                            localStorage.setItem("shouldUpdate", "no");
                                            })()"""){}
                        }
                        Handler(Looper.getMainLooper()).postDelayed({
                            uiController.newTabButtonClicked()
                        }, 100)
                    }
                }
        }
        if(userPreferences.cookieBlockEnabled){
            view.evaluateJavascript(cookieBlock.provideJs(), null)
        }
        if (userPreferences.javaScriptChoice === JavaScriptChoice.BLACKLIST) {
            if (userPreferences.javaScriptBlocked !== "" && userPreferences.javaScriptBlocked !== " ") {
                val arrayOfURLs = userPreferences.javaScriptBlocked
                var strgs: Array<String> = arrayOfURLs.split(",".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                if (arrayOfURLs.contains(", ")) {
                    strgs = arrayOfURLs.split(", ".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                }
                if (!stringContainsItemFromList(url, strgs)) {
                    if (url.contains("file:///android_asset") or url.contains("about:blank")) {
                        return
                    } else {
                        view.settings.javaScriptEnabled = false
                    }
                }
                else{ return }
            }
        }
        else  if (userPreferences.javaScriptChoice === JavaScriptChoice.WHITELIST) run {
            if (userPreferences.javaScriptBlocked !== "" && userPreferences.javaScriptBlocked !== " ") {
                val arrayOfURLs = userPreferences.javaScriptBlocked
                var strgs: Array<String> = arrayOfURLs.split(",".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                if (arrayOfURLs.contains(", ")) {
                    strgs = arrayOfURLs.split(", ".toRegex()).dropLastWhile({ it.isEmpty() }).toTypedArray()
                }
                if (stringContainsItemFromList(url, strgs)) {
                    if (url.contains("file:///android_asset") or url.contains("about:blank")) {
                        return
                    } else {
                        view.settings.javaScriptEnabled = false
                    }
                }
                else{
                    return
                }
            }
        }

        if(url.contains("https://homepage")){
            uiController.newTabButtonClicked()
            uiController.tabCloseClicked(0)
        }

        // Only set the SSL state if there isn't an error for the current URL.
        if (!badsslList.contains(url)) {
            sslState = if (URLUtil.isHttpsUrl(url)) {
                SslState.Valid
            } else {
                SslState.None
            }
        } else{
            sslState = SslState.Invalid(badsslErrors[badsslList.indexOf(url)])
        }

        smartCookieView.titleInfo.setFavicon(null)
        if (smartCookieView.isShown) {
            uiController.updateUrl(url, true)
            uiController.showActionBar()
            uiController.showActionBar()
        }
        uiController.tabChanged(smartCookieView)
    }

    override fun onReceivedHttpAuthRequest(
            view: WebView,
            handler: HttpAuthHandler,
            host: String,
            realm: String
    ) {
        MaterialAlertDialogBuilder(activity).apply {
            val dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_auth_request, null)

            val realmLabel = dialogView.findViewById<TextView>(R.id.auth_request_realm_textview)
            val name = dialogView.findViewById<EditText>(R.id.auth_request_username_edittext)
            val password = dialogView.findViewById<EditText>(R.id.auth_request_password_edittext)

            realmLabel.text = activity.getString(R.string.label_realm, realm)

            setView(dialogView)
            setTitle(R.string.title_sign_in)
            setCancelable(true)
            setPositiveButton(R.string.title_sign_in) { _, _ ->
                val user = name.text.toString()
                val pass = password.text.toString()
                handler.proceed(user.trim(), pass.trim())
                logger.log(TAG, "Attempting HTTP Authentication")
            }
            setNegativeButton(R.string.action_cancel) { _, _ ->
                handler.cancel()
            }
        }.resizeAndShow()
    }

    override fun onReceivedError(webview: WebView, errorCode: Int, error: String, failingUrl: String) {

        if(errorCode != -1) {
            Thread.sleep(500)
            webview.settings.javaScriptEnabled = true
            if (userPreferences.useTheme == AppTheme.LIGHT) {
                color = ""
            }
            val reloadCode = "window.location.href = '" + failingUrl + "';"
            val title = activity.getString(R.string.error_title)
            val reload = activity.getString(R.string.error_reload)
            webview.loadUrl("about:blank")
            webview.loadDataWithBaseURL(failingUrl, buildErrorPage(color, title, error, reload, true, reloadCode), "text/html", "UTF-8", null)
            uiController.updateUrl(failingUrl, false)
            currentUrl = failingUrl
            urlLoaded = failingUrl
            webview.settings.javaScriptEnabled = userPreferences.javaScriptEnabled
        }

    }

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
        if (first) {
            initScale = newScale
            first=false
            zoomed = false
        }
        else {
            if (newScale>oldScale) {
                zoomed = true
            }
            else {
                if (newScale<initScale) {
                    zoomed = false
                }
            }
        }

      if (view.isShown && smartCookieView.userPreferences.textReflowEnabled) {
            if (isRunning)
                return
            val changeInPercent = abs(100 - 100 / zoomScale * newScale)
            if (changeInPercent > 2.5f && !isRunning) {
                isRunning = view.postDelayed({
                    zoomScale = newScale

                    val textScale = (newScale / initScale)
                    view.evaluateJavascript(textReflowJs.provideJs() + textScale.toString() + " + 'px'; }());") { isRunning = false }
                }, 100)
            }
            else{
                view.evaluateJavascript(textReflowJs.provideJs() + "window.document.documentElement.clientWidth + 'px'; }());") { isRunning = false }
            }
        }
    }

    override fun onReceivedSslError(webView: WebView, handler: SslErrorHandler, error: SslError) {

        badsslList.add(error.url)
        badsslErrors.add(error)

        sslState = SslState.Invalid(error)

        when (sslWarningPreferences.recallBehaviorForDomain(webView.url)) {
            SslWarningPreferences.Behavior.PROCEED -> return handler.proceed()
            SslWarningPreferences.Behavior.CANCEL -> return handler.cancel()
            null -> Unit
        }

        val errorCodeMessageCodes = getAllSslErrorMessageCodes(error)

        val stringBuilder = StringBuilder()
        for (messageCode in errorCodeMessageCodes) {
            stringBuilder.append(" - ").append(activity.getString(messageCode)).append('\n')
        }
        val alertMessage = activity.getString(R.string.message_insecure_connection, stringBuilder.toString())

        if(!userPreferences.ssl){
            handler.proceed()
            Toast.makeText(activity, errorCodeMessageCodes[0], Toast.LENGTH_SHORT).show()
            return
        }

        MaterialAlertDialogBuilder(activity).apply {
            val view = LayoutInflater.from(activity).inflate(R.layout.dialog_ssl_warning, null)
            val dontAskAgain = view.findViewById<CheckBox>(R.id.checkBoxDontAskAgain)
            setTitle(activity.getString(R.string.title_warning))
            setMessage(alertMessage)
            setCancelable(true)
            setView(view)
            setOnCancelListener { handler.cancel() }
            setPositiveButton(activity.getString(R.string.action_yes)) { _, _ ->
                if (dontAskAgain.isChecked) {
                    sslWarningPreferences.rememberBehaviorForDomain(webView.url.orEmpty(), SslWarningPreferences.Behavior.PROCEED)
                }
                handler.proceed()
                webView.clearSslPreferences()
            }
            setNegativeButton(activity.getString(R.string.action_no)) { _, _ ->
                if (dontAskAgain.isChecked) {
                    sslWarningPreferences.rememberBehaviorForDomain(webView.url.orEmpty(), SslWarningPreferences.Behavior.CANCEL)
                }
                handler.cancel()
            }
        }.resizeAndShow()
    }

    override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) {
        MaterialAlertDialogBuilder(activity).apply {
            setTitle(activity.getString(R.string.title_form_resubmission))
            setMessage(activity.getString(R.string.message_form_resubmission))
            setCancelable(true)
            setPositiveButton(activity.getString(R.string.action_yes)) { _, _ ->
                resend.sendToTarget()
            }
            setNegativeButton(activity.getString(R.string.action_no)) { _, _ ->
                dontResend.sendToTarget()
            }
        }.resizeAndShow()

    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        shouldOverrideLoading(view, request.url.toString()) || super.shouldOverrideUrlLoading(view, request)

    @Suppress("OverridingDeprecatedMember", "DEPRECATION")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
        shouldOverrideLoading(view, url) || super.shouldOverrideUrlLoading(view, url)

    private fun shouldOverrideLoading(view: WebView, url: String): Boolean {
        // Check if configured proxy is available
        if (!proxyUtils.isProxyReady(activity)) {
            // User has been notified
            return true
        }

        val headers = smartCookieView.requestHeaders

        // Nezzer's Check link must open AliExpress product details in this
        // WebView so onPageFinished can inject the Find Similar panel.
        // The image-search route must also stay here. Do not let generic
        // intent/app resolution intercept either navigation.
        if (isAliExpressProductPage(url) || isAliExpressSimilarSearchUrl(url)) {
            return continueLoadingUrl(view, url, headers)
        }

        if (smartCookieView.isIncognito || userPreferences.blockIntent && !isMailOrIntent(url, view)) {

            // If we are in incognito, immediately load, we don't want the url to leave the app
            return continueLoadingUrl(view, url, headers)
        }
        if (URLUtil.isAboutUrl(url)) {
            // If this is an about page, immediately load, we don't need to leave the app
            return continueLoadingUrl(view, url, headers)
        }

        return if (isMailOrIntent(url, view) || intentUtils.startActivityForUrl(view, url)) {
            // If it was a mailto: link, or an intent, or could be launched elsewhere, do that
            true
        } else {
            // If none of the special conditions was met, continue with loading the url
            continueLoadingUrl(view, url, headers)
        }

    }

    private fun continueLoadingUrl(webView: WebView, url: String, headers: Map<String, String>): Boolean {
        if (!URLUtil.isNetworkUrl(url)
                && !URLUtil.isFileUrl(url)
                && !URLUtil.isAboutUrl(url)
                && !URLUtil.isDataUrl(url)
                && !URLUtil.isJavaScriptUrl(url)) {
            webView.stopLoading()
            return true
        }
        return when {
            headers.isEmpty() -> false
            else -> {
                webView.loadUrl(url, headers)
                true
            }
        }
    }

    private fun isMailOrIntent(url: String, view: WebView): Boolean {
        if (url.startsWith("mailto:")) {
            val mailTo = MailTo.parse(url)
            val i = Utils.newEmailIntent(mailTo.to, mailTo.subject, mailTo.body, mailTo.cc)
            activity.startActivity(i)
            view.reload()
            return true
        }
        else if (url.startsWith("tel:")){
            val intent = Intent(Intent.ACTION_DIAL)
            intent.data = Uri.parse(url)
            activity.startActivity(intent)
            return true
        }
        else if (url.startsWith("intent://") || url.startsWith("gh4b://") || url.contains("://oauth")) {
            val intent = try {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } catch (ignored: URISyntaxException) {
                null
            }

            if (intent != null) {
                intent.addCategory(Intent.CATEGORY_BROWSABLE)
                intent.component = null
                intent.selector = null
                try {
                    activity.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    logger.log(TAG, "ActivityNotFoundException")
                }

                return true
            }
        } else if (URLUtil.isFileUrl(url) && !url.isSpecialUrl()) {
            val file = File(url.replace(FILE, ""))

            if (file.exists()) {
                val newMimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(Utils.guessFileExtension(file.toString()))

                val intent = Intent(Intent.ACTION_VIEW)
                intent.flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                val contentUri = FileProvider.getUriForFile(activity, BuildConfig.APPLICATION_ID + ".fileprovider", file)
                intent.setDataAndType(contentUri, newMimeType)

                try {
                    activity.startActivity(intent)
                } catch (e: Exception) {
                    println("SmartCookieWebClient: cannot open downloaded file")
                }

            } else {
                activity.snackbar(R.string.message_open_download_fail)
            }
            return true
        }
        return false
    }

    private fun getAllSslErrorMessageCodes(error: SslError): List<Int> {
        val errorCodeMessageCodes = ArrayList<Int>(1)

        if (error.hasError(SslError.SSL_DATE_INVALID)) {
            errorCodeMessageCodes.add(R.string.message_certificate_date_invalid)
        }
        if (error.hasError(SslError.SSL_EXPIRED)) {
            errorCodeMessageCodes.add(R.string.message_certificate_expired)
        }
        if (error.hasError(SslError.SSL_IDMISMATCH)) {
            errorCodeMessageCodes.add(R.string.message_certificate_domain_mismatch)
        }
        if (error.hasError(SslError.SSL_NOTYETVALID)) {
            errorCodeMessageCodes.add(R.string.message_certificate_not_yet_valid)
        }
        if (error.hasError(SslError.SSL_UNTRUSTED)) {
            errorCodeMessageCodes.add(R.string.message_certificate_untrusted)
        }
        if (error.hasError(SslError.SSL_INVALID)) {
            errorCodeMessageCodes.add(R.string.message_certificate_invalid)
        }

        return errorCodeMessageCodes
    }

    private fun isAliExpressSimilarSearchUrl(rawUrl: String): Boolean {
        return try {
            val uri = Uri.parse(rawUrl)
            val host = uri.host?.toLowerCase(Locale.US) ?: return false
            val isAliExpress = host == "aliexpress.com" ||
                    host.endsWith(".aliexpress.com") ||
                    host == "aliexpress.us" ||
                    host.endsWith(".aliexpress.us")
            isAliExpress && (uri.path ?: "").contains("/imagesearch/similarpop.html")
        } catch (_: Exception) {
            false
        }
    }

    private fun isAliExpressProductPage(rawUrl: String): Boolean {
        return try {
            val uri = Uri.parse(rawUrl)
            val host = uri.host?.toLowerCase(Locale.US) ?: return false
            val isAliExpress = host == "aliexpress.com" ||
                    host.endsWith(".aliexpress.com") ||
                    host == "aliexpress.us" ||
                    host.endsWith(".aliexpress.us")
            val path = uri.path ?: ""
            isAliExpress && (path.contains("/item/") || path.contains("/i/"))
        } catch (_: Exception) {
            false
        }
    }

    companion object {

        private const val TAG = "SmartCookieWebClient"

        // Verified AliExpress app route:
        // /imagesearch/similarpop.html?isSimilarPage=true&subScenario=skuOutOfStock
        // &skuId=...&osf=...&image=...
        private const val FIND_SIMILAR_SCRIPT = """(function() {
            'use strict';
            var panelId = 'nezzer-find-similar-panel';
            if (!document.body) return;

            // A product page can be replaced inside the same WebView. Reuse the
            // panel only for the exact same URL; otherwise discard stale UI.
            var previousPanel = document.getElementById(panelId);
            if (previousPanel) {
                if (previousPanel.getAttribute('data-page-url') === location.href) return;
                previousPanel.remove();
            }
            var previousStyle = document.getElementById(panelId + '-style');
            if (previousStyle) previousStyle.remove();

            var style = document.createElement('style');
            style.id = panelId + '-style';
            style.textContent = '#' + panelId + '{position:fixed;z-index:2147483000;right:12px;bottom:18px;width:min(310px,calc(100vw - 24px));padding:12px;background:#fff;color:#172033;border:1px solid #d8deea;border-radius:15px;box-shadow:0 5px 24px rgba(0,0,0,.24);font:14px Arial,sans-serif;direction:ltr}#' + panelId + ' .nz-title{font-weight:700;font-size:15px;margin:0 0 8px}#' + panelId + ' .nz-list{display:flex;gap:7px;overflow-x:auto;padding:2px 0 9px}#' + panelId + ' .nz-thumb{flex:0 0 58px;width:58px;height:58px;padding:2px;border:2px solid #d9deea;border-radius:9px;background:#fff}#' + panelId + ' .nz-thumb.active{border-color:#625bff}#' + panelId + ' img{width:100%;height:100%;object-fit:contain}#' + panelId + ' .nz-note{font-size:11px;line-height:1.45;color:#596579;margin:4px 0 8px}#' + panelId + ' .nz-go{width:100%;border:0;border-radius:10px;padding:11px;background:#625bff;color:#fff;font-weight:700;font-size:14px}#' + panelId + ' .nz-close{float:right;border:0;background:transparent;color:#596579;font-size:18px;padding:0 4px}';
            document.head.appendChild(style);

            var panel = document.createElement('section');
            panel.id = panelId;
            panel.setAttribute('data-page-url', location.href);
            panel.setAttribute('aria-label', 'Nezzer Find Similar');
            panel.innerHTML = '<button class="nz-close" type="button" aria-label="Close">×</button><div class="nz-title">Find Similar on AliExpress</div><div class="nz-list"></div><div class="nz-note">Choose a product image. The selected SKU must be available on this product page.</div><button class="nz-go" type="button">Find similar products</button>';
            document.body.appendChild(panel);

            var list = panel.querySelector('.nz-list');
            var note = panel.querySelector('.nz-note');
            var go = panel.querySelector('.nz-go');
            var chosenImage = '';
            var chosenNode = null;

            function imageUrl(img) {
                if (!img) return '';
                // AliExpress lazy-loads gallery images through data-* attributes.
                // A transparent data: placeholder in src/currentSrc must not hide
                // the real URL stored in a later candidate.
                var candidates = [
                    img.currentSrc,
                    img.getAttribute('src'),
                    img.getAttribute('data-src'),
                    img.getAttribute('data-lazy'),
                    img.getAttribute('data-original'),
                    img.getAttribute('data-ks-lazyload')
                ];
                for (var i = 0; i < candidates.length; i++) {
                    var value = candidates[i];
                    if (!value || /^data:/i.test(value)) continue;
                    try {
                        var parsed = new URL(value, location.href);
                        if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') continue;
                        // Skip a known tiny placeholder so a later lazy URL can win.
                        if ((value === img.currentSrc || value === img.getAttribute('src')) &&
                            img.naturalWidth > 0 && img.naturalWidth < 75) continue;
                        return parsed.href;
                    } catch (_) {}
                }
                return '';
            }

            function collectImages() {
                var seen = {};
                var found = [];
                Array.prototype.forEach.call(document.querySelectorAll('img'), function(img) {
                    var src = imageUrl(img);
                    if (!src || seen[src]) return;
                    var width = img.naturalWidth || img.width || 0;
                    var height = img.naturalHeight || img.height || 0;
                    var text = ((img.alt || '') + ' ' + src).toLowerCase();
                    if (width < 75 || height < 75 || /logo|avatar|icon|flag|rating|star/.test(text)) return;
                    seen[src] = true;
                    found.push({src:src,node:img});
                });
                return found.slice(0, 24);
            }

            function normalizedImageUrl(value) {
                if (!value) return '';
                try {
                    var parsed = new URL(value, location.href);
                    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') return '';
                    // Hosts are case-insensitive, but URL paths may be case-sensitive.
                    return parsed.origin.toLowerCase() + parsed.pathname;
                } catch (_) { return ''; }
            }

            // AliExpress product detail data commonly contains
            // selectSkuPriceCo.{skuId,skuStock,previewImgUrl}. Match the
            // selected image to previewImgUrl before accepting that SKU.
            function skuInfoForImage(image) {
                var target = normalizedImageUrl(image);
                if (!target) return null;

                // AliExpress product data is not identical across regional page versions.
                // Match only records that expose both a numeric SKU ID and an image
                // field that resolves to the exact selected image.
                var imageKeys = [
                    'previewImgUrl', 'imgPath', 'imageUrl', 'skuImage',
                    'skuImg', 'propertyValueImage', 'skuPropertyImage'
                ];
                function find(value, depth) {
                    if (!value || depth > 22) return null;
                    if (typeof value === 'string') {
                        if (value.length > 0 && value.length <= 1500000 && /^[\s]*[\[{]/.test(value)) {
                            try { return find(JSON.parse(value), depth + 1); } catch (_) {}
                        }
                        return null;
                    }
                    if (Array.isArray(value)) {
                        for (var a = 0; a < value.length; a++) {
                            var arrayMatch = find(value[a], depth + 1);
                            if (arrayMatch) return arrayMatch;
                        }
                        return null;
                    }
                    if (typeof value !== 'object') return null;

                    var sku = value.selectSkuPriceCo;
                    if (sku && sku.skuId && sku.previewImgUrl &&
                        normalizedImageUrl(sku.previewImgUrl) === target) return sku;

                    var skuId = value.skuId || value.sku_id || value.skuID;
                    if (skuId && /^\d{5,}$/.test(String(skuId))) {
                        for (var imageIndex = 0; imageIndex < imageKeys.length; imageIndex++) {
                            var imageValue = value[imageKeys[imageIndex]];
                            if (typeof imageValue === 'string' &&
                                normalizedImageUrl(imageValue) === target) {
                                return {
                                    skuId: String(skuId),
                                    skuStock: value.skuStock !== undefined ? value.skuStock : value.stock,
                                    previewImgUrl: imageValue
                                };
                            }
                        }
                    }

                    var keys = Object.keys(value);
                    for (var k = 0; k < keys.length; k++) {
                        var match = find(value[keys[k]], depth + 1);
                        if (match) return match;
                    }
                    return null;
                }

                var globalCandidates = [
                    window.runParams,
                    window.__NEXT_DATA__,
                    window._dida_config_,
                    window.__INITIAL_STATE__
                ];
                for (var g = 0; g < globalCandidates.length; g++) {
                    var globalMatch = find(globalCandidates[g], 0);
                    if (globalMatch) return globalMatch;
                }

                // Some page versions serialize product data into inline scripts.
                var scripts = document.querySelectorAll('script:not([src])');
                for (var s = 0; s < scripts.length; s++) {
                    var source = scripts[s].textContent || '';
                    if (source.length > 1500000 ||
                        (source.indexOf('selectSkuPriceCo') < 0 && source.indexOf('skuId') < 0)) continue;
                    try {
                        var parsed = JSON.parse(source);
                        var scriptMatch = find(parsed, 0);
                        if (scriptMatch) return scriptMatch;
                    } catch (_) {}
                }
                return null;
            }

            function skuIdFor(node, image) {
                // First inspect the clicked image and its nearby gallery nodes.
                var current = node;
                for (var depth = 0; current && depth < 7; depth++, current = current.parentElement) {
                    if (!current.getAttribute) continue;
                    var attrs = ['data-sku-id','data-skuid','data-sku','sku-id','data-skuid'];
                    for (var i = 0; i < attrs.length; i++) {
                        var value = current.getAttribute(attrs[i]);
                        if (value && /^\d{5,}$/.test(value)) return value;
                    }
                }

                // The selected color/size control can be separate from the gallery image.
                // Accept its explicit SKU identifier only when the page marks it selected.
                var selected = document.querySelectorAll(
                    '[aria-checked="true"],[aria-pressed="true"],[data-selected="true"],' +
                    '.sku-item.selected,.sku-item.active,.sku-property-item.selected,' +
                    '.sku-property-item.active,[class*="sku"][class*="selected"]'
                );
                for (var n = 0; n < selected.length; n++) {
                    var option = selected[n];
                    if (!option.getAttribute) continue;
                    var optionAttrs = ['data-sku-id','data-skuid','data-sku','sku-id','data-skuid'];
                    for (var j = 0; j < optionAttrs.length; j++) {
                        var optionId = option.getAttribute(optionAttrs[j]);
                        if (optionId && /^\d{5,}$/.test(optionId)) return optionId;
                    }
                }

                var info = skuInfoForImage(image);
                var resolvedSkuId = info && String(info.skuId || '');
                return /^\d{5,}$/.test(resolvedSkuId) ? resolvedSkuId : '';
            }
            function selectImage(item, button) {
                chosenImage = item.src;
                chosenNode = item.node;
                Array.prototype.forEach.call(list.children, function(child) { child.classList.remove('active'); });
                button.classList.add('active');
                var sku = skuIdFor(chosenNode, chosenImage);
                note.textContent = sku
                    ? 'Image selected. SKU ' + sku + ' detected. Ready to open AliExpress Find Similar.'
                    : 'Image selected, but the selected SKU ID was not exposed by this page. Select a SKU option on the product page, then try again.';
            }

            var lastImageSignature = '';
            function renderImages() {
                var items = collectImages();
                var signature = items.map(function(item) { return item.src; }).join('|');
                if (signature === lastImageSignature) return;
                lastImageSignature = signature;
                list.replaceChildren();
                items.forEach(function(item, index) {
                    var button = document.createElement('button');
                    button.type = 'button';
                    button.className = 'nz-thumb';
                    button.setAttribute('aria-label', 'Select product image ' + (index + 1));
                    var img = document.createElement('img');
                    img.src = item.src;
                    img.alt = 'Product image ' + (index + 1);
                    button.appendChild(img);
                    button.addEventListener('click', function() { selectImage(item, button); });
                    list.appendChild(button);
                });
                if (items.length) {
                    var previousIndex = items.findIndex(function(item) { return item.src === chosenImage; });
                    var activeIndex = previousIndex >= 0 ? previousIndex : 0;
                    selectImage(items[activeIndex], list.children[activeIndex]);
                } else {
                    chosenImage = '';
                    chosenNode = null;
                    note.textContent = 'No product images were detected yet. Scroll the product gallery and reopen this panel.';
                }
            }

            panel.querySelector('.nz-close').addEventListener('click', function() { panel.remove(); });
            go.addEventListener('click', function() {
                if (!chosenImage) {
                    note.textContent = 'Select a product image first.';
                    return;
                }

                // Prefer the exact SKU, but do not leave the button inert when a
                // regional product page hides SKU identifiers. Try the image route
                // with product context and omit SKU rather than inventing one.
                var skuId = skuIdFor(chosenNode, chosenImage);
                var stock = '';
                var current = chosenNode;
                for (var depth = 0; current && depth < 7; depth++, current = current.parentElement) {
                    stock = current.getAttribute && (current.getAttribute('data-sku-stock') || current.getAttribute('data-stock') || '');
                    if (stock !== '') break;
                }
                var skuInfo = skuInfoForImage(chosenImage);
                if (stock === '' && skuInfo && skuInfo.skuStock !== undefined && skuInfo.skuStock !== null) {
                    stock = String(skuInfo.skuStock);
                }
                var normalizedStock = String(stock).trim();
                var hasKnownStock = /^-?\d+(?:\.\d+)?$/.test(normalizedStock);
                var osf = hasKnownStock && Number(normalizedStock) < 1
                    ? 'app_pdp_sold_out' : 'app_pdp_buy_limit';
                var productMatch = location.pathname.match(/\/(?:item|i)\/(\d+)(?:\.html)?/i);
                var params = new URLSearchParams({
                    isSimilarPage: 'true',
                    subScenario: 'skuOutOfStock',
                    osf: osf,
                    image: chosenImage
                });
                if (productMatch) params.set('productId', productMatch[1]);
                if (skuId) params.set('skuId', skuId);

                var targetUrl = 'https://m.aliexpress.com/imagesearch/similarpop.html?' + params.toString();
                note.textContent = skuId
                    ? 'Opening AliExpress Find Similar for SKU ' + skuId + '…'
                    : 'SKU is hidden by this page. Trying image search with the selected image and product ID…';

                // Do not disable the control before navigation: WebView page scripts
                // can cancel or defer navigation, leaving a permanently inert button.
                go.disabled = false;
                go.textContent = 'Opening AliExpress…';
                try {
                    window.location.assign(targetUrl);
                } catch (navigationError) {
                    note.textContent = 'Could not open AliExpress search: ' +
                        String(navigationError && navigationError.message || navigationError);
                    go.textContent = 'Find similar products';
                }
                // Some AliExpress SPA pages intercept location changes. Keep a visible
                // fallback link so the user can still open the exact generated route.
                var fallback = panel.querySelector('.nz-open-fallback');
                if (!fallback) {
                    fallback = document.createElement('a');
                    fallback.className = 'nz-open-fallback';
                    fallback.style.cssText = 'display:block;margin-top:8px;text-align:center;color:#5148d8;word-break:break-all;font-size:11px';
                    fallback.textContent = 'Open AliExpress image search';
                    panel.appendChild(fallback);
                }
                fallback.href = targetUrl;
                fallback.target = '_self';
            });

            renderImages();
            if (window.MutationObserver) {
                var observer = new MutationObserver(function() {
                    if (!document.getElementById(panelId)) { observer.disconnect(); return; }
                    renderImages();
                });
                observer.observe(document.body, {childList:true,subtree:true,attributes:true,attributeFilter:['src','data-src','data-lazy']});
                setTimeout(function() { observer.disconnect(); }, 20000);
            }
        })();"""

    }
}
