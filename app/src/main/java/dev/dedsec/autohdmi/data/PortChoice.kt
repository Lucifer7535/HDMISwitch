package dev.dedsec.autohdmi.data

/** A selectable HDMI port as discovered on this device. */
data class PortChoice(
    val port: HdmiPort,
    val label: String,
    val inputId: String
) {
    val subtitle: String get() = inputId.substringAfterLast('.').ifBlank { inputId }
}
