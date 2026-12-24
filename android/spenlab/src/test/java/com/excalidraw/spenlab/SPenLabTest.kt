package com.excalidraw.spenlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun evdevParserDecodesGeteventSwitchLinesAndPolarity() {
        val ev1 = EvdevPenParser.parseSwitchLine("/dev/input/event5: EV_SW SW_PEN_INSERTED UP")
        assertNotNull(ev1)
        assertEquals("/dev/input/event5", ev1!!.devicePath)
        assertEquals("SW_PEN_INSERTED", ev1.code)
        assertEquals("UP", ev1.value)
        assertEquals(PenSlotState.DETACHED, EvdevPenParser.interpretPenSwitch(ev1.code, ev1.value))
        assertEquals(PenSlotState.INSERTED, EvdevPenParser.interpretPenSwitch(ev1.code, ev1.value, invertPolarity = true))

        val ev2 = EvdevPenParser.parseSwitchLine("EV_SW SW 001a 00000001", "/dev/input/event7")
        assertNotNull(ev2)
        assertEquals("001a", ev2!!.code)
        assertEquals(PenSlotState.INSERTED, EvdevPenParser.interpretPenSwitch(ev2.code, ev2.value))

        assertNull(EvdevPenParser.parseSwitchLine("EV_SYN SYN_REPORT 00000000"))
    }
}
