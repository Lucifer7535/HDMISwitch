package dev.dedsec.autohdmi.switch

/** One way of selecting an HDMI input. All implementations are best-effort. */
interface HdmiSwitcher {
    val name: String

    /** Cheap check before attempting; must not throw. */
    suspend fun isAvailable(target: SwitchTarget): Boolean

    suspend fun switchTo(target: SwitchTarget): SwitchOutcome
}
