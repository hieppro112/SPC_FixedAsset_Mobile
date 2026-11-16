package com.example.fixedasset_v2.store

import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.AreaStatus
import com.example.fixedasset_v2.session.ItemState
import com.example.fixedasset_v2.session.ItemStatus
import com.example.fixedasset_v2.session.Machine
import com.example.fixedasset_v2.session.MisplacedTag
import com.example.fixedasset_v2.session.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class CsvExporterTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val a = AreaKey("Factory 2", "A1-1")
    private val b = AreaKey("Factory 3", "A5")

    // 2026-11-16 01:00:00 UTC
    private val t0 = 1_794_790_800_000L

    private fun record() = SessionRecord(
        id = 7, mode = Mode.SINGLE, lockedArea = a, startedAt = t0, finishedAt = t0 + 60_000,
        status = SessionStatus.INCOMPLETE,
        areas = listOf(
            AreaStatus(a, listOf(
                ItemStatus(Machine("A-1039", "Swiss", "1F", "E200"), ItemState.SCANNED, t0 + 1_000),
                ItemStatus(Machine("A-1508", "Lathe, \"Tsugami\"", "1F", null), ItemState.NO_TAG, null),
            ), t0),
        ),
        misplaced = listOf(MisplacedTag("1234", "A-2001", b, t0 + 2_000)),
    )

    private fun lines() = CsvExporter.toCsv(listOf(record()), utc).removePrefix("﻿").split("\r\n")

    @Test
    fun startsWithBomAndHeader() {
        val csv = CsvExporter.toCsv(listOf(record()), utc)
        assertTrue(csv.startsWith("﻿"))
        assertEquals(
            "SessionId,Mode,Factory,PositionAA,MachineCode,FAName,CodeRFID,TrangThai,ThoiGianQuet,SessionStart,SessionEnd",
            lines()[0],
        )
    }

    @Test
    fun scannedRow_hasTimes() {
        assertEquals(
            "7,SINGLE,Factory 2,A1-1,A-1039,Swiss,E200,DA_QUET,2026-11-16 01:00:01,2026-11-16 01:00:00,2026-11-16 01:01:00",
            lines()[1],
        )
    }

    @Test
    fun noTagRow_quotesNameAndLeavesTagEmpty() {
        assertEquals(
            "7,SINGLE,Factory 2,A1-1,A-1508,\"Lathe, \"\"Tsugami\"\"\",,CHUA_GAN_THE,,2026-11-16 01:00:00,2026-11-16 01:01:00",
            lines()[2],
        )
    }

    @Test
    fun misplacedRow_usesRealArea() {
        assertEquals(
            "7,SINGLE,Factory 3,A5,A-2001,,1234,SAI_KHU_VUC,2026-11-16 01:00:02,2026-11-16 01:00:00,2026-11-16 01:01:00",
            lines()[3],
        )
    }
}
