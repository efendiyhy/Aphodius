package id.sengkuni.aphodius

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** true saat aplikasi terlihat di layar (diatur MainActivity). */
object AppFg { @Volatile var on = false }

/** Notifikasi pesan/permintaan teman/panggilan. Di depan layar cukup toast; di latar belakang notifikasi sistem. */
object Notify {
    private const val CH = "friends"

    fun show(ctx: Context, title: String, text: String, id: Int = (title + text).hashCode()) {
        if (AppFg.on) { android.os.Handler(android.os.Looper.getMainLooper()).post { Toast.makeText(ctx, "$title: $text", Toast.LENGTH_LONG).show() }; return }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Teman dan panggilan", NotificationManager.IMPORTANCE_HIGH))
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        val n = NotificationCompat.Builder(ctx, CH).setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(title).setContentText(text)
            .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).setContentIntent(open).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }
}
