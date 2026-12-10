package dev.dedsec.autohdmi.switch

import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.service.HdmiAccessibilityService
import dev.dedsec.autohdmi.util.ProcessUtil

/**
 * Key event injection requires the signature-level INJECT_EVENTS permission, so
 * the only publicly reachable route is `su -c input keyevent <code>` on rooted or
 * kiosk devices. Availability is cached briefly because probing spawns a shell.
 */
class RootKeyInjector {

    @Volatile private var cachedAvailability: Boolean? = null
    @Volatile private var cachedAt = 0L

    fun isRootAvailable(): Boolean {
        val now = System.currentTimeMillis()
        val cached = cachedAvailability
        if (cached != null && now - cachedAt < CACHE_TTL_MS) return cached
        val available = probe()
        cachedAvailability = available
        cachedAt = now
        return available
    }

    fun sendKey(keyCode: Int): Boolean {
        val result = ProcessUtil.exec(arrayOf("su", "-c", "input keyevent $keyCode"), 3_000)
        return result != null && result.exitCode == 0
    }

    fun invalidate() {
        cachedAvailability = null
        cachedAt = 0L
    }

    private fun probe(): Boolean {
        if (!ProcessUtil.which("su")) return false
        val result = ProcessUtil.exec(arrayOf("su", "-c", "id"), 2_000) ?: return false
        return result.exitCode == 0 && result.output.contains("uid=0")
    }

    companion object {
        private const val CACHE_TTL_MS = 60_000L
        private val INSTANCE = RootKeyInjector()
        fun shared(): RootKeyInjector = INSTANCE

        /** Public helper used by the guide screen to explain why injection is unavailable. */
        fun accessibilityFallbackHint(): String = if (HdmiAccessibilityService.isRunning) {
            "Accessibility service is running"
        } else {
            "Accessibility service is not enabled"
        }
    }
}
