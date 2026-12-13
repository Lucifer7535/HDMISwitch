package dev.dedsec.autohdmi.switch.strategy

import android.content.Context
import dev.dedsec.autohdmi.data.HdmiPort
import dev.dedsec.autohdmi.switch.HdmiSwitcher
import dev.dedsec.autohdmi.switch.RootKeyInjector
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Injects KEYCODE_TV_INPUT_HDMI_1..4. A normal app cannot do this (INJECT_EVENTS
 * is signature-level), so the only working path is a rooted/kiosk device where
 * `su -c input keyevent` is permitted. The accessibility UI-automation fallback
 * lives in HdmiAccessibilityService and is driven from the in-app guide.
 */
class KeyEventStrategy(private val context: Context) : HdmiSwitcher {

    override val name: String = NAME

    private val injector = RootKeyInjector.shared()

    override suspend fun isAvailable(target: SwitchTarget): Boolean = withContext(Dispatchers.IO) {
        target.port.keyCode != null && injector.isRootAvailable()
    }

    override suspend fun switchTo(target: SwitchTarget): SwitchOutcome = withContext(Dispatchers.IO) {
        val keyCode = target.port.keyCode
            ?: return@withContext SwitchOutcome.Failure(name, "${target.port.label} has no HDMI keycode")
        if (!injector.isRootAvailable()) {
            return@withContext SwitchOutcome.Failure(name, "root not available")
        }
        if (injector.sendKey(keyCode)) {
            SwitchOutcome.Success(name, "injected keycode $keyCode")
        } else {
            SwitchOutcome.Failure(name, "keycode $keyCode was rejected")
        }
    }

    companion object {
        const val NAME = "Key injection"
    }
}
