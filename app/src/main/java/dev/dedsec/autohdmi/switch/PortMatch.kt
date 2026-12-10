package dev.dedsec.autohdmi.switch

import dev.dedsec.autohdmi.data.HdmiPort

internal object PortMatch {

    fun inputMatches(port: HdmiPort, input: HdmiInputRef, target: SwitchTarget): Boolean {
        if (target.inputId != null && input.id == target.inputId) return true
        if (input.portNumber != null && input.portNumber == port.number) return true
        return HdmiPort.numberFromLabel(input.label) == port.number
    }

    fun routeMatches(port: HdmiPort, routeId: String, routeName: String, target: SwitchTarget): Boolean {
        if (target.inputId != null && (routeId == target.inputId || routeId.contains(target.inputId))) return true
        if (HdmiPort.numberFromLabel(routeName) == port.number) return true
        if (HdmiPort.numberFromLabel(routeId) == port.number) return true
        return false
    }
}
