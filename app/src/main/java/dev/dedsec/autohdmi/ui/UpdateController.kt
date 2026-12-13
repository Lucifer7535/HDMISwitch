package dev.dedsec.autohdmi.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.dedsec.autohdmi.BuildConfig
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.update.ReleaseInfo
import dev.dedsec.autohdmi.update.UpdateCheck
import dev.dedsec.autohdmi.update.UpdateChecker
import dev.dedsec.autohdmi.update.UpdateInstaller
import dev.dedsec.autohdmi.update.UpdateNotifier
import kotlinx.coroutines.launch

/**
 * Drives the in-app updater: checks the GitHub release feed, shows the update
 * dialog, downloads the APK and hands it to the system installer.
 *
 * Android does not permit silent self-updates, so "automatic" means the check
 * happens on its own and the install is a single confirmation from the user.
 */
class UpdateController(
    private val activity: AppCompatActivity,
    private val repo: SettingsRepository
) {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String, val checkedAt: Long) : State
        data class Available(val version: String, val checkedAt: Long) : State
        data class Failed(val message: String) : State
    }

    var state: State = initialState()
        private set

    var onStateChanged: (() -> Unit)? = null

    private var busy = false

    fun autoCheck(prompt: Boolean) {
        if (!shouldAutoCheck()) return
        check(manual = false, prompt = prompt)
    }

    fun check(manual: Boolean, prompt: Boolean = true) {
        if (busy) return
        busy = true
        repo.lastUpdateAttempt = System.currentTimeMillis()
        state = State.Checking
        notifyState()

        val progress = if (manual) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.update_check_title)
                .setMessage(R.string.update_checking)
                .setCancelable(false)
                .show()
        } else {
            null
        }

        activity.lifecycleScope.launch {
            val result = UpdateChecker.check(activity)
            busy = false
            val now = System.currentTimeMillis()
            when (result) {
                is UpdateCheck.UpToDate -> {
                    repo.lastUpdateCheck = now
                    repo.lastUpdateVersion = result.latestVersion
                    state = State.UpToDate(result.latestVersion, now)
                }
                is UpdateCheck.Available -> {
                    repo.lastUpdateCheck = now
                    repo.lastUpdateVersion = result.release.version
                    state = State.Available(result.release.version, now)
                }
                is UpdateCheck.Failed -> state = State.Failed(result.message)
            }
            runCatching { progress?.dismiss() }
            notifyState()

            when (result) {
                is UpdateCheck.UpToDate -> if (manual) showUpToDate(result.latestVersion)
                is UpdateCheck.Available -> {
                    val postponed = repo.dismissedUpdateVersion == result.release.version
                    if (prompt && (manual || !postponed)) showUpdate(result.release)
                }
                is UpdateCheck.Failed -> if (manual) {
                    showError(R.string.update_check_failed_title, result.message)
                }
            }
        }
    }

    // ------------------------------------------------------------------- status

    fun statusText(): String = when (val current = state) {
        State.Idle -> activity.getString(
            R.string.update_status_idle,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE
        )
        State.Checking -> activity.getString(R.string.update_status_checking)
        is State.UpToDate -> activity.getString(
            R.string.update_status_up_to_date,
            current.version,
            relativeTime(current.checkedAt)
        )
        is State.Available -> activity.getString(
            R.string.update_status_available,
            current.version,
            relativeTime(current.checkedAt)
        )
        is State.Failed -> activity.getString(R.string.update_status_failed, current.message)
    }

    fun actionText(): String = when (state) {
        State.Checking -> activity.getString(R.string.update_action_checking)
        is State.Available -> activity.getString(R.string.update_action_available)
        else -> activity.getString(R.string.update_action_check)
    }

    private fun relativeTime(at: Long): String {
        if (at <= 0L) return activity.getString(R.string.update_never)
        val now = System.currentTimeMillis()
        if (now - at < DateUtils.MINUTE_IN_MILLIS) {
            return activity.getString(R.string.update_just_now)
        }
        return DateUtils.getRelativeTimeSpanString(
            at,
            now,
            DateUtils.MINUTE_IN_MILLIS
        ).toString()
    }

    // ---------------------------------------------------------------- dialogs

    private fun showUpToDate(version: String) {
        if (!canShowDialogs()) return
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_up_to_date_title)
            .setMessage(activity.getString(R.string.update_up_to_date, version))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showUpdate(release: ReleaseInfo) {
        if (!canShowDialogs()) return
        val notes = release.notes.trim()
            .let { if (it.length > 1500) it.take(1500) + "…" else it }
            .ifBlank { activity.getString(R.string.update_notes_empty) }
        val size = if (release.apkSize > 0) {
            Formatter.formatShortFileSize(activity, release.apkSize)
        } else {
            activity.getString(R.string.update_size_unknown)
        }
        val message = activity.getString(
            R.string.update_available_message,
            release.version,
            BuildConfig.VERSION_NAME,
            size,
            notes
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_available_title)
            .setMessage(message)
            .setPositiveButton(R.string.update_now) { _, _ -> downloadAndInstall(release) }
            .setNegativeButton(R.string.update_later) { _, _ ->
                repo.dismissedUpdateVersion = release.version
            }
            .setNeutralButton(R.string.update_release_page) { _, _ ->
                openReleasePage(release.pageUrl)
            }
            .show()
    }

    private fun downloadAndInstall(release: ReleaseInfo) {
        if (busy) return
        if (!UpdateInstaller.canInstall(activity)) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.update_install_blocked_title)
                .setMessage(R.string.update_install_blocked)
                .setPositiveButton(R.string.update_open_settings) { _, _ ->
                    UpdateInstaller.openInstallPermissionSettings(activity)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }

        busy = true
        val progress = AlertDialog.Builder(activity)
            .setTitle(R.string.update_downloading_title)
            .setMessage(activity.getString(R.string.update_downloading, 0))
            .setCancelable(false)
            .create()
        progress.show()

        activity.lifecycleScope.launch {
            val result = UpdateInstaller.download(activity, release) { percent ->
                progress.setMessage(
                    if (percent < 0) {
                        activity.getString(R.string.update_downloading_indeterminate)
                    } else {
                        activity.getString(R.string.update_downloading, percent)
                    }
                )
            }
            busy = false
            runCatching { progress.dismiss() }

            result.fold(
                onSuccess = { apk ->
                    when (UpdateInstaller.startInstaller(activity, apk, release.pageUrl)) {
                        UpdateInstaller.InstallLaunch.INSTALLER -> {
                            UpdateNotifier.clear(activity)
                            Toast.makeText(
                                activity,
                                R.string.update_installer_opened,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        UpdateInstaller.InstallLaunch.RELEASE_PAGE -> Toast.makeText(
                            activity,
                            R.string.update_install_unavailable,
                            Toast.LENGTH_LONG
                        ).show()
                        UpdateInstaller.InstallLaunch.FAILED -> showError(
                            R.string.update_download_title,
                            activity.getString(R.string.update_install_unavailable)
                        )
                    }
                },
                onFailure = { error ->
                    showError(
                        R.string.update_download_title,
                        activity.getString(
                            R.string.update_download_failed,
                            error.message ?: activity.getString(R.string.update_unknown_error)
                        )
                    )
                }
            )
        }
    }

    private fun showError(titleRes: Int, message: String) {
        if (!canShowDialogs()) return
        AlertDialog.Builder(activity)
            .setTitle(titleRes)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun openReleasePage(url: String) {
        if (url.isBlank()) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { activity.startActivity(intent) }
            .onFailure { Toast.makeText(activity, R.string.update_open_failed, Toast.LENGTH_LONG).show() }
    }

    private fun canShowDialogs(): Boolean =
        !activity.isFinishing && !activity.isDestroyed

    private fun notifyState() = onStateChanged?.invoke()

    private fun shouldAutoCheck(now: Long = System.currentTimeMillis()): Boolean {
        if (!repo.autoUpdateCheck) return false
        val last = repo.lastUpdateAttempt
        return last <= 0L || now - last >= AUTO_CHECK_INTERVAL_MS
    }

    private fun initialState(): State {
        val version = repo.lastUpdateVersion
        val checkedAt = repo.lastUpdateCheck
        return when {
            version != null && UpdateChecker.isNewer(version, BuildConfig.VERSION_NAME) ->
                State.Available(version, checkedAt)
            checkedAt > 0L ->
                State.UpToDate(version ?: BuildConfig.VERSION_NAME, checkedAt)
            else -> State.Idle
        }
    }

    private companion object {
        const val AUTO_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    }
}
