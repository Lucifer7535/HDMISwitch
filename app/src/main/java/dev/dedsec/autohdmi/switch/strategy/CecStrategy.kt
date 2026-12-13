package dev.dedsec.autohdmi.switch.strategy

import android.content.Context
import dev.dedsec.autohdmi.switch.HdmiSwitcher
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.reflect.Proxy

/**
 * Experimental: asks HDMI-CEC to make this box the active source. Useful on
 * set-top boxes, where "switching the TV's HDMI port" means telling a separate
 * panel to select the port this box is plugged into.
 *
 * HdmiControlManager#getPlaybackClient is @SystemApi, so this is reflection-only
 * and expected to fail on most retail TVs. It never throws out of the strategy.
 */
class CecStrategy(private val context: Context) : HdmiSwitcher {

    override val name: String = NAME

    override suspend fun isAvailable(target: SwitchTarget): Boolean = withContext(Dispatchers.IO) {
        playbackClient() != null
    }

    override suspend fun switchTo(target: SwitchTarget): SwitchOutcome = withContext(Dispatchers.IO) {
        val client = playbackClient()
            ?: return@withContext SwitchOutcome.Failure(name, "HDMI-CEC playback client unavailable")
        return@withContext try {
            val callbackClass = Class.forName("android.hardware.hdmi.HdmiControlManager\$ResultCallback")
            val callback = Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass)
            ) { _, _, _ -> null }
            val method = client.javaClass.getMethod("oneTouchPlay", callbackClass)
            method.invoke(client, callback)
            SwitchOutcome.Success(name, "one-touch-play requested")
        } catch (t: Throwable) {
            AppLog.w("CEC oneTouchPlay failed", t)
            SwitchOutcome.Failure(name, t.cause?.message ?: t.message ?: t.javaClass.simpleName)
        }
    }

    private fun playbackClient(): Any? = runCatching {
        val manager = context.getSystemService("hdmi_control") ?: return@runCatching null
        manager.javaClass.getMethod("getPlaybackClient").invoke(manager)
    }.onFailure { AppLog.d("CEC unavailable: ${it.message}") }.getOrNull()

    companion object {
        const val NAME = "HDMI-CEC"
    }
}
