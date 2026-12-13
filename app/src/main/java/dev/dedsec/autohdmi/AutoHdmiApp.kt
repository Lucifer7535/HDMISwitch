package dev.dedsec.autohdmi

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.util.AppLog

class AutoHdmiApp : Application() {

    override fun onCreate() {
        super.onCreate()
        SettingsRepository(this).migrateIfNeeded()
        createChannels()
        AppLog.d("AutoHdmi started (${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT})")
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return

        val switchChannel = NotificationChannel(
            CHANNEL_SWITCH,
            getString(R.string.channel_switch_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.channel_switch_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(switchChannel)

        // Separate channel so the boot countdown can actually be seen on TVs
        // whose notification UI respects importance. setOnlyAlertOnce() keeps
        // the per-second updates silent.
        val countdownChannel = NotificationChannel(
            CHANNEL_COUNTDOWN,
            getString(R.string.channel_countdown_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.channel_countdown_description)
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(countdownChannel)

        val launchChannel = NotificationChannel(
            CHANNEL_LAUNCH,
            getString(R.string.channel_launch_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.channel_launch_description)
        }
        manager.createNotificationChannel(launchChannel)

        val updateChannel = NotificationChannel(
            CHANNEL_UPDATES,
            getString(R.string.channel_update_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.channel_update_description)
            setShowBadge(true)
        }
        manager.createNotificationChannel(updateChannel)
    }

    companion object {
        const val CHANNEL_SWITCH = "switch_status"
        const val CHANNEL_COUNTDOWN = "switch_countdown"
        const val CHANNEL_LAUNCH = "launch_on_boot"
        const val CHANNEL_UPDATES = "app_updates"
    }
}
