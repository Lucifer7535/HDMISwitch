package dev.dedsec.autohdmi.data

/**
 * HDMI inputs the user can target.
 *
 * Keycodes 243..246 are `KEYCODE_TV_INPUT_HDMI_1..4`. Inputs above 4 are only
 * addressable through TvInputManager / MediaRouter / an OEM hook.
 */
enum class HdmiPort(val number: Int, val keyCode: Int?) {
    HDMI1(1, 243),
    HDMI2(2, 244),
    HDMI3(3, 245),
    HDMI4(4, 246),
    HDMI5(5, null),
    HDMI6(6, null),
    HDMI7(7, null),
    HDMI8(8, null);

    val label: String get() = "HDMI $number"

    companion object {
        fun fromNumber(number: Int): HdmiPort? = entries.firstOrNull { it.number == number }

        /** Extracts a port number from strings such as "HDMI 2", "HDMI2", "hdmi-3". */
        fun numberFromLabel(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            return Regex("(?i)hdmi[ _-]*0*(\\d+)").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }
}
