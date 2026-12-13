package dev.dedsec.autohdmi.ui

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import dev.dedsec.autohdmi.BuildConfig
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.databinding.ActivitySettingsBinding
import dev.dedsec.autohdmi.switch.Capabilities
import dev.dedsec.autohdmi.switch.CapabilityProbe
import dev.dedsec.autohdmi.update.UpdateScheduler
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var repo: SettingsRepository
    private lateinit var updates: UpdateController
    private var capabilities: Capabilities? = null
    private var syncing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        repo = SettingsRepository(this)
        updates = UpdateController(this, repo)
        updates.onStateChanged = { renderUpdateState() }
        if (repo.autoUpdateCheck) UpdateScheduler.schedule(this)

        bindToggles()
        bindDelay()

        binding.accessibilityRow.setOnClickListener {
            startActivity(android.content.Intent(this, AccessibilityGuideActivity::class.java))
        }
        binding.aboutRow.setOnClickListener { showAbout() }
        binding.updateRow.setOnClickListener { updates.check(manual = true) }

        renderUpdateState()
        updateAccessibilityStatus()
    }

    override fun onResume() {
        super.onResume()
        updateToggles()
        updateBootSummary()
        updateAccessibilityStatus()
        renderUpdateState()
        CapabilityProbe.invalidate()
        refreshDiagnostics()

        if (intent?.getBooleanExtra(EXTRA_CHECK_UPDATES, false) == true) {
            intent?.removeExtra(EXTRA_CHECK_UPDATES)
            updates.check(manual = true)
        } else {
            // Refresh quietly when the last check is more than a day old; the
            // row updates and the user can start the install from there.
            updates.autoCheck(prompt = false)
        }
    }

    private fun bindToggles() {
        listOf(
            binding.autoSwitchRow to binding.autoSwitchToggle,
            binding.launchRow to binding.launchToggle,
            binding.overlayRow to binding.overlayToggle,
            binding.retryRow to binding.retryToggle,
            binding.autoUpdateRow to binding.autoUpdateToggle
        ).forEach { (row, toggle) ->
            row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        }

        binding.autoSwitchToggle.setOnCheckedChangeListener { _, value ->
            repo.enabled = value
            updateBootSummary()
        }
        binding.launchToggle.setOnCheckedChangeListener { _, value -> repo.launchOnBoot = value }
        binding.overlayToggle.setOnCheckedChangeListener { _, value -> repo.keepOverlay = value }
        binding.retryToggle.setOnCheckedChangeListener { _, value -> repo.aggressiveRetry = value }
        binding.autoUpdateToggle.setOnCheckedChangeListener { _, value ->
            repo.autoUpdateCheck = value
            if (value) UpdateScheduler.schedule(this) else UpdateScheduler.cancel(this)
        }
    }

    private fun updateToggles() {
        binding.autoSwitchToggle.isChecked = repo.enabled
        binding.launchToggle.isChecked = repo.launchOnBoot
        binding.overlayToggle.isChecked = repo.keepOverlay
        binding.retryToggle.isChecked = repo.aggressiveRetry
        binding.autoUpdateToggle.isChecked = repo.autoUpdateCheck
    }

    private fun renderUpdateState() {
        binding.updateHint.text = updates.statusText()
        binding.updateAction.text = updates.actionText()
        binding.updateAction.setTextColor(
            ContextCompat.getColor(
                this,
                if (updates.state is UpdateController.State.Available) R.color.success
                else R.color.accent
            )
        )
    }

    private fun updateBootSummary() {
        binding.settingsSummary.text = getString(
            R.string.boot_status,
            getString(if (repo.enabled) R.string.toggle_on else R.string.toggle_off)
        )
    }

    // ------------------------------------------------------------------ delay

    private fun bindDelay() {
        binding.delaySeek.max = SettingsRepository.MAX_DELAY - SettingsRepository.MIN_DELAY
        // SeekBar derives its D-pad increment from max/20 (2 s here), which would
        // make odd delays unreachable. Force a 1 s step.
        binding.delaySeek.keyProgressIncrement = 1
        syncDelayUi(repo.delaySeconds)

        binding.delaySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncing) return
                val seconds = SettingsRepository.MIN_DELAY + progress
                repo.delaySeconds = seconds
                syncDelayUi(seconds)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    /** Writes the value to both the slider and the number field without feedback loops. */
    private fun syncDelayUi(seconds: Int) {
        syncing = true
        binding.delaySeek.progress = seconds - SettingsRepository.MIN_DELAY
        val text = seconds.toString()
        if (binding.delayInput.text.toString() != text) {
            binding.delayInput.text = text
        }
        binding.delaySeek.contentDescription = getString(
            R.string.delay_accessibility,
            seconds
        )
        syncing = false
    }

    // --------------------------------------------------------------- diagnostics

    private fun refreshDiagnostics() {
        lifecycleScope.launch {
            val caps = CapabilityProbe.probe(this@SettingsActivity, force = true)
            capabilities = caps
            binding.diagnosticsText.text = diagnostics(caps)
            updateAccessibilityStatus()
        }
    }

    private fun diagnostics(caps: Capabilities?): String {
        if (caps == null) return getString(R.string.status_unknown)
        return buildString {
            appendLine(getString(R.string.status_inputs, caps.hdmiInputs.size))
            appendLine(getString(R.string.status_routes, caps.liveRoutes.size))
            caps.oemProfile?.let { appendLine(getString(R.string.status_oem, it.title)) }
            appendLine(getString(R.string.status_root, yesNo(caps.hasRoot)))
            appendLine(getString(R.string.status_accessibility, yesNo(caps.accessibilityEnabled)))
            appendLine(getString(R.string.status_cec, yesNo(caps.cecAvailable)))
            if (!caps.isTelevision) appendLine(getString(R.string.status_not_a_panel))
            val log = repo.recentLog()
            appendLine()
            appendLine(getString(R.string.log_title))
            if (log.isEmpty()) {
                append(getString(R.string.log_empty))
            } else {
                append(log.joinToString("\n"))
            }
        }.trim()
    }

    private fun yesNo(value: Boolean): String =
        getString(if (value) R.string.yes else R.string.no)

    private fun updateAccessibilityStatus() {
        val enabled = CapabilityProbe.isAccessibilityEnabled(this)
        binding.accessibilityStatus.text = getString(
            if (enabled) R.string.accessibility_status_enabled else R.string.accessibility_status_disabled
        )
        binding.accessibilityStatus.setTextColor(
            ContextCompat.getColor(this, if (enabled) R.color.success else R.color.text_secondary)
        )
    }

    // ------------------------------------------------------------------- about

    private fun showAbout() {
        val message = buildString {
            appendLine(
                getString(
                    R.string.about_version,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE
                )
            )
            appendLine(getString(R.string.about_package, packageName))
            appendLine(
                getString(
                    R.string.about_device,
                    Build.MANUFACTURER,
                    Build.MODEL,
                    Build.VERSION.SDK_INT
                )
            )
            appendLine()
            append(diagnostics(capabilities))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.about)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> Toast.makeText(this, R.string.about_footer, Toast.LENGTH_LONG).show() }
            .show()
    }

    companion object {
        const val EXTRA_CHECK_UPDATES = "extra_check_updates"
    }
}
