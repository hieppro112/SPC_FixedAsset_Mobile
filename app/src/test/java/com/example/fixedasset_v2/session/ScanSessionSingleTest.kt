package com.example.fixedasset_v2.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionSingleTest {

    private val clock = { 1000L }

    @Test
    fun lockedArea_marksOwnTag() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A)

        assertEquals(ScanEvent.Marked(A, "A-1039"), s.onEpc(T1))
        assertEquals(1, s.areas[0].found)
        assertEquals(3, s.areas[0].total)
    }

    @Test
    fun epcIsNormalized() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A)

        assertEquals(ScanEvent.Marked(A, "A-1039"), s.onEpc("  " + T1.lowercase() + " "))
    }

    @Test
    fun repeatedEpc_marksOnce_andMisplacedOnce() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A)

        val marks = (1..100).map { s.onEpc(T1) }
        assertEquals(ScanEvent.Marked(A, "A-1039"), marks.first())
        assertTrue(marks.drop(1).all { it == ScanEvent.Ignored })
        assertEquals(1, s.areas[0].found)

        val foreign = (1..100).map { s.onEpc(T3) }
        val first = foreign.first() as ScanEvent.Misplaced
        assertEquals(B, first.tag.area)
        assertTrue(foreign.drop(1).all { it == ScanEvent.Ignored })
        assertEquals(1, s.misplaced.size)
    }

    @Test
    fun sameNameOtherFactory_isMisplaced() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A)

        val e = s.onEpc(T3)
        assertTrue(e is ScanEvent.Misplaced)
        assertEquals(0, s.areas[0].found)
    }

    @Test
    fun firstTagDecidesArea() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = null, clock = clock)

        assertEquals(ScanEvent.NeedArea(A), s.onEpc(T2))
        assertEquals(A, s.lockedArea)
        assertEquals(ScanEvent.Ignored, s.addArea(A, MACHINES_A))
        assertEquals(ItemState.SCANNED, s.areas[0].items.first { it.machine.machineCode == "A-1288" }.state)
    }

    @Test
    fun firstTagArea_listedForRetryUntilAdded() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = null, clock = clock)

        s.onEpc(T1)
        assertEquals(listOf(A), s.retryNeedArea())
        s.addArea(A, MACHINES_A)
        assertTrue(s.retryNeedArea().isEmpty())
    }

    @Test
    fun machineCodeCaseAndPadding_stillMarks() {
        val tags = listOf(TagInfo(T1, "a-1039   ", A))
        val s = ScanSession(Mode.SINGLE, tags, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A)

        assertEquals(ScanEvent.Marked(A, "A-1039"), s.onEpc(T1))
    }

    @Test
    fun lockedAreaNotLoaded_isAwaiting() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = null, clock = clock)
        s.onEpc(T1)
        assertTrue(s.awaitingAreas())
        s.addArea(A, MACHINES_A)
        assertFalse(s.awaitingAreas())

        // After a restart the pending set is gone, but the locked area is still missing.
        val r = ScanSession.restore(Mode.SINGLE, TAGS, A, emptyList(), emptyList(), clock)
        assertTrue(r.awaitingAreas())
    }

    @Test
    fun closed_ignoresReadsAndLateAreaLoads() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = null, clock = clock)
        s.onEpc(T1)            // locks A, load pending
        s.close()

        assertEquals(ScanEvent.Ignored, s.addArea(A, MACHINES_A.take(1)))
        assertTrue(s.areas.isEmpty())
        assertEquals(ScanEvent.Ignored, s.onEpc(T3))
        assertTrue(s.misplaced.isEmpty())
    }

    @Test
    fun unknownEpc_ignored() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = null, clock = clock)

        assertEquals(ScanEvent.Ignored, s.onEpc("FFFF"))
        assertTrue(s.areas.isEmpty())
        assertNull(s.lockedArea)
    }

    @Test
    fun areaWithoutTags_neverCompletes_finishIncomplete() {
        val untagged = MACHINES_A.map { it.copy(codeRfid = null) }
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, untagged)

        val events = listOf(s.onEpc(T1), s.onEpc(T2))
        assertFalse(events.any { it == ScanEvent.Completed })
        assertFalse(s.isComplete())
        assertTrue(s.areas[0].items.all { it.state == ItemState.NO_TAG })
    }

    @Test
    fun allTagged_completes() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A.take(2))

        assertEquals(ScanEvent.Marked(A, "A-1039"), s.onEpc(T1))
        assertEquals(ScanEvent.Completed, s.onEpc(T2))
        assertTrue(s.isComplete())
    }

    @Test
    fun restore_keepsMarksAndMisplaced() {
        val s = ScanSession(Mode.SINGLE, TAGS, lockedArea = A, clock = clock)
        s.addArea(A, MACHINES_A)
        s.onEpc(T1)
        s.onEpc(T3)

        val r = ScanSession.restore(Mode.SINGLE, TAGS, s.lockedArea, s.areas, s.misplaced, clock)

        assertEquals(ScanEvent.Ignored, r.onEpc(T1))
        assertEquals(ScanEvent.Ignored, r.onEpc(T3))
        assertEquals(1, r.areas[0].found)
        assertEquals(1, r.misplaced.size)
    }

    companion object {
        val A = AreaKey("Factory 2", "A1-1")
        val B = AreaKey("Factory 3", "A1-1")
        const val T1 = "E200001D350B12181240C5C9"
        const val T2 = "E200001D350B02241240C5CC"
        const val T3 = "123456781234567812345678"
        val TAGS = listOf(
            TagInfo(T1, "A-1039", A),
            TagInfo(T2, "A-1288", A),
            TagInfo(T3, "A-2001", B),
        )
        val MACHINES_A = listOf(
            Machine("A-1039", "CNC Swiss Type", "1F", T1),
            Machine("A-1288", "CNC Auto Lathe", "1F", T2),
            Machine("A-1508", "CNC Auto Lathe (Tsugami)", "1F", null),
        )
        val MACHINES_B = listOf(
            Machine("A-2001", "Press", "1F", T3),
            Machine("A-2002", "Press 2", "1F", null),
        )
    }
}
