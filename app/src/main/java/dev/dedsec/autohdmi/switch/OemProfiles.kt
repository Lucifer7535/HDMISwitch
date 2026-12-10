package dev.dedsec.autohdmi.switch

import android.content.Context
import android.content.Intent
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.util.AppLog

/**
 * OEM-specific hooks. Only entries that were actually observed on hardware are
 * listed as verified; everything else is user-supplied through the advanced
 * settings screen. We deliberately do not invent brand actions.
 */
data class OemProfile(
    val id: String,
    val title: String,
    val action: String,
    val packageName: String? = null,
    val portExtraKey: String? = null,
    val extras: Map<String, String> = emptyMap(),
    val note: String = "",
    /**
     * False when the OEM registers its receiver at runtime, in which case
     * PackageManager cannot resolve the action and the installed package alone
     * must be treated as evidence.
     */
    val staticResolutionRequired: Boolean = true
)

object OemProfiles {

    private const val JIO_ACTION = "com.rjil.jiostbsetting.HDMI_MODE"
    private const val JIO_LAUNCHER = "com.iwedia.ui.rjio.launcher.reliance"

    /**
     * Verified on a Jio/JHSD200 set-top box (Android 11) during development:
     * the OEM launcher registers a receiver for this broadcast. The extra keys
     * are not documented, so this entry is intentionally extra-free.
     */
    val KNOWN: List<OemProfile> = listOf(
        OemProfile(
            id = "jio_stb_hdmi_mode",
            title = "Jio set-top box (HDMI mode)",
            action = JIO_ACTION,
            packageName = JIO_LAUNCHER,
            note = "Broadcast observed on Jio JHSD200; the launcher registers the receiver at runtime. Payload keys undocumented.",
            staticResolutionRequired = false
        )
    )

    fun resolve(context: Context): OemProfile? =
        KNOWN.firstOrNull { reachable(context, it) }

    fun custom(context: Context): OemProfile? {
        val repo = SettingsRepository(context)
        val action = repo.customOemAction?.trim().orEmpty()
        if (action.isEmpty()) return null
        val extras = linkedMapOf<String, String>()
        repo.customOemExtras?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.contains('=') && !it.startsWith("#") }
            ?.forEach { line ->
                val key = line.substringBefore('=').trim()
                val value = line.substringAfter('=', "").trim()
                if (key.isNotEmpty()) extras[key] = value
            }
        return OemProfile(
            id = "custom",
            title = "Custom OEM broadcast",
            action = action,
            extras = extras,
            note = "User-defined"
        )
    }

    fun reachable(context: Context, profile: OemProfile): Boolean {
        val packageInstalled = profile.packageName?.let { isInstalled(context, it) } != false
        if (!packageInstalled) return false
        if (!profile.staticResolutionRequired) return true
        return resolves(context, profile.action)
    }

    fun resolves(context: Context, action: String): Boolean = runCatching {
        val intent = Intent(action)
        context.packageManager.queryBroadcastReceivers(intent, 0).isNotEmpty()
    }.onFailure { AppLog.w("Cannot resolve $action", it) }.getOrDefault(false)

    private fun isInstalled(context: Context, pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)
}
