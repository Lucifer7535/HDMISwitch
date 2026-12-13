package dev.dedsec.autohdmi.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.media.tv.TvContract
import android.media.tv.TvView
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.CompletableDeferred

/**
 * Fullscreen passthrough session. Tuning a TvView to an HDMI input is the only
 * public way to display that input; on several panels the framework also switches
 * the hardware source, on others it simply takes over the screen.
 *
 * Deliberately a plain [Activity] (no AppCompat): this is launched during boot at
 * the same moment as the TV launcher, and the smaller class-loading footprint
 * gets the input on screen sooner.
 *
 * During a cold boot the TvInput service can still be starting when this activity
 * opens, so a failed tune is retried a few times before reporting failure.
 *
 * The switch strategy waits for [OverlayStatus]. On most OEM builds the video
 * callback never fires for passthrough inputs even though the hardware switches,
 * so the tune itself being accepted is reported as soon as the activity is
 * resumed; a later [TvView.TvInputCallback.onVideoAvailable] still upgrades the
 * reported detail to "tuned".
 */
class InputOverlayActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())

    private var tvView: TvView? = null
    private var hint: TextView? = null
    private var currentInputId: String? = null
    private var connected = false
    private var resumed = false
    private var tuneIssued = false
    private var reported = false
    private var tuneRetries = 0

    private val retryTune = Runnable {
        val inputId = currentInputId
        if (!connected && !isFinishing && inputId != null) {
            AppLog.d("Retrying TvView tune for $inputId ($tuneRetries/$MAX_TUNE_RETRIES)")
            tuneInputWithoutResettingRetries(inputId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val inputId = intent.getStringExtra(EXTRA_INPUT_ID)
        if (inputId.isNullOrBlank()) {
            AppLog.w("InputOverlayActivity started without an input id")
            finish()
            return
        }
        val label = intent.getStringExtra(EXTRA_INPUT_LABEL) ?: inputId

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val view = TvView(this).apply {
            setCallback(object : TvView.TvInputCallback() {
                override fun onConnectionFailed(inputId: String) {
                    AppLog.w("TvView connection failed for $inputId")
                    scheduleRetry(inputId)
                }

                override fun onVideoAvailable(inputId: String) {
                    connected = true
                    handler.removeCallbacks(retryTune)
                    OverlayStatus.reportConnected(inputId)
                }

                override fun onVideoUnavailable(inputId: String, reason: Int) {
                    // The input is connected but has no picture yet (or the source
                    // is off). This is not a connection failure; keep waiting.
                    AppLog.w("TvView video unavailable for $inputId (reason=$reason)")
                }
            })
        }
        root.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val hintView = TextView(this).apply {
            text = getString(R.string.overlay_hint, label)
            setTextColor(Color.WHITE)
            textSize = 16f
            setBackgroundColor(0x66000000)
            setPadding(48, 20, 48, 20)
        }
        root.addView(
            hintView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = 48 }
        )

        setContentView(root)
        tvView = view
        hint = hintView

        tuneInput(inputId)

        hintView.animate().alpha(0f).setStartDelay(3_000).setDuration(800).start()

        if (!SettingsRepository(this).keepOverlay) {
            handler.postDelayed({ finish() }, 6_000)
        }
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        val newIntent = intent ?: return
        setIntent(newIntent)
        val inputId = newIntent.getStringExtra(EXTRA_INPUT_ID) ?: return
        val label = newIntent.getStringExtra(EXTRA_INPUT_LABEL) ?: inputId
        hint?.text = getString(R.string.overlay_hint, label)
        tuneInput(inputId)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        reportShownIfTuned()
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    private fun tuneInput(inputId: String) {
        val view = tvView ?: return
        currentInputId = inputId
        connected = false
        reported = false
        tuneIssued = false
        tuneRetries = 0
        handler.removeCallbacks(retryTune)
        try {
            view.reset()
            view.tune(inputId, TvContract.buildChannelUriForPassthroughInput(inputId))
            tuneIssued = true
            // The activity may already be resumed when a duplicate trigger
            // re-tunes it, so report without waiting for another onResume.
            reportShownIfTuned()
        } catch (t: Throwable) {
            AppLog.e("Tuning passthrough input failed", t)
            scheduleRetry(inputId)
        }
    }

    /**
     * A successful tune is what actually selects the hardware input, and on this
     * platform the video callback can arrive long after (or never). Completing
     * the handshake here keeps the boot path fast while still confirming that
     * the overlay really opened.
     */
    private fun reportShownIfTuned() {
        if (reported || !tuneIssued || !resumed || isFinishing) return
        val inputId = currentInputId ?: return
        reported = true
        AppLog.d("TvView tuned $inputId, reporting overlay shown")
        OverlayStatus.reportShown(inputId)
    }

    private fun scheduleRetry(inputId: String) {
        if (connected || isFinishing) return
        if (tuneRetries >= MAX_TUNE_RETRIES) {
            OverlayStatus.reportFailed(inputId)
            finish()
            return
        }
        tuneRetries++
        handler.removeCallbacks(retryTune)
        handler.postDelayed(retryTune, TUNE_RETRY_DELAY_MS)
    }

    private fun tuneInputWithoutResettingRetries(inputId: String) {
        val view = tvView ?: return
        try {
            view.reset()
            view.tune(inputId, TvContract.buildChannelUriForPassthroughInput(inputId))
            tuneIssued = true
            reportShownIfTuned()
        } catch (t: Throwable) {
            AppLog.e("Retuning passthrough input failed", t)
            scheduleRetry(inputId)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (!reported) {
            currentInputId?.let { OverlayStatus.reportFailed(it) }
        }
        runCatching { tvView?.reset() }
        tvView = null
        hint = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INPUT_ID = "extra_input_id"
        const val EXTRA_INPUT_LABEL = "extra_input_label"
        private const val MAX_TUNE_RETRIES = 5
        private const val TUNE_RETRY_DELAY_MS = 350L
    }
}

/**
 * One-shot handshake between [InputOverlayActivity] and the TvInput strategy.
 * Both run in the app process, so a plain deferred is enough. A timeout means the
 * platform never reported either result, in which case the caller keeps the old
 * "overlay opened" behaviour.
 */
object OverlayStatus {

    enum class Result { SHOWN, CONNECTED, FAILED }

    @Volatile
    private var expectedInputId: String? = null

    @Volatile
    private var pending: CompletableDeferred<Result>? = null

    fun expect(inputId: String): CompletableDeferred<Result> {
        val deferred = CompletableDeferred<Result>()
        expectedInputId = inputId
        pending = deferred
        return deferred
    }

    /** The activity resumed with the input tuned; the panel is switching. */
    fun reportShown(inputId: String) {
        if (inputId == expectedInputId) pending?.complete(Result.SHOWN)
    }

    fun reportConnected(inputId: String) {
        if (inputId == expectedInputId) pending?.complete(Result.CONNECTED)
    }

    fun reportFailed(inputId: String) {
        if (inputId == expectedInputId) pending?.complete(Result.FAILED)
    }

    fun cancel() {
        expectedInputId = null
        pending = null
    }
}
