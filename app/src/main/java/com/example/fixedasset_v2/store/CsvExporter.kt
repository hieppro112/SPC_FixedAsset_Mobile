package com.example.fixedasset_v2.store

import com.example.fixedasset_v2.session.ItemState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One row per machine, plus one SAI_KHU_VUC row per misplaced tag. UTF-8 BOM so Excel shows Vietnamese. */
object CsvExporter {

    private const val HEADER =
        "SessionId,Mode,Factory,PositionAA,MachineCode,FAName,CodeRFID,TrangThai,ThoiGianQuet,SessionStart,SessionEnd"

    fun toCsv(records: List<SessionRecord>, zone: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }
        fun time(t: Long?) = t?.let { fmt.format(Date(it)) }.orEmpty()

        val sb = StringBuilder("﻿").append(HEADER).append("\r\n")
        fun row(vararg cells: String?) {
            cells.joinTo(sb, ",") { quote(it.orEmpty()) }
            sb.append("\r\n")
        }
        for (r in records) {
            val start = time(r.startedAt)
            val end = time(r.finishedAt)
            for (a in r.areas) for (i in a.items) {
                row(r.id.toString(), r.mode.name, a.area.factory, a.area.positionAA, i.machine.machineCode,
                    i.machine.faName, i.machine.codeRfid, label(i.state), time(i.scannedAt), start, end)
            }
            for (m in r.misplaced) {
                row(r.id.toString(), r.mode.name, m.area.factory, m.area.positionAA, m.machineCode,
                    "", m.codeRfid, "SAI_KHU_VUC", time(m.seenAt), start, end)
            }
        }
        return sb.toString()
    }

    private fun label(s: ItemState) = when (s) {
        ItemState.SCANNED -> "DA_QUET"
        ItemState.NOT_SCANNED -> "CHUA_QUET"
        ItemState.NO_TAG -> "CHUA_GAN_THE"
    }

    // RFC 4180
    private fun quote(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
}
