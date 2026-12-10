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
 */
class SwitchEngine(
    context: Context,
    private val repo: SettingsRepository = SettingsRepository(context)
) {
    private val appContext = context.applicationContext

    private val strategies: List<HdmiSwitcher> = listOf(
        MediaRouterStrategy(appContext),
        TvInputPassthroughStrategy(appContext),
        OemIntentStrategy(appContext),
        CecStrategy(appContext),
        KeyEventStrategy(appContext)
    )

    suspend fun run(target: SwitchTarget, trigger: String = "manual"): SwitchOutcome {
        repo.appendLog("[$trigger] target ${target.displayLabel}")

        var last: SwitchOutcome = SwitchOutcome.Unsupported("no strategy could handle ${target.displayLabel}")
        for (strategy in strategies) {
            val available = runCatching { strategy.isAvailable(target) }
                .onFailure { AppLog.w("${strategy.name} availability check failed", it) }
                .getOrDefault(false)
            if (!available) {
                repo.appendLog("[$trigger] skip ${strategy.name} (unavailable)")
                continue
            }

            repo.appendLog("[$trigger] try ${strategy.name}")
            val outcome = runCatching { strategy.switchTo(target) }
                .getOrElse { t ->
                    AppLog.w("${strategy.name} threw", t)
                    SwitchOutcome.Failure(strategy.name, t.message ?: t.javaClass.simpleName)
                }
            repo.appendLog("[$trigger] ${outcome.describe()}")

            if (outcome is SwitchOutcome.Success) {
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
        repo.recordOutcome(success, strategy, last.describe())
        return last
    }
}
