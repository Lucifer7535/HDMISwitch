package dev.dedsec.autohdmi.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.dedsec.autohdmi.AutoHdmiApp
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.ui.SettingsActivity
import dev.dedsec.autohdmi.util.AppLog

/** Quiet notification that a newer release is published. */
object UpdateNotifier {

    private const val NOTIFICATION_ID = 2001

    fun notify(context: Context, release: ReleaseInfo) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        val intent = Intent(context, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(SettingsActivity.EXTRA_CHECK_UPDATES, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = context.getString(R.string.notif_update_text)
        val notification = NotificationCompat.Builder(context, AutoHdmiApp.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_switch)
            .setContentTitle(context.getString(R.string.notif_update_title, release.version))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure { AppLog.w("Could not post update notification", it) }
    }

    fun clear(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
