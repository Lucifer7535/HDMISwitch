package dev.dedsec.autohdmi.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.dedsec.autohdmi.data.HdmiPort
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.service.SwitchRetryService

/**
 * Debug-build only. Trigger a switch without waiting for the boot delay:
 *
 *   adb shell am broadcast -a dev.dedsec.autohdmi.DEBUG_SWITCH \
 *       -n dev.dedsec.autohdmi/.debug.DebugSwitchReceiver --ei port 2
 */
class DebugSwitchReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val repo = SettingsRepository(context)
        if (intent.hasExtra(EXTRA_PORT)) {
            val port = intent.getIntExtra(EXTRA_PORT, repo.portNumber)
            HdmiPort.fromNumber(port)?.let {
                repo.portNumber = it.number
                repo.inputId = null
                repo.inputLabel = null
            }
        }
        SwitchRetryService.start(
            context,
            SwitchRetryService.DEBUG_TRIGGER,
            skipDelay = !intent.getBooleanExtra(EXTRA_HONOR_DELAY, false)
        )
    }

    private companion object {
        const val EXTRA_PORT = "port"
        const val EXTRA_HONOR_DELAY = "honor_delay"
    }
}
