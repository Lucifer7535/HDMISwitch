package dev.dedsec.autohdmi.switch.strategy

import android.content.Context
import androidx.mediarouter.media.MediaRouter
import dev.dedsec.autohdmi.switch.HdmiSwitcher
import dev.dedsec.autohdmi.switch.PortMatch
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Asks the MediaRouter to select the route that corresponds to the requested
 * HDMI input. This is the least invasive direct path and works on TV panels whose
 * OEM wired TvInputManager routes into MediaRouter.
 *
 * Uses the AndroidX MediaRouter because the platform class's `getInstance` and
 * `RouteInfo.getId` are not part of the public SDK stubs. AndroidX wraps the
 * platform router, so system live-video routes are included.
 */
class MediaRouterStrategy(private val context: Context) : HdmiSwitcher {

    override val name: String = NAME

    override suspend fun isAvailable(target: SwitchTarget): Boolean {
        return withContext(Dispatchers.Main) { findRoute(target) != null }
    }

    override suspend fun switchTo(target: SwitchTarget): SwitchOutcome = withContext(Dispatchers.Main) {
        val router = MediaRouter.getInstance(context)
        val route = findRoute(target)
            ?: return@withContext SwitchOutcome.Failure(name, "no route for ${target.displayLabel}")

        return@withContext try {
            router.selectRoute(route)
            delay(700)
            val selected = router.getSelectedRoute()
            if (selected?.id == route.id) {
                SwitchOutcome.Success(name, "route \"${route.name}\" selected")
            } else {
                SwitchOutcome.Failure(name, "route selection did not stick")
            }
        } catch (t: Throwable) {
            SwitchOutcome.Failure(name, t.message ?: t.javaClass.simpleName)
        }
    }

    /**
     * Route discovery is asynchronous, so give the system provider a moment to
     * publish its routes before declaring the strategy unavailable.
     */
    private suspend fun findRoute(target: SwitchTarget): MediaRouter.RouteInfo? {
        val router = MediaRouter.getInstance(context)
        repeat(2) { attempt ->
            val route = router.routes.firstOrNull {
                PortMatch.routeMatches(target.port, it.id, it.name ?: "", target)
            }
            if (route != null) return route
            if (attempt < 1) delay(250)
        }
        return null
    }

    companion object {
        const val NAME = "MediaRouter"
    }
}
