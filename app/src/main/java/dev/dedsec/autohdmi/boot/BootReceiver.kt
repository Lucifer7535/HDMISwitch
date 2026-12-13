package dev.dedsec.autohdmi.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.service.SwitchRetryService
import dev.dedsec.autohdmi.switch.SwitchEngine
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.TargetResolver
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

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
                repo.noteTrigger(action, now)
                // 0 s means "switch as soon as possible": this is the earliest
                // point the app is allowed to run.
                if (repo.delaySeconds == 0) {
                    repo.appendLog("[$action] delay is 0s, switching immediately")
                    AppLog.d("Boot trigger $action starting early switch")
                    if (repo.launchOnBoot) {
                        LaunchOnBootHelper.launch(context)
                    }
                    runEarlySwitch(context, repo, action)
                } else {
                    repo.appendLog("[$action] recorded; waiting for BOOT_COMPLETED")
                    AppLog.d("Boot trigger $action recorded, deferring to BOOT_COMPLETED")
                }
                return@runCatching
            }

            // A 0-delay early attempt started at LOCKED_BOOT_COMPLETED owns the
            // switch for this boot; BOOT_COMPLETED arrives while it is running.
            // If that attempt fails it starts the retry service itself, and if
            // the process dies the flag resets with it.
            if (earlySwitchInFlight && repo.delaySeconds == 0) {
                AppLog.d("Boot trigger $action ignored: early switch already running")
                return@runCatching
            }

            val triggerAt = repo.triggerAt()
            val freshTrigger = now - triggerAt in 0..FIVE_MINUTE_WINDOW
            if ((action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_USER_UNLOCKED) &&
                freshTrigger &&
                repo.lastSuccessSince(triggerAt)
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

    /**
     * Runs the first switch directly in the broadcast rather than round-tripping
     * through a foreground service. Right after boot the service manager takes
     * seconds to schedule the service, and that delay was the biggest remaining
     * chunk of the "TV is up but still on the wrong input" window.
     *
     * The broadcast is kept alive with [goAsync] so the attempt can finish; if it
     * cannot, the regular retry service takes over.
     */
    private fun runEarlySwitch(context: Context, repo: SettingsRepository, trigger: String) {
        val appContext = context.applicationContext
        earlySwitchInFlight = true
        val pendingResult = goAsync()
        try {
            Thread({
                var outcome: SwitchOutcome? = null
                try {
                    // The launcher is starting at the same time; stay ahead of it.
                    Process.setThreadPriority(Process.THREAD_PRIORITY_FOREGROUND)
                    repo.noteAttemptStarted()
                    val target = TargetResolver.resolve(appContext, repo)
                    AppLog.d("Early switch attempting ${target.displayLabel}")
                    outcome = runBlocking {
                        withTimeoutOrNull(EARLY_BUDGET_MS) {
                            SwitchEngine(appContext, repo).run(target, trigger, recordFailure = false)
                        }
                    }
                    repo.appendLog(
                        if (outcome == null) "[$trigger] early switch timed out"
                        else "[$trigger] early finished: ${outcome.describe()}"
                    )
                } catch (t: Throwable) {
                    AppLog.e("Early boot switch failed", t)
                } finally {
                    if (outcome !is SwitchOutcome.Success) {
                        repo.appendLog("[$trigger] early switch unsuccessful; starting retry service")
                        SwitchRetryService.start(appContext, trigger)
                    }
                    earlySwitchInFlight = false
                    pendingResult.finish()
                }
            }, "auto-hdmi-early").start()
        } catch (t: Throwable) {
            AppLog.e("Could not start early switch thread", t)
            earlySwitchInFlight = false
            pendingResult.finish()
            SwitchRetryService.start(appContext, trigger)
        }
    }

    private companion object {
        const val FIVE_MINUTE_WINDOW = 5 * 60 * 1000L

        /** Well under the broadcast timeout, long enough for one TvView launch. */
        const val EARLY_BUDGET_MS = 7_000L

        @Volatile
        var earlySwitchInFlight = false

        val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_USER_UNLOCKED
        )
    }
}
