package com.excalidraw.spenlab

data class EvdevSwitchEvent(
    val devicePath: String,
    val code: String,
    val value: String,
    val rawLine: String
)

/**
 * Pure-Kotlin parser for `getevent -l` EV_SW output (Samsung Note 10 / AOSP Linux input).
 */
object EvdevPenParser {

    private val WHITESPACE = Regex("\\s+")

    /**
     * Parses a single line of `getevent -l` output if it is an `EV_SW` event.
     * Supports both:
     *   `/dev/input/event5: EV_SW SW_PEN_INSERTED UP`
     *   `EV_SW SW_PEN_INSERTED 00000000`
     *   `/dev/input/event5: EV_SW SW 001a 00000001`
     */
    fun parseSwitchLine(line: String, defaultDevicePath: String = ""): EvdevSwitchEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !trimmed.contains("EV_SW")) return null

        val parts = trimmed.split(WHITESPACE)
        var idx = 0
        var devPath = defaultDevicePath
        if (parts.isNotEmpty() && parts[0].startsWith("/dev/")) {
            devPath = parts[0].removeSuffix(":")
            idx = 1
        }
        if (parts.size < idx + 3) return null

        val type = parts[idx].removeSuffix(":")
        if (type != "EV_SW") return null

        var code = parts[idx + 1]
        var value = parts[idx + 2]
        if (code == "SW" && parts.size >= idx + 4) {
            code = parts[idx + 2]
            value = parts[idx + 3]
        }
        return EvdevSwitchEvent(
            devicePath = devPath,
            code = code,
            value = value,
            rawLine = trimmed
        )
    }

    /**
     * Interprets an EV_SW code + value into [PenSlotState].
     * On standard Linux/Samsung `SW_PEN_INSERTED` (0x13) and `001a`:
     *   - 0 / 00000000 / UP   -> DETACHED (or inverted if [invertPolarity] is true)
     *   - 1 / 00000001 / DOWN -> INSERTED (or inverted if [invertPolarity] is true)
     */
    fun interpretPenSwitch(
        code: String,
        value: String,
        invertPolarity: Boolean = false
    ): PenSlotState {
        val normalizedCode = code.trim().uppercase()
        val isPenCode = normalizedCode.contains("PEN") ||
            normalizedCode.contains("STYLUS") ||
            normalizedCode == "0013" ||
            normalizedCode == "SW_0013" ||
            normalizedCode == "001A" ||
            normalizedCode == "SW_001A" ||
            normalizedCode == "0015" ||
            normalizedCode == "SW_0015"
        if (!isPenCode) return PenSlotState.UNKNOWN

        val v = value.trim().uppercase()
        val rawAsserted = when (v) {
            "DOWN", "1", "00000001", "TRUE" -> true
            "UP", "0", "00000000", "FALSE" -> false
            else -> return PenSlotState.UNKNOWN
        }
        val isInserted = if (invertPolarity) !rawAsserted else rawAsserted
        return if (isInserted) PenSlotState.INSERTED else PenSlotState.DETACHED
    }
}
