package kz.unem.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONObject

/**
 * Күніне 2 рет GitHub-тан жаңа APK шықты ма деп тексереді.
 * Жаңа нұсқа болса, хабарлама шығарады: басқанда жүктеу сілтемесі ашылады.
 * Тек бір ашық сұрау жіберіледі, ешқандай жеке дерек жіберілмейді.
 */
class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Thread {
            try { check(applicationContext) } catch (e: Exception) {}
            jobFinished(p, false)
        }.start()
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean = false

    companion object {
        private const val API = "https://api.github.com/repos/Groowin/unem-android/releases/tags/latest"
        private const val CH = "unem_update"

        fun installed(ctx: Context): Long {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        }

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(7001) != null) return
            val job = JobInfo.Builder(7001, ComponentName(ctx, UpdateJob::class.java))
                .setPeriodic(12 * 3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            js.schedule(job)
        }

        /** Қолданба ашылғанда: кемінде 1 сағат өткен болса, жаңа нұсқаны бірден тексереді */
        fun checkNow(ctx: Context) {
            val sp = ctx.getSharedPreferences("unem", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (now - sp.getLong("upd_chk", 0L) < 3600_000L) return
            sp.edit().putLong("upd_chk", now).apply()
            Thread { try { check(ctx.applicationContext) } catch (e: Exception) {} }.start()
        }

        private fun check(ctx: Context) {
            val c = java.net.URL(API).openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Unem-Android")
            if (c.responseCode !in 200..299) return
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val notes = j.optString("body", "")
            val m = Regex("build\\s+(\\d+)").find(notes) ?: return
            val remote = m.groupValues[1].toLong()
            if (remote <= installed(ctx)) return
            val sp = ctx.getSharedPreferences("unem", Context.MODE_PRIVATE)
            if (sp.getLong("upd_n", 0L) >= remote) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (!nm.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "Жаңарту", NotificationManager.IMPORTANCE_DEFAULT))
            var url = "https://github.com/Groowin/unem-android/releases/download/latest/Unem.apk"
            val assets = j.optJSONArray("assets")
            if (assets != null && assets.length() > 0) url = assets.getJSONObject(0).optString("browser_download_url", url)
            val open = PendingIntent.getActivity(ctx, 7002, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(ctx, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Үнем: жаңа нұсқа бар")
                .setContentText("Қолданбаны ашып, «Жаңарту» батырмасын басыңыз. Деректер сақталады.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(7003, n)
            sp.edit().putLong("upd_n", remote).apply()
        }
    }
}
