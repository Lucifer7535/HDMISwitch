package dev.dedsec.autohdmi.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.HdmiPort
import dev.dedsec.autohdmi.data.PortChoice
import dev.dedsec.autohdmi.data.SettingsRepository
import dev.dedsec.autohdmi.databinding.ActivityMainBinding
import dev.dedsec.autohdmi.switch.Capabilities
import dev.dedsec.autohdmi.switch.CapabilityProbe
import dev.dedsec.autohdmi.switch.SupportLevel
import dev.dedsec.autohdmi.switch.SwitchEngine
import dev.dedsec.autohdmi.switch.SwitchOutcome
import dev.dedsec.autohdmi.switch.SwitchTarget
import dev.dedsec.autohdmi.switch.TargetResolver
import dev.dedsec.autohdmi.update.UpdateScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repo: SettingsRepository
    private lateinit var adapter: PortCardAdapter
    private lateinit var updates: UpdateController
    private val engine by lazy { SwitchEngine(this) }

    private var capabilities: Capabilities? = null
    private var choices: List<PortChoice> = emptyList()
    private var switching = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        repo = SettingsRepository(this)
        updates = UpdateController(this, repo)
        // Keep the daily background check registered; this is deliberately not
        // done in Application.onCreate, which also runs on the boot path.
        if (repo.autoUpdateCheck) UpdateScheduler.schedule(this)

        adapter = PortCardAdapter { choice -> selectPort(choice) }
        binding.portGrid.apply {
            layoutManager = GridLayoutManager(this@MainActivity, GRID_COLUMNS)
            adapter = this@MainActivity.adapter
            itemAnimator = null
            setHasFixedSize(true)
        }

        binding.menuButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.switchNowButton.setOnClickListener { runSwitch() }

        updateBootStatus()
        updateLastResult()
        showPorts(emptyList())
    }

    override fun onResume() {
        super.onResume()
        updateBootStatus()
        CapabilityProbe.invalidate()
        refresh()
        // Once a day, quietly ask GitHub whether a newer release exists and
        // offer it in a dialog when there is one.
        updates.autoCheck(prompt = true)
    }

    // ------------------------------------------------------------------ ports

    private fun refresh() {
        lifecycleScope.launch {
            val caps = CapabilityProbe.probe(this@MainActivity, force = true)
            capabilities = caps
            choices = caps.hdmiInputs.mapNotNull { input ->
                val number = input.portNumber ?: HdmiPort.numberFromLabel(input.label)
                val port = number?.let { HdmiPort.fromNumber(it) } ?: return@mapNotNull null
                PortChoice(port, input.label, input.id)
            }.distinctBy { it.port.number }.sortedBy { it.port.number }

            showPorts(choices)
            showWarning(caps)
        }
    }

    private fun showPorts(ports: List<PortChoice>) {
        val hasPorts = ports.isNotEmpty()
        binding.portGrid.visibility = if (hasPorts) View.VISIBLE else View.GONE
        binding.emptyState.visibility = if (hasPorts) View.GONE else View.VISIBLE
        binding.emptyTitle.visibility = if (hasPorts) View.GONE else View.VISIBLE
        binding.switchNowButton.visibility = if (hasPorts) View.VISIBLE else View.GONE

        if (hasPorts) {
            adapter.submit(ports, repo.inputId, repo.portNumber)
            val selectedIndex = ports.indexOfFirst { choice ->
                if (repo.inputId != null) choice.inputId == repo.inputId
                else choice.port.number == repo.portNumber
            }
            binding.portGrid.post {
                val index = if (selectedIndex >= 0) selectedIndex else 0
                binding.portGrid.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
            }
        }
    }

    private fun showWarning(caps: Capabilities) {
        val level = caps.supportLevel(SwitchTarget(repo.targetPort, repo.inputId, repo.inputLabel))
        if (level == SupportLevel.SUPPORTED) {
            binding.capabilityWarning.visibility = View.GONE
            return
        }
        binding.capabilityWarning.visibility = View.VISIBLE
        binding.capabilityWarning.setTextColor(
            ContextCompat.getColor(
                this,
                if (level == SupportLevel.FALLBACK) R.color.warning else R.color.error
            )
        )
        binding.capabilityWarning.text = getString(
            if (level == SupportLevel.FALLBACK) R.string.warning_fallback else R.string.warning_unsupported
        )
    }

    private fun selectPort(choice: PortChoice) {
        repo.portNumber = choice.port.number
        repo.inputId = choice.inputId
        repo.inputLabel = choice.label
        adapter.submit(choices, repo.inputId, repo.portNumber)
        binding.lastResult.text = ""
        capabilities?.let { showWarning(it) }
    }

    // ----------------------------------------------------------------- switch

    private fun runSwitch() {
        if (switching) return
        switching = true
        binding.switchNowButton.isEnabled = false
        binding.lastResult.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        binding.lastResult.text = getString(R.string.test_running)

        lifecycleScope.launch {
            val target = withContext(Dispatchers.IO) { TargetResolver.resolve(this@MainActivity, repo) }
            val outcome = engine.run(target, "manual")
            binding.lastResult.text = outcomeMessage(outcome)
            binding.lastResult.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    when (outcome) {
                        is SwitchOutcome.Success -> R.color.success
                        is SwitchOutcome.Failure -> R.color.error
                        is SwitchOutcome.Unsupported -> R.color.warning
                    }
                )
            )
            switching = false
            binding.switchNowButton.isEnabled = true
            CapabilityProbe.invalidate()
            refresh()
        }
    }

    private fun outcomeMessage(outcome: SwitchOutcome): String = when (outcome) {
        is SwitchOutcome.Success -> getString(R.string.test_success, outcome.strategy, outcome.detail)
        is SwitchOutcome.Failure -> getString(R.string.test_failure, outcome.strategy, outcome.reason)
        is SwitchOutcome.Unsupported -> getString(R.string.test_unsupported, outcome.reason)
    }

    // ------------------------------------------------------------------ labels

    private fun updateBootStatus() {
        binding.bootStatus.text = getString(
            R.string.boot_status,
            getString(if (repo.enabled) R.string.toggle_on else R.string.toggle_off)
        )
        binding.bootStatus.setTextColor(
            ContextCompat.getColor(this, if (repo.enabled) R.color.success else R.color.text_secondary)
        )
    }

    private fun updateLastResult() {
        val last = repo.lastOutcome() ?: return
        binding.lastResult.text = getString(R.string.last_result, last.detail)
        binding.lastResult.setTextColor(
            ContextCompat.getColor(this, if (last.success) R.color.success else R.color.error)
        )
    }

    private companion object {
        const val GRID_COLUMNS = 3
    }
}
