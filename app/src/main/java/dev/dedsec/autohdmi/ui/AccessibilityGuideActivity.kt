package dev.dedsec.autohdmi.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.databinding.ActivityGuideBinding
import dev.dedsec.autohdmi.service.HdmiAccessibilityService
import dev.dedsec.autohdmi.switch.CapabilityProbe
import dev.dedsec.autohdmi.util.AppLog

class AccessibilityGuideActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGuideBinding
    private lateinit var repo: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGuideBinding.inflate(layoutInflater)
        setContentView(binding.root)
        repo = SettingsRepository(this)

        binding.guidedStatus.text = statusText()

        binding.openSettingsButton.setOnClickListener { openAccessibilitySettings() }

        binding.guidedSwitchButton.setOnClickListener {
            val enabled = CapabilityProbe.isAccessibilityEnabled(this)
            if (!enabled) {
                binding.guidedStatus.text = getString(R.string.toast_service_disabled)
                Toast.makeText(this, R.string.toast_service_disabled, Toast.LENGTH_LONG).show()
                openAccessibilitySettings()
                return@setOnClickListener
            }
            HdmiAccessibilityService.requestGuidedSwitch(repo.targetPort)
            binding.guidedStatus.text = getString(R.string.toast_guided_waiting, repo.targetPort.label)
        }
    }

    override fun onResume() {
        super.onResume()
        binding.guidedStatus.text = statusText()
    }

    private fun statusText(): String = when {
        !CapabilityProbe.isAccessibilityEnabled(this) -> getString(R.string.toast_service_disabled)
        HdmiAccessibilityService.pendingPort != null -> getString(R.string.guided_status_running)
        else -> getString(R.string.guided_status_idle, repo.targetPort.label)
    }

    /**
     * Android TV exposes `android.settings.ACCESSIBILITY_SETTINGS`, but on many
     * panels the only handler is Google's `frameworkpackagestubs` stub, which
     * immediately answers "no app can handle this setting". Prefer a real
     * settings activity. When only the TV settings home exists, explain that the
     * screen may be missing (common on Xiaomi/PatchWall models) and offer the
     * ADB route before opening it.
     */
    private fun openAccessibilitySettings() {
        val target = resolveAccessibilityIntent()
        when {
            target == null -> showMissingSettingsDialog(null)
            target.second -> showMissingSettingsDialog(target.first)
            else -> launchSettings(target.first)
        }
    }

    private fun launchSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (t: ActivityNotFoundException) {
            AppLog.w("No activity for accessibility settings", t)
            showMissingSettingsDialog(null)
        } catch (t: Throwable) {
            AppLog.w("Could not open accessibility settings", t)
            showMissingSettingsDialog(null)
        }
    }

    private fun resolveAccessibilityIntent(): Pair<Intent, Boolean>? {
        val generic = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        val resolvedPackage = packageManager.resolveActivity(generic, 0)?.activityInfo?.packageName
        if (resolvedPackage != null && resolvedPackage !in STUB_PACKAGES) {
            return generic to false
        }

        for (component in ACCESSIBILITY_COMPONENTS) {
            val explicit = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).setComponent(component)
            if (packageManager.resolveActivity(explicit, 0) != null) {
                return explicit to false
            }
        }

        val settingsHome = Intent(Settings.ACTION_SETTINGS)
        if (packageManager.resolveActivity(settingsHome, 0) != null) {
            return settingsHome to true
        }
        return null
    }

    private fun showMissingSettingsDialog(settingsHome: Intent?) {
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.accessibility_settings_missing_title)
            .setMessage(R.string.accessibility_settings_missing_body)
        if (settingsHome != null) {
            builder.setPositiveButton(R.string.open_tv_settings) { _, _ -> launchSettings(settingsHome) }
            builder.setNegativeButton(android.R.string.cancel, null)
        } else {
            builder.setPositiveButton(android.R.string.ok, null)
        }
        builder.show()
    }

    private companion object {
        /**
         * Android TV ships Google stubs that answer common intents with a
         * "no app can handle this" screen instead of real settings.
         */
        val STUB_PACKAGES = setOf("com.google.android.tv.frameworkpackagestubs")

        val ACCESSIBILITY_COMPONENTS = listOf(
            // AOSP TV settings (usually Settings > Device Preferences > Accessibility).
            ComponentName(
                "com.android.tv.settings",
                "com.android.tv.settings.accessibility.AccessibilityActivity"
            ),
            // Phone/tablet AOSP settings.
            ComponentName(
                "com.android.settings",
                "com.android.settings.Settings\$AccessibilitySettingsActivity"
            ),
            ComponentName(
                "com.android.settings",
                "com.android.settings.accessibility.AccessibilitySettings"
            )
        )
    }
}
