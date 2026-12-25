package com.excalidraw.spenlab

import android.content.Intent

enum class PenSlotState {
    UNKNOWN,
    INSERTED,
    DETACHED
}

data class ParsedPenEvent(
    val action: String,
    val slotState: PenSlotState,
    val extrasDump: String
)

/**
 * Pure-Kotlin parser for Samsung & generic Android stylus detach/attach broadcasts.
 * Handles boolean, int (0/1), and string ("true"/"false") extra encodings defensively.
 */
object SPenBroadcastParser {

    val WATCHED_PEN_ACTIONS: List<String> = listOf(
        "com.samsung.pen.INSERT",
        "com.samsung.android.pen.INSERT",
        "com.sec.android.intent.action.PEN_INSERT",
        "android.intent.action.PEN_INSERT"
    )

    fun parsePenInsertValue(raw: Any?): PenSlotState = when (raw) {
        is Boolean -> if (raw) PenSlotState.INSERTED else PenSlotState.DETACHED
        is Number -> if (raw.toInt() != 0) PenSlotState.INSERTED else PenSlotState.DETACHED
        is String -> when (raw.trim().lowercase()) {
            "true", "1", "inserted", "in" -> PenSlotState.INSERTED
            "false", "0", "detached", "removed", "out" -> PenSlotState.DETACHED
            else -> PenSlotState.UNKNOWN
        }
        else -> PenSlotState.UNKNOWN
    }

    fun parseIntent(intent: Intent): ParsedPenEvent {
        val action = intent.action.orEmpty()
        val extras = intent.extras
        if (extras == null || extras.isEmpty) {
            return ParsedPenEvent(action, PenSlotState.UNKNOWN, "(không có extras)")
        }

        val keys = extras.keySet().sorted()
        val dumpParts = ArrayList<String>(keys.size)
        var detected = PenSlotState.UNKNOWN

        for (key in keys) {
            @Suppress("DEPRECATION")
            val value = extras.get(key)
            val typeName = value?.javaClass?.simpleName ?: "null"
            dumpParts.add("$key=$value ($typeName)")

            if (detected == PenSlotState.UNKNOWN &&
                (key.equals("penInsert", ignoreCase = true) ||
                    key.equals("pen_insert", ignoreCase = true) ||
                    key.equals("inserted", ignoreCase = true))
            ) {
                detected = parsePenInsertValue(value)
            }
        }

        return ParsedPenEvent(
            action = action,
            slotState = detected,
            extrasDump = dumpParts.joinToString(", ")
        )
    }
}
