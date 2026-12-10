package kz.unem.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Телефон қосымшаны фонда өшірмеуі үшін: үнсіз, ең төменгі маңыздылықтағы тұрақты белгі. Баптаудан өшіруге болады. */
class KeepAliveService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "Үнем жұмыс істеп тұр", NotificationManager.IMPORTANCE_MIN))
            val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Үнем төлемдерді күтіп тұр").setContentText("Банк хабарламалары автоматты есептеледі")
                .setContentIntent(open).setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
        } catch (e: Exception) { stopSelf() }
        return START_STICKY
    }

    companion object {
        const val CH = "unem_keep"
        fun sync(ctx: Context) {
            try {
                val it = Intent(ctx, KeepAliveService::class.java)
                if (Store.keepOn(ctx)) ctx.startForegroundService(it) else ctx.stopService(it)
            } catch (e: Exception) {}
        }
    }
}
