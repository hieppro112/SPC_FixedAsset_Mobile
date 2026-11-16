package com.example.fixedasset_v2.session

import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.A
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.B
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.MACHINES_A
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.MACHINES_B
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.T1
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.T2
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.T3
import com.example.fixedasset_v2.session.ScanSessionSingleTest.Companion.TAGS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionMultiTest {

    private val clock = { 1000L }

    private fun state(s: ScanSession, area: AreaKey, code: String) =
        s.areas.first { it.area == area }.items.first { it.machine.machineCode == code }.state

    @Test
    fun newArea_needsLoad_thenMarks() {
        val s = ScanSession(Mode.MULTI, TAGS, clock = clock)

        assertEquals(ScanEvent.NeedArea(A), s.onEpc(T1))
        s.addArea(A, MACHINES_A)
        assertEquals(ItemState.SCANNED, state(s, A, "A-1039"))
        assertEquals(ScanEvent.Marked(A, "A-1288"), s.onEpc(T2))
    }

    @Test
    fun addArea_replaysEpcsSeenBeforeAreaLoaded() {
        val s = ScanSession(Mode.MULTI, TAGS, clock = clock)

        assertEquals(ScanEvent.NeedArea(A), s.onEpc(T1))
        assertEquals(ScanEvent.Ignored, s.onEpc(T2))
        s.addArea(A, MACHINES_A)

        assertEquals(ItemState.SCANNED, state(s, A, "A-1039"))
        assertEquals(ItemState.SCANNED, state(s, A, "A-1288"))
    }

    @Test
    fun twoAreas_keptInOrder_noMisplaced() {
        val s = ScanSession(Mode.MULTI, TAGS, clock = clock)

        assertEquals(ScanEvent.NeedArea(A), s.onEpc(T1))
        assertEquals(ScanEvent.NeedArea(B), s.onEpc(T3))
        s.addArea(A, MACHINES_A)
        s.addArea(B, MACHINES_B)

        assertEquals(listOf(A, B), s.areas.map { it.area })
        assertTrue(s.misplaced.isEmpty())
    }

    @Test
    fun pendingAreaListedForRetry() {
        val s = ScanSession(Mode.MULTI, TAGS, clock = clock)

        s.onEpc(T3)
        assertEquals(listOf(B), s.retryNeedArea())
        s.addArea(B, MACHINES_B)
        assertEquals(emptyList<AreaKey>(), s.retryNeedArea())
    }

    @Test
    fun isComplete_onlyWhenAllAreasComplete() {
        val s = ScanSession(Mode.MULTI, TAGS, clock = clock)

        s.onEpc(T1); s.onEpc(T2); s.onEpc(T3)
        s.addArea(A, MACHINES_A.take(2))   // A fully tagged and scanned
        s.addArea(B, MACHINES_B)           // B has an untagged machine
        assertTrue(s.areas.first { it.area == A }.isComplete)
        assertFalse(s.isComplete())
    }
}
