package dev.dedsec.autohdmi.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log

/**
 * Settings that must be readable before the user is unlocked (direct boot) so a
 * cold start after a power cut can still switch the input. Everything therefore
 * lives in device-protected storage.
 */
class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = directBootPrefs(appContext)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var portNumber: Int
        get() = prefs.getInt(KEY_PORT, 1).coerceIn(1, 8)
        set(value) = prefs.edit().putInt(KEY_PORT, value.coerceIn(1, 8)).apply()

    /** Persisted TvInputInfo id when the device exposes HDMI inputs. */
    var inputId: String?
        get() = prefs.getString(KEY_INPUT_ID, null)
        set(value) = prefs.edit().putString(KEY_INPUT_ID, value).apply()

    /** Human label of the persisted input, e.g. "HDMI 2 (Sony)". */
    var inputLabel: String?
        get() = prefs.getString(KEY_INPUT_LABEL, null)
        set(value) = prefs.edit().putString(KEY_INPUT_LABEL, value).apply()

    var delaySeconds: Int
        get() = prefs.getInt(KEY_DELAY, DEFAULT_DELAY).coerceIn(MIN_DELAY, MAX_DELAY)
        set(value) = prefs.edit().putInt(KEY_DELAY, value.coerceIn(MIN_DELAY, MAX_DELAY)).apply()

    var launchOnBoot: Boolean
        get() = prefs.getBoolean(KEY_LAUNCH, false)
        set(value) = prefs.edit().putBoolean(KEY_LAUNCH, value).apply()

    var keepOverlay: Boolean
        get() = prefs.getBoolean(KEY_KEEP_OVERLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_OVERLAY, value).apply()

    var aggressiveRetry: Boolean
        get() = prefs.getBoolean(KEY_RETRY, true)
        set(value) = prefs.edit().putBoolean(KEY_RETRY, value).apply()

    /** Advanced: user-supplied OEM broadcast action. */
    var customOemAction: String?
        get() = prefs.getString(KEY_CUSTOM_ACTION, null)
        set(value) = prefs.edit().putString(KEY_CUSTOM_ACTION, value).apply()

    /** Advanced: user-supplied extras as "key=value" lines. {port} is substituted. */
    var customOemExtras: String?
        get() = prefs.getString(KEY_CUSTOM_EXTRAS, null)
        set(value) = prefs.edit().putString(KEY_CUSTOM_EXTRAS, value).apply()

    // ---------------------------------------------------------------- updates

    var autoUpdateCheck: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UPDATE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_UPDATE, value).apply()

    /** Last attempt, successful or not; throttles automatic checks. */
    var lastUpdateAttempt: Long
        get() = prefs.getLong(KEY_UPDATE_ATTEMPT, 0L)
        set(value) = prefs.edit().putLong(KEY_UPDATE_ATTEMPT, value).apply()

    /** Last successful check. */
    var lastUpdateCheck: Long
        get() = prefs.getLong(KEY_UPDATE_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_UPDATE_CHECK, value).apply()

    /** Version offered by the last successful check. */
    var lastUpdateVersion: String?
        get() = prefs.getString(KEY_UPDATE_VERSION, null)
        set(value) = prefs.edit().putString(KEY_UPDATE_VERSION, value).apply()

    /** Version the user explicitly postponed, so auto-prompts stay quiet. */
    var dismissedUpdateVersion: String?
        get() = prefs.getString(KEY_UPDATE_DISMISSED, null)
        set(value) = prefs.edit().putString(KEY_UPDATE_DISMISSED, value).apply()

    var targetPort: HdmiPort
        get() = HdmiPort.fromNumber(portNumber) ?: HdmiPort.HDMI1
        set(value) {
            portNumber = value.number
        }

    // ---------------------------------------------------------------- outcomes

    fun recordOutcome(success: Boolean, strategy: String, detail: String) {
        prefs.edit()
            .putBoolean(KEY_LAST_SUCCESS, success)
            .putString(KEY_LAST_STRATEGY, strategy)
            .putString(KEY_LAST_DETAIL, detail)
            .putLong(KEY_LAST_AT, System.currentTimeMillis())
            .apply()
    }

    fun lastOutcome(): LastOutcome? {
        if (!prefs.contains(KEY_LAST_AT)) return null
        return LastOutcome(
            success = prefs.getBoolean(KEY_LAST_SUCCESS, false),
            strategy = prefs.getString(KEY_LAST_STRATEGY, "") ?: "",
            detail = prefs.getString(KEY_LAST_DETAIL, "") ?: "",
            at = prefs.getLong(KEY_LAST_AT, 0L)
        )
    }

    // ------------------------------------------------------------ boot dedupe

    fun shouldAcceptTrigger(action: String, now: Long): Boolean {
        val previousAction = prefs.getString(KEY_TRIGGER_ACTION, null)
        val previousAt = prefs.getLong(KEY_TRIGGER_AT, 0L)
        if (previousAction == null || now - previousAt > FIVE_MINUTES) return true
        // The same broadcast twice in a row is a duplicate.
        if (previousAction == action) return false
        // Different actions around one boot (LOCKED_BOOT -> BOOT -> UNLOCK) are
        // all accepted; the receiver decides whether work is already underway.
        return true
    }

    fun noteTrigger(action: String, now: Long) {
        prefs.edit().putString(KEY_TRIGGER_ACTION, action).putLong(KEY_TRIGGER_AT, now).apply()
    }

    fun triggerAt(): Long = prefs.getLong(KEY_TRIGGER_AT, 0L)

    /**
     * Marks that a switch attempt has actually started. The boot receiver uses
     * this so later broadcasts for the same boot (BOOT_COMPLETED after
     * USER_UNLOCKED, for example) do not restart the delay loop.
     */
    fun noteAttemptStarted(now: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_ATTEMPT_AT, now).apply()
    }

    fun attemptAt(): Long = prefs.getLong(KEY_ATTEMPT_AT, 0L)

    fun lastSuccessSince(since: Long): Boolean {
        val outcome = lastOutcome() ?: return false
        return outcome.success && outcome.at >= since
    }

    /**
     * Drops trigger/attempt markers left over from a previous run of the system
     * (a manual switch or app update seconds before a power cut, for example).
     * Wall-clock time at boot is `now - elapsedRealtime`, so anything stamped
     * before that belongs to the earlier boot and must not suppress this one.
     */
    fun clearStateFromPreviousBoot(now: Long = System.currentTimeMillis()) {
        val bootedAt = now - android.os.SystemClock.elapsedRealtime()
        if (triggerAt() < bootedAt) clearTrigger()
        if (attemptAt() < bootedAt) prefs.edit().remove(KEY_ATTEMPT_AT).apply()
    }

    fun clearTrigger() {
        prefs.edit().remove(KEY_TRIGGER_ACTION).remove(KEY_TRIGGER_AT).apply()
    }

    // --------------------------------------------------------------------- log

    fun appendLog(line: String) {
        val stamp = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
        val entry = "$stamp  $line"
        val current = prefs.getString(KEY_LOG, "") ?: ""
        val lines = current.lineSequence().filter { it.isNotBlank() }.toMutableList()
        lines.add(0, entry)
        val trimmed = lines.take(MAX_LOG_LINES).joinToString("\n")
        prefs.edit().putString(KEY_LOG, trimmed).apply()
    }

    fun recentLog(): List<String> =
        (prefs.getString(KEY_LOG, "") ?: "").lineSequence().filter { it.isNotBlank() }.toList()

    fun clearLog() = prefs.edit().remove(KEY_LOG).apply()

    // -------------------------------------------------------------- migration

    /**
     * On first run after an upgrade from a credential-storage build, copy values
     * across. Safe to call on every start.
     */
    fun migrateIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        if (prefs.contains(KEY_ENABLED)) return
        val legacy = runCatching {
            appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        }.getOrNull() ?: return
        if (!legacy.contains(KEY_ENABLED)) return
        prefs.edit().apply {
            putBoolean(KEY_ENABLED, legacy.getBoolean(KEY_ENABLED, true))
            putInt(KEY_PORT, legacy.getInt(KEY_PORT, 1))
            putString(KEY_INPUT_ID, legacy.getString(KEY_INPUT_ID, null))
            putString(KEY_INPUT_LABEL, legacy.getString(KEY_INPUT_LABEL, null))
            putInt(KEY_DELAY, legacy.getInt(KEY_DELAY, DEFAULT_DELAY))
            putBoolean(KEY_LAUNCH, legacy.getBoolean(KEY_LAUNCH, false))
            putBoolean(KEY_KEEP_OVERLAY, legacy.getBoolean(KEY_KEEP_OVERLAY, true))
            putBoolean(KEY_RETRY, legacy.getBoolean(KEY_RETRY, true))
        }.apply()
        Log.d(TAG, "Migrated settings from credential storage")
    }

    data class LastOutcome(
        val success: Boolean,
        val strategy: String,
        val detail: String,
        val at: Long
    )

    companion object {
        private const val TAG = "SettingsRepository"
        const val PREFS_NAME = "autohdmi_settings"
        private const val LEGACY_PREFS = "autohdmi_settings"

        /** 0 means switch as soon as the boot broadcast is handled. */
        const val MIN_DELAY = 0
        const val MAX_DELAY = 30
        const val DEFAULT_DELAY = 15
        private const val MAX_LOG_LINES = 8
        private const val FIVE_MINUTES = 5 * 60 * 1000L

        const val ACTION_USER_UNLOCKED = "android.intent.action.USER_UNLOCKED"
        const val ACTION_LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED"

        private const val KEY_ENABLED = "enabled"
        private const val KEY_PORT = "port_number"
        private const val KEY_INPUT_ID = "input_id"
        private const val KEY_INPUT_LABEL = "input_label"
        private const val KEY_DELAY = "delay_seconds"
        private const val KEY_LAUNCH = "launch_on_boot"
        private const val KEY_KEEP_OVERLAY = "keep_overlay"
        private const val KEY_RETRY = "aggressive_retry"
        private const val KEY_CUSTOM_ACTION = "custom_oem_action"
        private const val KEY_CUSTOM_EXTRAS = "custom_oem_extras"
        private const val KEY_AUTO_UPDATE = "auto_update_check"
        private const val KEY_UPDATE_ATTEMPT = "update_attempt_at"
        private const val KEY_UPDATE_CHECK = "update_checked_at"
        private const val KEY_UPDATE_VERSION = "update_version"
        private const val KEY_UPDATE_DISMISSED = "update_dismissed_version"
        private const val KEY_LAST_SUCCESS = "last_success"
        private const val KEY_LAST_STRATEGY = "last_strategy"
        private const val KEY_LAST_DETAIL = "last_detail"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_TRIGGER_ACTION = "trigger_action"
        private const val KEY_TRIGGER_AT = "trigger_at"
        private const val KEY_ATTEMPT_AT = "attempt_at"
        private const val KEY_LOG = "switch_log"

        private fun directBootPrefs(ctx: Context): SharedPreferences =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                ctx.createDeviceProtectedStorageContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
    }
}
