package dev.dedsec.autohdmi.switch

import dev.dedsec.autohdmi.data.HdmiPort

/** What to switch to: a logical port plus, when known, the OEM TvInputInfo id. */
data class SwitchTarget(
    val port: HdmiPort,
    val inputId: String? = null,
    val inputLabel: String? = null,
    /** Resolved once by TargetResolver so strategies do not re-enumerate TvInputManager. */
    val input: HdmiInputRef? = null
) {
    val displayLabel: String get() = inputLabel ?: port.label
}

sealed interface SwitchOutcome {
    data class Success(val strategy: String, val detail: String = "") : SwitchOutcome
    data class Failure(val strategy: String, val reason: String) : SwitchOutcome
    data class Unsupported(val reason: String) : SwitchOutcome

    fun describe(): String = when (this) {
        is Success -> "SUCCESS via $strategy${if (detail.isBlank()) "" else " ($detail)"}"
        is Failure -> "FAILED via $strategy: $reason"
        is Unsupported -> "UNSUPPORTED: $reason"
    }
}

/** One HDMI input as exposed by TvInputManager. */
data class HdmiInputRef(
    val id: String,
    val label: String,
    val portNumber: Int?,
    val type: Int
)

/** A discovered MediaRouter live-video route. */
data class RouteRef(val id: String, val name: String)
