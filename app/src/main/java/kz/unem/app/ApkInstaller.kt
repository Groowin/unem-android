package kz.unem.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Қолданба ішінде жаңарту: APK қолданба кэшіне жүктеледі («Файлдар»-ға түспейді),
 * сосын жүйелік орнату терезесі ашылады. Орнатқан соң файл өшіріледі.
 */
object ApkInstaller {
    @Volatile private var busy = false
    private fun dir(a: Activity) = File(a.cacheDir, "upd")

    /** Жаңа нұсқа орнатылған болса, қалған APK-ны өшіреді */
    fun cleanup(a: Activity) {
        try {
            val sp = a.getSharedPreferences("unem", Activity.MODE_PRIVATE)
            val n = sp.getLong("upd_dl", 0L)
            if (n > 0 && UpdateJob.installed(a) >= n) { dir(a).deleteRecursively(); sp.edit().remove("upd_dl").apply() }
        } catch (e: Exception) {}
    }

    private fun js(a: Activity, web: android.webkit.WebView, state: String, pct: Int) {
        a.runOnUiThread { web.evaluateJavascript("window.__upd&&window.__upd('$state',$pct)", null) }
    }

    fun start(a: Activity, web: android.webkit.WebView, url: String, build: Long) {
        if (busy) return
        if (!url.startsWith("https://github.com/Groowin/unem-android/")) { js(a, web, "err", 0); return }
        val f = File(dir(a), "Unem.apk")
        val sp = a.getSharedPreferences("unem", Activity.MODE_PRIVATE)
        busy = true
        Thread {
            try {
                if (!(f.exists() && f.length() > 100_000 && sp.getLong("upd_dl", 0L) == build)) {
                    dir(a).mkdirs(); f.delete()
                    js(a, web, "dl", 0)
                    var u = url
                    var c: java.net.HttpURLConnection
                    var hops = 0
                    while (true) {
                        c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                        c.connectTimeout = 20000; c.readTimeout = 30000
                        c.setRequestProperty("User-Agent", "Unem-Android")
                        c.instanceFollowRedirects = false
                        val code = c.responseCode
                        if (code in 300..399 && hops++ < 5) { u = java.net.URL(java.net.URL(u), c.getHeaderField("Location")).toString(); c.disconnect(); continue }
                        if (code !in 200..299) throw RuntimeException("http $code")
                        break
                    }
                    val total = c.contentLengthLong
                    var done = 0L; var last = -1
                    c.inputStream.use { ins -> f.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = ins.read(buf); if (r < 0) break
                            out.write(buf, 0, r); done += r
                            if (total > 0) { val p = (done * 100 / total).toInt(); if (p != last) { last = p; js(a, web, "dl", p) } }
                        }
                    } }
                    if (f.length() < 100_000) throw RuntimeException("small")
                    sp.edit().putLong("upd_dl", build).apply()
                }
                js(a, web, "ready", 100)
                a.runOnUiThread { install(a, f) }
            } catch (e: Exception) {
                try { f.delete() } catch (x: Exception) {}
                js(a, web, "err", 0)
            } finally { busy = false }
        }.start()
    }

    private fun install(a: Activity, f: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
                a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
                return
            }
            val uri = FileProvider.getUriForFile(a, a.packageName + ".fp", f)
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            a.startActivity(i)
        } catch (e: Exception) {}
    }
}
