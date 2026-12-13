package dev.dedsec.autohdmi.switch.strategy

import android.content.Context
import android.content.Intent
import dev.dedsec.autohdmi.switch.HdmiSwitcher
import dev.dedsec.autohdmi.switch.OemProfile
import dev.dedsec.autohdmi.switch.OemProfiles
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sends an OEM-specific broadcast. Profiles come from a verified table plus an
 * advanced user-defined action, because brands rarely share one convention.
 */
class OemIntentStrategy(private val context: Context) : HdmiSwitcher {

    override val name: String = NAME

    override suspend fun isAvailable(target: SwitchTarget): Boolean = withContext(Dispatchers.IO) {
        val profile = resolveProfile() ?: return@withContext false
        profile.id == CUSTOM_ID || OemProfiles.reachable(context, profile)
    }

    override suspend fun switchTo(target: SwitchTarget): SwitchOutcome = withContext(Dispatchers.IO) {
        val profile = resolveProfile()
            ?: return@withContext SwitchOutcome.Failure(name, "no OEM hook on this device")

        val intent = Intent(profile.action)
        profile.packageName?.let { intent.setPackage(it) }
        profile.extras.forEach { (key, value) ->
            intent.putExtra(key, value.replace("{port}", target.port.number.toString()))
        }
        profile.portExtraKey?.let { intent.putExtra(it, target.port.number) }

        return@withContext try {
            context.sendBroadcast(intent)
            SwitchOutcome.Success(name, "${profile.action} sent")
        } catch (t: Throwable) {
            SwitchOutcome.Failure(name, t.message ?: t.javaClass.simpleName)
        }
    }

    fun resolveProfile(): OemProfile? =
        OemProfiles.resolve(context) ?: OemProfiles.custom(context)

    companion object {
        const val NAME = "OEM intent"

        private const val CUSTOM_ID = "custom"
    }
}
