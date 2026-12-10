package dev.dedsec.autohdmi.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import dev.dedsec.autohdmi.R
import dev.dedsec.autohdmi.data.HdmiPort
import dev.dedsec.autohdmi.util.AppLog

/**
 * Fallback for panels that expose no switching API: when the user opens the TV's
 * own input picker, this service finds the node labelled like the chosen HDMI
 * input and clicks it.
 *
 * This is deliberately narrow: it does nothing until [requestGuidedSwitch] is
 * called, and it only clicks a node whose text matches the requested port.
 */
class HdmiAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AppLog.d("Accessibility service connected")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val port = pendingPort ?: return
        val type = event?.eventType ?: return
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        val root = rootInActiveWindow ?: return
        val node = findMatchingNode(root, port, 0) ?: return
        val clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (clicked) {
            pendingPort = null
            Toast.makeText(
                this,
                getString(R.string.toast_guided_clicked, port.label),
                Toast.LENGTH_SHORT
            ).show()
            AppLog.d("Guided switch clicked ${port.label}")
        }
    }

    private fun findMatchingNode(node: AccessibilityNodeInfo, port: HdmiPort, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        if (node.packageName?.toString() != packageName) {
            if (matches(node, port)) return node
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findMatchingNode(child, port, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun matches(node: AccessibilityNodeInfo, port: HdmiPort): Boolean {
        val pattern = Regex("(?i)(^|[^a-z])hdmi[ _-]*0?${port.number}([^0-9]|$)")
        val texts = sequenceOf(node.text, node.contentDescription)
            .mapNotNull { it?.toString() }
            .filter { it.isNotBlank() }
        return texts.any { pattern.containsMatchIn(it) }
    }

    companion object {
        private const val MAX_DEPTH = 30

        @Volatile
        private var instance: HdmiAccessibilityService? = null

        val isRunning: Boolean get() = instance != null

        @Volatile
        var pendingPort: HdmiPort? = null
            private set

        fun requestGuidedSwitch(port: HdmiPort) {
            pendingPort = port
        }

        fun cancelGuidedSwitch() {
            pendingPort = null
        }
    }
}
