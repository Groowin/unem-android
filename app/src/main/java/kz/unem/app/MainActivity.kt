package kz.unem.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.app.Notification
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.ValueCallback
import android.webkit.WebViewClient
import android.content.ComponentName
import android.text.TextUtils
import android.os.PowerManager
import android.service.notification.NotificationListenerService

class MainActivity : Activity() {
    private lateinit var web: WebView
    private fun callBio(ok: Boolean) { runOnUiThread { web.evaluateJavascript("window.__bio && window.__bio(" + ok + ")", null); imeRestart() } }
    private fun imeRestart() {
        if (!::web.isInitialized) return
        try {
            if (!web.hasFocus()) web.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).restartInput(web)
        } catch (e: Exception) {}
    }
    // Диалог (биометрия, рұқсат) жабылғанда WebView фокусы қайтпаса, пернетақта енгізуді жеткізбейді
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has && ::web.isInitialized && !web.hasFocus()) web.requestFocus()
    }
    private val url = "https://groowin.github.io/aqsha-qayda/"
    private var pendingToken: String? = null
    private var pageReady = false
    private var retried = false
    private var fileCb: ValueCallback<Array<Uri>>? = null
    /** «Бөлісу» арқылы келген файл: JS takeShare() арқылы бір рет алады */
    @Volatile private var shareJson: String? = null
    private val HTTP_HOSTS = setOf("api.groq.com", "open.er-api.com", "news.google.com", "generativelanguage.googleapis.com", "openrouter.ai", "okgphzubuldtdzsfqkap.supabase.co")

    inner class Bridge {
        @JavascriptInterface fun pending(): String = Store.pending(this@MainActivity)
        @JavascriptInterface fun takeShare(): String { val j = shareJson ?: return ""; shareJson = null; return j }
        @JavascriptInterface fun setBars(bg: String, darkIcons: Boolean) {
            runOnUiThread {
                try {
                    val c = android.graphics.Color.parseColor(bg)
                    window.statusBarColor = c
                    window.navigationBarColor = c
                    var f = window.decorView.systemUiVisibility
                    f = if (darkIcons) f or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else f and android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                    if (android.os.Build.VERSION.SDK_INT >= 26) f = if (darkIcons) f or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else f and android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                    window.decorView.systemUiVisibility = f
                } catch (e: Exception) {}
            }
        }
        @JavascriptInterface fun setRules(json: String) { Store.setRules(this@MainActivity, json) }
        @JavascriptInterface fun corrections(): String = Store.corr(this@MainActivity)
        @JavascriptInterface fun ackCorr(n: Int) { Store.ackCorr(this@MainActivity, n) }
        @JavascriptInterface fun log(): String = Store.log(this@MainActivity)
        @JavascriptInterface fun ack(ids: String) { try { Store.ack(this@MainActivity, ids) } catch (e: Exception) {} }
        @JavascriptInterface fun biometricAvailable(): Boolean {
            if (Build.VERSION.SDK_INT < 29) return false
            return try {
                val bm = getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                bm != null && bm.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
            } catch (e: Exception) { false }
        }
        @JavascriptInterface fun biometric() {
            if (Build.VERSION.SDK_INT < 29) { callBio(false); return }
            runOnUiThread {
                try {
                    val ex = mainExecutor
                    val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this@MainActivity)
                        .setTitle("Үнем")
                        .setNegativeButton("PIN енгізу", ex) { _, _ -> callBio(false) }
                        .build()
                    prompt.authenticate(android.os.CancellationSignal(), ex, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { callBio(true) }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { callBio(false) }
                    })
                } catch (e: Exception) { callBio(false) }
            }
        }
        @JavascriptInterface fun notifyOn(): Boolean = Store.notifyOn(this@MainActivity)
        @JavascriptInterface fun installUpdate(url: String, build: Int) { ApkInstaller.start(this@MainActivity, web, url, build.toLong()) }
        @JavascriptInterface fun versionCode(): Int = UpdateJob.installed(this@MainActivity).toInt()
        /** Пернетақта ашылып, бірақ әріп өріске түспесе: WebView фокусын және IME байланысын қайта қосады */
        @JavascriptInterface fun imeReset() { runOnUiThread { imeRestart() } }
        @JavascriptInterface fun setNotify(on: Boolean) { Store.setNotify(this@MainActivity, on) }
        @JavascriptInterface fun listenerEnabled(): Boolean {
            val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(this@MainActivity, BankListener::class.java).flattenToString()
            return flat.split(":").any { TextUtils.equals(it, me) }
        }
        @JavascriptInterface fun diag(): String = Store.diag(this@MainActivity, listenerEnabled(),
            try { (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).areNotificationsEnabled() } catch (e: Exception) { true })
        @JavascriptInterface fun keepOn(): Boolean = Store.keepOn(this@MainActivity)
        @JavascriptInterface fun setKeep(on: Boolean) { Store.setKeep(this@MainActivity, on); KeepAliveService.sync(this@MainActivity) }
        /** Тыңдаушыны қайта қосу: жүйе үзіп тастаса, қайта байланыстырады. */
        @JavascriptInterface fun rebind() {
            val c = ComponentName(this@MainActivity, BankListener::class.java)
            try { NotificationListenerService.requestRebind(c) } catch (e: Exception) {}
            try {
                val pm = packageManager
                pm.setComponentEnabledSetting(c, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(c, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP)
            } catch (e: Exception) {}
        }
        /** Өз-өзін тексеру: жалған «банк хабарламасын» жібереді; ол тыңдаушы → сақтау → қосымша жолымен өтуі керек. */
        @JavascriptInterface fun selfTest(): Boolean = try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (nm.getNotificationChannel("unem_test") == null) nm.createNotificationChannel(android.app.NotificationChannel("unem_test", "Сынақ", android.app.NotificationManager.IMPORTANCE_LOW))
            val ex = Bundle().apply { putBoolean("unem_test", true) }
            nm.notify(9001, Notification.Builder(this@MainActivity, "unem_test").setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("UNEM TEST").setContentText("Покупка 123 ₸ UNEM TEST. Карта *1234").addExtras(ex).setTimeoutAfter(15000).build())
            true
        } catch (e: Exception) { false }
        @JavascriptInterface fun http(id: String, method: String, url: String, auth: String, body: String) {
            // Groq браузерден CORS-ты қабылдамайды, сондықтан сұрауды native жібереді
            // Тек сенімді хосттарға (https) рұқсат: көпір арқылы кез келген сайтқа сұрау жіберуге болмайды
            val allowed = try { val u = java.net.URL(url); u.protocol == "https" && u.host in HTTP_HOSTS } catch (e: Exception) { false }
            Thread {
                var code = -1
                var resp = if (allowed) "" else "blocked"
                if (allowed) { try {
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    c.instanceFollowRedirects = false
                    c.requestMethod = method
                    c.connectTimeout = 15000
                    c.readTimeout = 30000
                    c.setRequestProperty("Content-Type", "application/json")
                    if (auth.isNotEmpty()) c.setRequestProperty("Authorization", auth)
                    if (method == "POST") {
                        c.doOutput = true
                        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    code = c.responseCode
                    val st = if (code in 200..299) c.inputStream else c.errorStream
                    resp = st?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (e: Exception) { resp = e.message ?: "" } }
                val js = "window.__nf&&window.__nf(" + JSONObject.quote(id) + "," + code + "," + JSONObject.quote(resp) + ")"
                runOnUiThread { web.evaluateJavascript(js, null) }
            }.start()
        }
        @JavascriptInterface fun isXiaomi(): Boolean = Build.MANUFACTURER.equals("xiaomi", true) || Build.MANUFACTURER.equals("redmi", true) || Build.MANUFACTURER.equals("poco", true)
        @JavascriptInterface fun openAutostart() {
            runOnUiThread {
                val tries = listOf(
                    Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
                for (i in tries) { try { startActivity(i); return@runOnUiThread } catch (e: Exception) {} }
            }
        }
        @JavascriptInterface fun appSettings() {
            runOnUiThread { try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (e: Exception) {} }
        }
        @JavascriptInterface fun batteryOk(): Boolean = try {
            (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        } catch (e: Exception) { true }
        @JavascriptInterface fun askBattery() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) {}
                }
            }
        }
        @JavascriptInterface fun share(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Үнем көшірмесі")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(i, "Үнем көшірмесін жіберу"))
            }
        }
        @JavascriptInterface fun googleSignIn() {
            runOnUiThread {
                try {
                    // Бір реттік код (nonce): басқа қосымша/сілтеме жалған токен жібермесін
                    val nonce = java.util.UUID.randomUUID().toString()
                    getSharedPreferences("unem_auth", MODE_PRIVATE).edit().putString("n", nonce).putLong("t", System.currentTimeMillis()).apply()
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url + "auth.html?s=" + nonce)))
                } catch (e: Exception) {}
            }
        }
        @JavascriptInterface fun openSettings() {
            runOnUiThread {
                try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
                catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        try { NotificationListenerService.requestRebind(ComponentName(this, BankListener::class.java)) } catch (e: Exception) {}
        try { UpdateJob.checkNow(this) } catch (e: Exception) {}
        if (::web.isInitialized) { retried = false; web.settings.cacheMode = WebSettings.LOAD_DEFAULT }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 7)
        web = WebView(this)
        // Телефон қараңғы режимде болса, жүктелгенше қараңғы фон (ақ/көк жарқыл болмасын)
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        web.setBackgroundColor(if (night) 0xFF0D1117.toInt() else 0xFF0A5A78.toInt())
        setContentView(web)
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        web.requestFocus()
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
        }
        web.addJavascriptInterface(Bridge(), "UnemNative")
        try { ApkInstaller.cleanup(this); UpdateJob.schedule(this); UpdateJob.checkNow(this) } catch (e: Exception) {}
        KeepAliveService.sync(this)
        web.webChromeClient = object : WebChromeClient() {
            // Банк үзінді-көшірмесін таңдау үшін файл таңдағыш
            override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                val i = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "text/csv", "text/plain", "text/comma-separated-values", "application/vnd.ms-excel"))
                }
                return try { startActivityForResult(i, 91); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                // Көпір (UnemNative) тек Үнем бетінде ғана жұмыс істейді: сыртқы және осы доменнің басқа беттері браузерде ашылады
                if (r.url.scheme == "https" && r.url.host == "groowin.github.io" && (r.url.path ?: "").startsWith("/aqsha-qayda/")) return false
                startActivity(Intent(Intent.ACTION_VIEW, r.url)); return true
            }
            override fun onPageStarted(v: WebView, u: String?, f: Bitmap?) { pageReady = false }
            override fun onPageFinished(v: WebView, u: String?) { pageReady = true; deliverToken(); if (shareJson != null) v.evaluateJavascript("window.unemShare&&window.unemShare()", null) }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                // Желі жоқ болса кэштен ашуға тырысамыз
                if (r.isForMainFrame && !retried) { retried = true; v.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK; v.loadUrl(url) }
            }
        }
        // Жүйе тақырыбы ауысқанда Activity қайта жасалады: бетті қайта жүктемей, күйін қалпына келтіреміз
        if (b == null || web.restoreState(b) == null) web.loadUrl(url)
        // Тақырып ауысып Activity қайта жасалса, сол бір файлды қайта жүктемейміз
        if (b == null) handleIntent(intent)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (::web.isInitialized) web.saveState(out)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        handleIntent(i)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_SEND || (i.action == Intent.ACTION_VIEW && i.data?.scheme == "content")) { receiveShare(i); return }
        val d = i.data ?: return
        if (d.scheme == "unem") {
            val tok = d.fragment
            val sp = getSharedPreferences("unem_auth", MODE_PRIVATE)
            val n = sp.getString("n", null)
            val fresh = System.currentTimeMillis() - sp.getLong("t", 0) < 15 * 60_000
            if (!tok.isNullOrEmpty() && n != null && fresh && n == d.getQueryParameter("s")) {
                sp.edit().remove("n").apply()
                pendingToken = tok; deliverToken()
            }
        }
    }

    private fun receiveShare(i: Intent) {
        @Suppress("DEPRECATION")
        val uri: Uri? = if (i.action == Intent.ACTION_SEND) i.getParcelableExtra(Intent.EXTRA_STREAM) else i.data
        val text = i.getStringExtra(Intent.EXTRA_TEXT)
        Thread {
            val o = JSONObject()
            try {
                if (uri != null) {
                    var name = "vypiska"
                    try {
                        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
                        }
                    } catch (e: Exception) {}
                    val bytes = contentResolver.openInputStream(uri)?.use { ins ->
                        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0
                        while (true) { val r = ins.read(buf); if (r < 0) break; total += r; if (total > 15 * 1024 * 1024) throw RuntimeException("big"); out.write(buf, 0, r) }
                        out.toByteArray()
                    } ?: throw RuntimeException("empty")
                    o.put("name", name).put("mime", contentResolver.getType(uri) ?: i.type ?: "")
                        .put("b64", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                } else if (!text.isNullOrBlank()) {
                    o.put("name", "vypiska.txt").put("mime", "text/plain")
                        .put("b64", android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP))
                } else o.put("err", "Файл келмеді")
            } catch (e: Exception) {
                o.put("err", if (e.message == "big") "Файл тым үлкен (15 МБ-тан көп)" else "Файлды ашу мүмкін болмады")
            }
            shareJson = o.toString()
            runOnUiThread { if (pageReady) web.evaluateJavascript("window.unemShare&&window.unemShare()", null) }
        }.start()
    }

    private fun deliverToken() {
        val t = pendingToken ?: return
        if (!pageReady) return
        pendingToken = null
        web.evaluateJavascript("window.unemAuth && window.unemAuth(" + JSONObject.quote(t) + ")", null)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == 91) {
            val r = if (res == RESULT_OK && data != null) WebChromeClient.FileChooserParams.parseResult(res, data) else null
            fileCb?.onReceiveValue(r)
            fileCb = null
        } else super.onActivityResult(req, res, data)
    }
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }
}
