package dev.dedsec.autohdmi.boot

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.dedsec.autohdmi.AutoHdmiApp
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.ui.MainActivity
import dev.dedsec.autohdmi.util.AppLog

/**
 * Background activity launches are restricted from Android 10. We try anyway
 * (some TV builds allow it), and fall back to a notification when blocked.
 */
object LaunchOnBootHelper {

    fun launch(context: Context) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val started = runCatching { context.startActivity(intent) }.isSuccess
        AppLog.d("Launch on boot attempted, started=$started")
        if (!started) notifyFallback(context, intent)
    }

    private fun notifyFallback(context: Context, activityIntent: Intent) {
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, AutoHdmiApp.CHANNEL_LAUNCH)
            .setSmallIcon(R.drawable.ic_stat_switch)
            .setContentTitle(context.getString(R.string.notif_launch_title))
            .setContentText(context.getString(R.string.notif_launch_text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(LAUNCH_NOTIFICATION_ID, notification)
        }.onFailure { AppLog.w("Launch notification blocked", it) }
    }

    private const val LAUNCH_NOTIFICATION_ID = 1002
}
