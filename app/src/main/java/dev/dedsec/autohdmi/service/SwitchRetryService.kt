package dev.dedsec.autohdmi.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.dedsec.autohdmi.AutoHdmiApp
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.ui.CountdownActivity
import dev.dedsec.autohdmi.ui.CountdownSchedule
import dev.dedsec.autohdmi.switch.SwitchEngine
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.TargetResolver
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits out the configured boot delay and retries while the TV is still waking
 * up. A foreground service is used instead of WorkManager because WorkManager's
 * startup provider is not direct-boot aware, and AlarmManager cannot reliably
 * wake a TV that is still booting.
 */
class SwitchRetryService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var switchJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val trigger = intent?.getStringExtra(EXTRA_TRIGGER) ?: "manual"
        val skipDelay = intent?.getBooleanExtra(EXTRA_SKIP_DELAY, false) ?: false
        startInForeground()
        if (switchJob?.isActive == true && trigger != DEBUG_TRIGGER) {
            // A boot broadcast arrived while an early attempt (or another boot
            // trigger) is still running. Let that attempt own the switch; the
            // receiver's success check suppresses later duplicates.
            AppLog.d("Ignoring duplicate switch trigger $trigger while one is running")
            return START_NOT_STICKY
        }
        switchJob?.cancel()
        switchJob = scope.launch {
            try {
                performSwitch(trigger, skipDelay)
            } catch (t: Throwable) {
                AppLog.e("Switch attempt crashed", t)
            } finally {
                stopForegroundCompat()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun performSwitch(trigger: String, skipDelay: Boolean) {
        val repo = SettingsRepository(this)
        if (!repo.enabled && trigger != DEBUG_TRIGGER) {
            repo.appendLog("[$trigger] auto-switch disabled, skipping")
            return
        }

        // Tells BootReceiver that this boot has been handled, so a later
        // USER_UNLOCKED / BOOT_COMPLETED does not restart the delay loop.
        repo.noteAttemptStarted()

        val target = TargetResolver.resolve(this, repo)
        val seconds = if (skipDelay) 0 else repo.delaySeconds
        // Use the friendly port name ("HDMI 1") rather than the raw TvInput label ("HDMI1").
        val label = target.port.label
        if (seconds > 0) {
            repo.appendLog("[$trigger] waiting ${seconds}s for the TV to settle")
            // Show the fullscreen countdown for boots and explicit triggers only.
            // An app update (MY_PACKAGE_REPLACED) should not take over the screen.
            val showOnScreen = trigger == Intent.ACTION_BOOT_COMPLETED ||
                trigger == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
                trigger == Intent.ACTION_USER_UNLOCKED ||
                trigger == DEBUG_TRIGGER
            waitForSettle(label, seconds, showOnScreen)
        } else {
            repo.appendLog("[$trigger] delay is 0s, switching immediately")
        }
        updateNotification(getString(R.string.notif_switching_to, label))

        val engine = SwitchEngine(this, repo)
        val attempts = if (repo.aggressiveRetry) MAX_ATTEMPTS else 1
        var outcome: SwitchOutcome = SwitchOutcome.Unsupported("not attempted")

        for (attempt in 1..attempts) {
            if (attempt > 1) {
                repo.appendLog("[$trigger] retry $attempt/$attempts in ${RETRY_DELAY_MS / 1000}s")
                delay(RETRY_DELAY_MS)
            }
            outcome = engine.run(target, trigger)
            if (outcome is SwitchOutcome.Success) break
        }

        repo.appendLog("[$trigger] finished: ${outcome.describe()}")
        AppLog.d("Switch trigger=$trigger result=${outcome.describe()}")
    }

    private fun startInForeground() {
        updateNotification(getString(R.string.notif_switching_text))
    }

    /**
     * Waits out the settle delay and keeps the foreground notification updated.
     * For boots (and debug triggers) it also shows a fullscreen countdown. The
     * activity reports when it will be done, which includes the launch latency,
     * so the user sees every number ("5, 4, 3, …") instead of only the tail end.
     * If the platform blocks the background activity start, fall back to a
     * plain delay of the configured length.
     */
    private suspend fun waitForSettle(label: String, seconds: Int, showOnScreen: Boolean) {
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = if (showOnScreen) {
            val signal = CountdownSchedule.expect()
            runCatching { startActivity(CountdownActivity.newIntent(this, label, seconds)) }
                .onFailure { AppLog.w("Could not show the on-screen countdown", it) }

            val activityDeadline = withTimeoutOrNull(COUNTDOWN_START_TIMEOUT_MS) { signal.await() }
            CountdownSchedule.cancel()
            if (activityDeadline == null) {
                AppLog.w("On-screen countdown did not start, falling back to a plain delay")
            }
            activityDeadline ?: (startedAt + seconds * 1_000L)
        } else {
            startedAt + seconds * 1_000L
        }

        while (true) {
            val remainingMs = deadline - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) break
            val remaining = ((remainingMs + 999L) / 1_000L).toInt()
            updateNotification(
                text = getString(R.string.notif_countdown, label, remaining),
                max = seconds,
                progress = remaining
            )
            delay(minOf(1_000L, remainingMs))
        }
    }

    /**
     * Updates the single foreground-service notification. Re-posting with the
     * same id keeps one entry in the shade and lets the boot delay show a live
     * countdown ("Switching to HDMI 1 in 5 s … 1 s").
     */
    private fun updateNotification(text: String, max: Int = 0, progress: Int = 0) {
        val notification: Notification = NotificationCompat.Builder(this, AutoHdmiApp.CHANNEL_COUNTDOWN)
            .setSmallIcon(R.drawable.ic_stat_switch)
            .setContentTitle(getString(R.string.notif_switching_title))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .apply { if (max > 0) setProgress(max, progress, false) }
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (t: Throwable) {
            AppLog.w("startForeground failed", t)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_TRIGGER = "trigger"
        private const val EXTRA_SKIP_DELAY = "skip_delay"
        private const val NOTIFICATION_ID = 1001
        private const val MAX_ATTEMPTS = 5
        private const val RETRY_DELAY_MS = 10_000L
        private const val COUNTDOWN_START_TIMEOUT_MS = 5_000L
        const val DEBUG_TRIGGER = "debug"

        fun start(
            context: Context,
            trigger: String,
            skipDelay: Boolean = false
        ): Boolean {
            val intent = Intent(context, SwitchRetryService::class.java)
                .putExtra(EXTRA_TRIGGER, trigger)
                .putExtra(EXTRA_SKIP_DELAY, skipDelay)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (t: Throwable) {
                AppLog.e("Could not start SwitchRetryService", t)
                false
            }
        }
    }
}
