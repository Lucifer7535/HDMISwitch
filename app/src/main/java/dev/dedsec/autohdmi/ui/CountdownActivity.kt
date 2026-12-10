package dev.dedsec.autohdmi.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.databinding.ActivityCountdownBinding
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fullscreen countdown shown while the boot delay runs, so the user can see that
 * the input is about to change even on launchers that do not surface
 * notifications.
 *
 * The activity owns the timer instead of using a deadline handed down by the
 * service: launching an activity takes a moment (especially during boot), so a
 * pre-computed deadline would skip the first numbers. It tells
 * [CountdownSchedule] when it will finish, and the service waits for exactly
 * that moment before switching.
 */
class CountdownActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val binding = ActivityCountdownBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val label = intent.getStringExtra(EXTRA_LABEL) ?: getString(R.string.app_name)
        val seconds = intent.getIntExtra(EXTRA_SECONDS, 5).coerceAtLeast(1)
        val deadline = SystemClock.elapsedRealtime() + seconds * 1_000L

        // Lets SwitchRetryService wait for the countdown instead of its own
        // stopwatch, which would start before this activity is even visible.
        CountdownSchedule.report(deadline)
        AppLog.d("Countdown started for $label (${seconds}s)")

        binding.countdownTitle.text = getString(R.string.countdown_title, label)

        lifecycleScope.launch {
            while (true) {
                val remainingMs = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                val remaining = ((remainingMs + 999L) / 1_000L).toInt()
                if (remaining <= 0) break
                binding.countdownNumber.text = remaining.toString()
                delay(100L)
            }
            finish()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // Hides the screen only; the configured switch still happens.
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_SECONDS = "extra_seconds"

        fun newIntent(context: Context, label: String, seconds: Int): Intent =
            Intent(context, CountdownActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(EXTRA_LABEL, label)
                putExtra(EXTRA_SECONDS, seconds)
            }
    }
}

/**
 * One-shot in-process handshake between [CountdownActivity] and
 * [dev.dedsec.autohdmi.service.SwitchRetryService]. Both run in the app process,
 * so a plain deferred is enough; it also works when the activity cannot be
 * started at all (the service just falls back to its own delay).
 */
object CountdownSchedule {

    @Volatile
    private var pending: CompletableDeferred<Long>? = null

    fun expect(): CompletableDeferred<Long> {
        val deferred = CompletableDeferred<Long>()
        pending = deferred
        return deferred
    }

    fun report(deadline: Long) {
        pending?.complete(deadline)
    }

    fun cancel() {
        pending = null
    }
}
