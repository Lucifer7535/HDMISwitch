package dev.dedsec.autohdmi.switch

import android.content.Context
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.switch.strategy.CecStrategy
import dev.dedsec.autohdmi.switch.strategy.KeyEventStrategy
import dev.dedsec.autohdmi.switch.strategy.MediaRouterStrategy
import dev.dedsec.autohdmi.switch.strategy.OemIntentStrategy
import dev.dedsec.autohdmi.switch.strategy.TvInputPassthroughStrategy
import dev.dedsec.autohdmi.util.AppLog

/**
 * Walks the strategy chain and stops at the first success. Every attempt is
 * logged so the settings screen can explain what actually happened.
 *
 * Strategies are created lazily: on the boot path only the one that worked last
 * time is normally instantiated, which keeps class loading off the critical
 * window between the boot broadcast and the input switch.
 */
class SwitchEngine(
    context: Context,
    private val repo: SettingsRepository = SettingsRepository(context)
) {
    private val appContext = context.applicationContext

    private class Slot(val name: String, val create: () -> HdmiSwitcher)

    private val slots: List<Slot> = listOf(
        Slot(MediaRouterStrategy.NAME) { MediaRouterStrategy(appContext) },
        Slot(TvInputPassthroughStrategy.NAME) { TvInputPassthroughStrategy(appContext) },
        Slot(OemIntentStrategy.NAME) { OemIntentStrategy(appContext) },
        Slot(CecStrategy.NAME) { CecStrategy(appContext) },
        Slot(KeyEventStrategy.NAME) { KeyEventStrategy(appContext) }
    )

    /**
     * Starts with the strategy that worked last time. On panels where MediaRouter
     * is not wired up, this avoids probing a dead path for a second on every boot.
     */
    private val preferredStrategy: String? = repo.lastOutcome()
        ?.takeIf { it.success }
        ?.strategy
        ?.takeIf { name -> slots.any { it.name == name } }

    private val orderedSlots: List<Slot> = preferredStrategy?.let { name ->
        slots.filter { it.name == name } +
            slots.filterNot { it.name == name }
    } ?: slots

    suspend fun run(
        target: SwitchTarget,
        trigger: String = "manual",
        recordFailure: Boolean = true
    ): SwitchOutcome {
        repo.appendLog("[$trigger] target ${target.displayLabel}")
        preferredStrategy?.let {
            repo.appendLog("[$trigger] preferring $it from last success")
        }

        var last: SwitchOutcome = SwitchOutcome.Unsupported("no strategy could handle ${target.displayLabel}")
        for (slot in orderedSlots) {
            val strategy = slot.create()
            val available = runCatching { strategy.isAvailable(target) }
                .onFailure { AppLog.w("${slot.name} availability check failed", it) }
                .getOrDefault(false)
            if (!available) {
                repo.appendLog("[$trigger] skip ${slot.name} (unavailable)")
                continue
            }

            repo.appendLog("[$trigger] try ${slot.name}")
            val outcome = runCatching { strategy.switchTo(target) }
                .getOrElse { t ->
                    AppLog.w("${slot.name} threw", t)
                    SwitchOutcome.Failure(slot.name, t.message ?: t.javaClass.simpleName)
                }
            repo.appendLog("[$trigger] ${outcome.describe()}")

            if (outcome is SwitchOutcome.Success) {
                // Remember the fully resolved input so the next boot can skip the
                // TvInputManager enumeration entirely (see TargetResolver).
                if (!target.inputId.isNullOrBlank() &&
                    (repo.inputId != target.inputId || repo.inputLabel != target.inputLabel)
                ) {
                    repo.inputId = target.inputId
                    repo.inputLabel = target.inputLabel
                }
                repo.recordOutcome(true, outcome.strategy, outcome.detail)
                return outcome
            }
            last = outcome
        }

        val success = last is SwitchOutcome.Success
        val strategy = when (last) {
            is SwitchOutcome.Success -> last.strategy
            is SwitchOutcome.Failure -> last.strategy
            is SwitchOutcome.Unsupported -> "none"
        }
        // An early boot attempt can fail only because the platform is not ready
        // yet; it must not downgrade the strategy preference used later.
        if (recordFailure) repo.recordOutcome(success, strategy, last.describe())
        return last
    }
}
