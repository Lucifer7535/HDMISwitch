package dev.dedsec.autohdmi.switch

import android.content.Context
import android.media.tv.TvInputInfo
import dev.dedsec.autohdmi.data.SettingsRepository

object TargetResolver {

    /**
     * Prefers the exact TvInputInfo the user picked, then a port-number match,
     * then the bare logical port (for OEM/CEC/keycode strategies).
     */
    fun resolve(context: Context, repo: SettingsRepository): SwitchTarget {
        val port = repo.targetPort
        val savedId = repo.inputId
        val savedLabel = repo.inputLabel

        // Fast path for boot: the saved id is almost always still valid, and
        // enumerating TvInputManager right after boot can take a second. Build
        // the ref directly so the TvInput strategy never has to enumerate.
        if (!savedId.isNullOrBlank()) {
            val label = savedLabel ?: port.label
            return SwitchTarget(
                port = port,
                inputId = savedId,
                inputLabel = label,
                input = HdmiInputRef(
                    id = savedId,
                    label = label,
                    portNumber = port.number,
                    type = TvInputInfo.TYPE_HDMI
                )
            )
        }

        val inputs = CapabilityProbe.hdmiInputs(context)
        val input = inputs.firstOrNull { PortMatch.inputMatches(port, it, SwitchTarget(port)) }

        return SwitchTarget(
            port = port,
            inputId = input?.id,
            inputLabel = input?.label ?: savedLabel,
            input = input
        )
    }
}
