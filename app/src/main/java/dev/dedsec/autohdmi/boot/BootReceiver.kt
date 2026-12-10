package dev.dedsec.autohdmi.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.service.SwitchRetryService
import dev.dedsec.autohdmi.util.AppLog

/**
 * Handles both the direct-boot and post-unlock broadcasts so a cold start after
 * a power cut switches as early as the device allows.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        runCatching {
            val repo = SettingsRepository(context)
            val now = System.currentTimeMillis()

            if (!repo.enabled) {
                AppLog.d("Boot trigger $action ignored: auto-switch disabled")
                return@runCatching
            }

            // A switch that ran moments before a reboot (manual test, app update)
            // must not make this boot look "already handled".
            repo.clearStateFromPreviousBoot(now)

            if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                // Do not start a foreground service before the user is unlocked.
                // Several TV builds silently drop that start (the trigger is
                // recorded but the service never runs), which used to leave the
                // device switched to nothing at all. BOOT_COMPLETED follows a
                // few seconds later, once the system is actually up.
                repo.noteTrigger(action, now)
                repo.appendLog("[$action] recorded; waiting for BOOT_COMPLETED")
                AppLog.d("Boot trigger $action recorded, deferring to BOOT_COMPLETED")
                return@runCatching
            }

            val triggerAt = repo.triggerAt()
            val freshTrigger = now - triggerAt in 0..FIVE_MINUTE_WINDOW
            if ((action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_USER_UNLOCKED) &&
                freshTrigger &&
                (repo.attemptInFlightOrRecent(triggerAt, now) || repo.lastSuccessSince(triggerAt))
            ) {
                AppLog.d("Boot trigger $action ignored: switch already handled for this boot")
                return@runCatching
            }

            if (!repo.shouldAcceptTrigger(action, now)) {
                AppLog.d("Boot trigger $action ignored: duplicate")
                return@runCatching
            }

            repo.noteTrigger(action, now)
            repo.appendLog("[$action] boot trigger accepted")
            AppLog.d("Boot trigger $action accepted")

            if (repo.launchOnBoot) {
                LaunchOnBootHelper.launch(context)
            }
            repo.appendLog("[$action] starting switch service")
            val started = SwitchRetryService.start(context, action)
            if (!started) {
                // Let a later BOOT_COMPLETED/USER_UNLOCKED retry the whole thing.
                repo.clearTrigger()
            }
        }.onFailure { AppLog.e("Boot handling failed", it) }
    }

    private companion object {
        const val FIVE_MINUTE_WINDOW = 5 * 60 * 1000L
        val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_USER_UNLOCKED
        )
    }
}
