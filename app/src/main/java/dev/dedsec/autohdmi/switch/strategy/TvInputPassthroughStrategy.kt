package dev.dedsec.autohdmi.switch.strategy

import android.content.Context
import android.content.Intent
import dev.dedsec.autohdmi.switch.CapabilityProbe
import dev.dedsec.autohdmi.switch.HdmiSwitcher
import dev.dedsec.autohdmi.switch.PortMatch
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import dev.dedsec.autohdmi.ui.InputOverlayActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Opens a fullscreen TvView tuned to the passthrough HDMI input. On panels with
 * internal HDMI switching this is equivalent to selecting that source; on some
 * OEM builds the framework switches the hardware input globally instead.
 */
class TvInputPassthroughStrategy(private val context: Context) : HdmiSwitcher {

    override val name: String = "TvInputManager"

    override suspend fun isAvailable(target: SwitchTarget): Boolean = withContext(Dispatchers.IO) {
        CapabilityProbe.hdmiInputs(context).any { PortMatch.inputMatches(target.port, it, target) }
    }

    override suspend fun switchTo(target: SwitchTarget): SwitchOutcome {
        val input = withContext(Dispatchers.IO) {
            CapabilityProbe.hdmiInputs(context).firstOrNull { PortMatch.inputMatches(target.port, it, target) }
        } ?: return SwitchOutcome.Failure(name, "no HDMI TvInputInfo for ${target.displayLabel}")

        return withContext(Dispatchers.Main) {
            val intent = Intent(context, InputOverlayActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(InputOverlayActivity.EXTRA_INPUT_ID, input.id)
                putExtra(InputOverlayActivity.EXTRA_INPUT_LABEL, input.label)
            }
            try {
                context.startActivity(intent)
                delay(1_200)
                SwitchOutcome.Success(name, "tuned ${input.label}")
            } catch (t: Throwable) {
                SwitchOutcome.Failure(name, "could not open input overlay: ${t.message}")
            }
        }
    }
}
