package dev.dedsec.autohdmi.switch.strategy

import android.content.Context
import android.content.Intent
import dev.dedsec.autohdmi.switch.CapabilityProbe
import dev.dedsec.autohdmi.switch.HdmiSwitcher
import dev.dedsec.autohdmi.switch.PortMatch
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import dev.dedsec.autohdmi.ui.InputOverlayActivity
import dev.dedsec.autohdmi.ui.OverlayStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens a fullscreen TvView tuned to the passthrough HDMI input. On panels with
 * internal HDMI switching this is equivalent to selecting that source; on some
 * OEM builds the framework switches the hardware input globally instead.
 */
class TvInputPassthroughStrategy(private val context: Context) : HdmiSwitcher {

    override val name: String = NAME

    override suspend fun isAvailable(target: SwitchTarget): Boolean {
        if (target.input != null || !target.inputId.isNullOrBlank()) return true
        return withContext(Dispatchers.IO) {
            CapabilityProbe.hdmiInputs(context).any { PortMatch.inputMatches(target.port, it, target) }
        }
    }

    override suspend fun switchTo(target: SwitchTarget): SwitchOutcome {
        val input = target.input ?: withContext(Dispatchers.IO) {
            CapabilityProbe.hdmiInputs(context).firstOrNull {
                PortMatch.inputMatches(target.port, it, target)
            }
        } ?: return SwitchOutcome.Failure(name, "no HDMI TvInputInfo for ${target.displayLabel}")

        // No Dispatchers.Main hop here: startActivity is a binder call and is
        // safe off the main thread. During boot the main thread can be busy for
        // a second or more, and the activity is launched by the system anyway.
        val intent = Intent(context, InputOverlayActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(InputOverlayActivity.EXTRA_INPUT_ID, input.id)
            putExtra(InputOverlayActivity.EXTRA_INPUT_LABEL, input.label)
        }
        val signal = OverlayStatus.expect(input.id)
        return try {
            context.startActivity(intent)
            when (withTimeoutOrNull(OVERLAY_SHOW_TIMEOUT_MS) { signal.await() }) {
                OverlayStatus.Result.CONNECTED -> SwitchOutcome.Success(name, "tuned ${input.label}")
                OverlayStatus.Result.SHOWN -> SwitchOutcome.Success(name, "opened ${input.label}")
                OverlayStatus.Result.FAILED ->
                    SwitchOutcome.Failure(name, "TvView could not open ${input.label}")
                // Some OEM builds never invoke the callback even though the
                // overlay is visible; keep the old optimistic behaviour then.
                null -> SwitchOutcome.Success(name, "opened ${input.label}")
            }
        } catch (t: Throwable) {
            SwitchOutcome.Failure(name, "could not open input overlay: ${t.message}")
        } finally {
            OverlayStatus.cancel()
        }
    }

    companion object {
        const val NAME = "TvInputManager"

        /**
         * Waiting for the hardware video callback costs seconds and never fires
         * on some panels; the activity reports "shown" as soon as it is resumed
         * with a tuned TvView, which is enough. The timeout only covers a
         * genuinely blocked activity launch.
         */
        private const val OVERLAY_SHOW_TIMEOUT_MS = 2_500L
    }
}
