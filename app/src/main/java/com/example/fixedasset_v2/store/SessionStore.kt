package com.example.fixedasset_v2.store

import androidx.room.withTransaction
import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.AreaStatus
import com.example.fixedasset_v2.session.ItemState
import com.example.fixedasset_v2.session.ItemStatus
import com.example.fixedasset_v2.session.Machine
import com.example.fixedasset_v2.session.MisplacedTag
import com.example.fixedasset_v2.session.Mode
import com.example.fixedasset_v2.session.ScanSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SessionRecord(
    val id: Long,
    val mode: Mode,
    val lockedArea: AreaKey?,
    val startedAt: Long,
    val finishedAt: Long?,
    val status: SessionStatus,
    val areas: List<AreaStatus>,
    val misplaced: List<MisplacedTag>,
) {
    val total: Int get() = areas.sumOf { it.total }
    val found: Int get() = areas.sumOf { it.found }
}

/** Device-side storage of scan sessions (spec 6.3). Only one IN_PROGRESS session may exist. */
class SessionStore(
    private val db: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.sessionDao()

    suspend fun start(mode: Mode, lockedArea: AreaKey?): Long = db.withTransaction {
        check(dao.inProgress() == null) { "Đang có một phiên quét chưa kết thúc" }
        dao.insertSession(
            ScanSessionEntity(
                mode = mode.name, lockedFactory = lockedArea?.factory, lockedPositionAA = lockedArea?.positionAA,
                startedAt = clock(), finishedAt = null, status = SessionStatus.IN_PROGRESS.name,
            )
        )
    }

    suspend fun save(id: Long, session: ScanSession) = db.withTransaction {
        // The first tag can lock the area after start(), so keep the stored lock in sync.
        val locked = session.lockedArea
        if (locked != null) dao.updateLock(id, locked.factory, locked.positionAA)
        writeContents(id, session)
    }

    // Reads run Room off the main thread, but turning rows into objects (load) runs on the
    // caller's thread: keep that off the main thread too, history can hold thousands of rows.
    suspend fun inProgress(): SessionRecord? = withContext(Dispatchers.Default) { dao.inProgress()?.let { load(it) } }

    suspend fun finish(id: Long, session: ScanSession) = db.withTransaction {
        session.lockedArea?.let { dao.updateLock(id, it.factory, it.positionAA) }
        writeContents(id, session)
        val status = if (session.isComplete()) SessionStatus.COMPLETED else SessionStatus.INCOMPLETE
        dao.updateStatus(id, status.name, clock())
    }

    suspend fun cancel(id: Long) = dao.deleteSession(id)

    suspend fun history(): List<SessionRecord> = withContext(Dispatchers.Default) { dao.finished().map { load(it) } }

    suspend fun get(id: Long): SessionRecord? = withContext(Dispatchers.Default) { dao.session(id)?.let { load(it) } }

    private suspend fun writeContents(id: Long, s: ScanSession) {
        val areas = s.areas
        dao.replaceContents(
            id,
            areas.map { SessionAreaEntity(sessionId = id, factory = it.area.factory, positionAA = it.area.positionAA,
                total = it.total, found = it.found, addedAt = it.addedAt) },
            areas.flatMap { a ->
                a.items.map { i ->
                    SessionItemEntity(sessionId = id, factory = a.area.factory, positionAA = a.area.positionAA,
                        machineCode = i.machine.machineCode, faName = i.machine.faName, floor = i.machine.floor,
                        codeRfid = i.machine.codeRfid, state = i.state.name, scannedAt = i.scannedAt)
                }
            },
            s.misplaced.map { MisplacedTagEntity(sessionId = id, codeRfid = it.codeRfid, machineCode = it.machineCode,
                factory = it.area.factory, positionAA = it.area.positionAA, seenAt = it.seenAt) },
        )
    }

    private suspend fun load(e: ScanSessionEntity): SessionRecord {
        val items = dao.items(e.id).groupBy { AreaKey(it.factory, it.positionAA) }
        val areas = dao.areas(e.id).map { a ->
            val key = AreaKey(a.factory, a.positionAA)
            AreaStatus(key, items[key].orEmpty().map {
                ItemStatus(Machine(it.machineCode, it.faName, it.floor, it.codeRfid), ItemState.valueOf(it.state), it.scannedAt)
            }, a.addedAt)
        }
        val misplaced = dao.misplaced(e.id).map {
            MisplacedTag(it.codeRfid, it.machineCode, AreaKey(it.factory, it.positionAA), it.seenAt)
        }
        val locked = if (e.lockedFactory != null && e.lockedPositionAA != null) AreaKey(e.lockedFactory, e.lockedPositionAA) else null
        return SessionRecord(e.id, Mode.valueOf(e.mode), locked, e.startedAt, e.finishedAt,
            SessionStatus.valueOf(e.status), areas, misplaced)
    }
}
