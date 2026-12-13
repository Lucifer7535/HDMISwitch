package dev.dedsec.autohdmi.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.UserManager
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Daily background check. It only reads the release feed and posts a
 * notification; installing still needs the user, so nothing happens behind
 * their back.
 */
class UpdateJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val repo = SettingsRepository(this)
        if (!repo.autoUpdateCheck || !isUserUnlocked()) {
            jobFinished(params, false)
            return false
        }

        work = scope.launch {
            try {
                when (val result = UpdateChecker.check(this@UpdateJobService)) {
                    is UpdateCheck.Failed -> AppLog.d("Background update check failed: ${result.message}")
                    is UpdateCheck.UpToDate -> recordSuccess(repo, result.latestVersion)
                    is UpdateCheck.Available -> {
                        recordSuccess(repo, result.release.version)
                        if (repo.dismissedUpdateVersion != result.release.version) {
                            UpdateNotifier.notify(this@UpdateJobService, result.release)
                        }
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        work?.cancel()
        return true
    }

    private fun recordSuccess(repo: SettingsRepository, version: String) {
        val now = System.currentTimeMillis()
        repo.lastUpdateAttempt = now
        repo.lastUpdateCheck = now
        repo.lastUpdateVersion = version
    }

    private fun isUserUnlocked(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.N ||
            (getSystemService(Context.USER_SERVICE) as UserManager).isUserUnlocked
}

object UpdateScheduler {

    private const val JOB_ID = 4712
    private val INTERVAL_MS = TimeUnit.HOURS.toMillis(24)

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        // getPendingJob is cheaper than listing every job; this runs in the
        // application's onCreate, which is also on the boot path.
        val pending = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                scheduler.getPendingJob(JOB_ID)
            } else {
                scheduler.allPendingJobs.firstOrNull { it.id == JOB_ID }
            }
        }.getOrNull()
        if (pending != null) return

        val job = JobInfo.Builder(
            JOB_ID,
            ComponentName(context, UpdateJobService::class.java)
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(INTERVAL_MS)
            .build()
        runCatching { scheduler.schedule(job) }
            .onFailure { AppLog.w("Could not schedule daily update check", it) }
    }

    fun cancel(context: Context) {
        runCatching {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}
