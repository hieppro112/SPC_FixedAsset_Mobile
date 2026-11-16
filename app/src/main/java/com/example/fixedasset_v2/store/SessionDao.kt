package com.example.fixedasset_v2.store

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class SessionDao {

    @Insert
    abstract suspend fun insertSession(session: ScanSessionEntity): Long

    @Query("SELECT * FROM scan_session WHERE status = 'IN_PROGRESS' LIMIT 1")
    abstract suspend fun inProgress(): ScanSessionEntity?

    @Query("SELECT * FROM scan_session WHERE id = :id")
    abstract suspend fun session(id: Long): ScanSessionEntity?

    @Query("SELECT * FROM scan_session WHERE status <> 'IN_PROGRESS' ORDER BY finishedAt DESC, id DESC")
    abstract suspend fun finished(): List<ScanSessionEntity>

    @Query("SELECT * FROM session_area WHERE sessionId = :id ORDER BY rowId")
    abstract suspend fun areas(id: Long): List<SessionAreaEntity>

    @Query("SELECT * FROM session_item WHERE sessionId = :id ORDER BY rowId")
    abstract suspend fun items(id: Long): List<SessionItemEntity>

    @Query("SELECT * FROM misplaced_tag WHERE sessionId = :id ORDER BY rowId")
    abstract suspend fun misplaced(id: Long): List<MisplacedTagEntity>

    @Query("UPDATE scan_session SET status = :status, finishedAt = :finishedAt WHERE id = :id")
    abstract suspend fun updateStatus(id: Long, status: String, finishedAt: Long?)

    @Query("UPDATE scan_session SET lockedFactory = :factory, lockedPositionAA = :positionAA WHERE id = :id")
    abstract suspend fun updateLock(id: Long, factory: String, positionAA: String)

    @Query("DELETE FROM scan_session WHERE id = :id")
    abstract suspend fun deleteSession(id: Long)

    @Query("DELETE FROM session_area WHERE sessionId = :id")
    protected abstract suspend fun deleteAreas(id: Long)

    @Query("DELETE FROM session_item WHERE sessionId = :id")
    protected abstract suspend fun deleteItems(id: Long)

    @Query("DELETE FROM misplaced_tag WHERE sessionId = :id")
    protected abstract suspend fun deleteMisplaced(id: Long)

    @Insert
    protected abstract suspend fun insertAreas(rows: List<SessionAreaEntity>)

    @Insert
    protected abstract suspend fun insertItems(rows: List<SessionItemEntity>)

    @Insert
    protected abstract suspend fun insertMisplaced(rows: List<MisplacedTagEntity>)

    /** Replaces everything recorded for a session in one transaction. */
    @Transaction
    open suspend fun replaceContents(
        id: Long,
        areas: List<SessionAreaEntity>,
        items: List<SessionItemEntity>,
        misplaced: List<MisplacedTagEntity>,
    ) {
        deleteAreas(id)
        deleteItems(id)
        deleteMisplaced(id)
        insertAreas(areas)
        insertItems(items)
        insertMisplaced(misplaced)
    }
}
