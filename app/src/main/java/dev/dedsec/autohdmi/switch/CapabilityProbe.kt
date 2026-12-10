package dev.dedsec.autohdmi.switch

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.provider.Settings
import androidx.mediarouter.media.MediaRouter
import dev.dedsec.autohdmi.data.HdmiPort
import dev.dedsec.autohdmi.service.HdmiAccessibilityService
import dev.dedsec.autohdmi.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class SupportLevel { SUPPORTED, FALLBACK, UNSUPPORTED }

data class Capabilities(
    val hdmiInputs: List<HdmiInputRef>,
    val liveRoutes: List<RouteRef>,
    val oemProfile: OemProfile?,
    val hasRoot: Boolean,
    val accessibilityEnabled: Boolean,
    val cecAvailable: Boolean,
    val isTelevision: Boolean,
    val isLeanback: Boolean
) {
    val directPathAvailable: Boolean get() = hdmiInputs.isNotEmpty() || liveRoutes.isNotEmpty()

    fun supportLevel(target: SwitchTarget): SupportLevel {
        val directInput = hdmiInputs.any { PortMatch.inputMatches(target.port, it, target) }
        val directRoute = liveRoutes.any { PortMatch.routeMatches(target.port, it.id, it.name, target) }
        if (directInput || directRoute) return SupportLevel.SUPPORTED
        if (oemProfile != null || cecAvailable || hasRoot || accessibilityEnabled) {
            return SupportLevel.FALLBACK
        }
        return SupportLevel.UNSUPPORTED
    }
}

object CapabilityProbe {

    private const val TTL_MS = 30_000L

    @Volatile private var cached: Capabilities? = null
    @Volatile private var cachedAt = 0L

    suspend fun probe(context: Context, force: Boolean = false): Capabilities =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val hit = cached
            if (!force && hit != null && now - cachedAt < TTL_MS) return@withContext hit

            val caps = Capabilities(
                hdmiInputs = hdmiInputs(context),
                liveRoutes = withContext(Dispatchers.Main) { liveRoutes(context) },
                oemProfile = OemProfiles.resolve(context) ?: OemProfiles.custom(context),
                hasRoot = RootKeyInjector.shared().isRootAvailable(),
                accessibilityEnabled = isAccessibilityEnabled(context),
                cecAvailable = cecAvailable(context),
                isTelevision = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION),
                isLeanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            )
            AppLog.d(
                "Capabilities: inputs=${caps.hdmiInputs.size} routes=${caps.liveRoutes.size} " +
                    "oem=${caps.oemProfile?.id} root=${caps.hasRoot} a11y=${caps.accessibilityEnabled} " +
                    "cec=${caps.cecAvailable} tv=${caps.isTelevision}"
            )
            cached = caps
            cachedAt = now
            caps
        }

    fun invalidate() {
        cached = null
        cachedAt = 0L
    }

    /** HDMI inputs exposed through TvInputManager (panels only; STBs usually have none). */
    fun hdmiInputs(context: Context): List<HdmiInputRef> {
        return runCatching {
            val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
                ?: return@runCatching emptyList()
            manager.tvInputList
                .asSequence()
                .filter { info ->
                    runCatching {
                        info.type == TvInputInfo.TYPE_HDMI ||
                            (info.isPassthroughInput && HdmiPort.numberFromLabel(loadLabel(context, info)) != null)
                    }.getOrDefault(false)
                }
                .map { info ->
                    HdmiInputRef(
                        id = info.id,
                        label = loadLabel(context, info),
                        portNumber = portNumber(context, info),
                        type = info.type
                    )
                }
                .sortedBy { it.portNumber ?: Int.MAX_VALUE }
                .toList()
        }.onFailure { AppLog.w("TvInputManager enumeration failed", it) }
            .getOrDefault(emptyList())
    }

    /** Live-video routes exposed through the AndroidX MediaRouter (platform routes included). */
    fun liveRoutes(context: Context): List<RouteRef> {
        return runCatching {
            MediaRouter.getInstance(context).routes.map { route ->
                RouteRef(route.id, route.name?.toString() ?: "")
            }
        }.onFailure { AppLog.w("MediaRouter enumeration failed", it) }
            .getOrDefault(emptyList())
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (HdmiAccessibilityService.isRunning) return true
        return runCatching {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            val expected = ComponentName(context, HdmiAccessibilityService::class.java)
            enabled.split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }
                .any { it == expected }
        }.getOrDefault(false)
    }

    fun cecAvailable(context: Context): Boolean =
        runCatching { context.getSystemService("hdmi_control") }.getOrNull() != null

    private fun loadLabel(context: Context, info: TvInputInfo): String {
        val label = runCatching { info.loadLabel(context)?.toString() }.getOrNull()
        return label?.takeIf { it.isNotBlank() } ?: info.id
    }

    private fun portNumber(context: Context, info: TvInputInfo): Int? {
        val fromDevice = runCatching {
            val device = info.javaClass.getMethod("getHdmiDeviceInfo").invoke(info)
                ?: return@runCatching null
            device.javaClass.getMethod("getPortId").invoke(device) as? Int
        }.getOrNull()
        if (fromDevice != null && fromDevice > 0) return fromDevice
        val fromLabel = HdmiPort.numberFromLabel(loadLabel(context, info))
        if (fromLabel != null) return fromLabel
        return HdmiPort.numberFromLabel(info.id)
    }
}
