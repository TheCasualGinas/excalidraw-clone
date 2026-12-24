package com.excalidraw.spenlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SPenLabTest {

    @Test
    fun parserDecodesBooleanIntAndStringPenInsertExtras() {
        assertEquals(PenSlotState.DETACHED, SPenBroadcastParser.parsePenInsertValue(false))
        assertEquals(PenSlotState.INSERTED, SPenBroadcastParser.parsePenInsertValue(true))
        assertEquals(PenSlotState.DETACHED, SPenBroadcastParser.parsePenInsertValue(0))
        assertEquals(PenSlotState.INSERTED, SPenBroadcastParser.parsePenInsertValue(1))
        assertEquals(PenSlotState.DETACHED, SPenBroadcastParser.parsePenInsertValue("false"))
        assertEquals(PenSlotState.INSERTED, SPenBroadcastParser.parsePenInsertValue("TRUE"))
        assertEquals(PenSlotState.DETACHED, SPenBroadcastParser.parsePenInsertValue("removed"))
        assertEquals(PenSlotState.UNKNOWN, SPenBroadcastParser.parsePenInsertValue(null))
    }

    @Test
    fun watchedActionsIncludeSamsungPenInsert() {
        assertTrue(SPenBroadcastParser.WATCHED_PEN_ACTIONS.contains("com.samsung.pen.INSERT"))
    }
}
