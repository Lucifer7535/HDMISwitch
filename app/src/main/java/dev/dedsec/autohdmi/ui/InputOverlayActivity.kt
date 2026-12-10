package dev.dedsec.autohdmi.ui

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import android.media.tv.TvContract
import android.media.tv.TvView
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fullscreen passthrough session. Tuning a TvView to an HDMI input is the only
 * public way to display that input; on several panels the framework also switches
 * the hardware source, on others it simply takes over the screen.
 */
class InputOverlayActivity : AppCompatActivity() {

    private var tvView: TvView? = null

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
                }

                override fun onVideoUnavailable(inputId: String, reason: Int) {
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

        val hint = TextView(this).apply {
            text = getString(R.string.overlay_hint, label)
            setTextColor(Color.WHITE)
            textSize = 16f
            setBackgroundColor(0x66000000)
            setPadding(48, 20, 48, 20)
        }
        root.addView(
            hint,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = 48 }
        )

        setContentView(root)
        tvView = view

        try {
            view.tune(inputId, TvContract.buildChannelUriForPassthroughInput(inputId))
        } catch (t: Throwable) {
            AppLog.e("Tuning passthrough input failed", t)
            finish()
            return
        }

        hint.animate().alpha(0f).setStartDelay(3_000).setDuration(800).start()

        if (!SettingsRepository(this).keepOverlay) {
            lifecycleScope.launch {
                delay(6_000)
                finish()
            }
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
        runCatching { tvView?.reset() }
        tvView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INPUT_ID = "extra_input_id"
        const val EXTRA_INPUT_LABEL = "extra_input_label"
    }
}
