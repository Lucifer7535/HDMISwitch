package dev.dedsec.autohdmi.switch

import android.content.Context
import dev.dedsec.autohdmi.data.SettingsRepository

object TargetResolver {

    /**
     * Prefers the exact TvInputInfo the user picked, then a port-number match,
     * then the bare logical port (for OEM/CEC/keycode strategies).
     */
    fun resolve(context: Context, repo: SettingsRepository): SwitchTarget {
        val port = repo.targetPort
        val inputs = CapabilityProbe.hdmiInputs(context)
        val savedId = repo.inputId

        val input = inputs.firstOrNull { it.id == savedId }
            ?: inputs.firstOrNull { PortMatch.inputMatches(port, it, SwitchTarget(port)) }

        return SwitchTarget(
            port = port,
            inputId = input?.id ?: savedId,
            inputLabel = input?.label ?: repo.inputLabel
        )
    }
}
