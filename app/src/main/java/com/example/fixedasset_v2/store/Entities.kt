package com.example.fixedasset_v2.store

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SessionStatus { IN_PROGRESS, COMPLETED, INCOMPLETE }

// Enums are stored by name. Child rows keep insertion order through rowId.

@Entity(tableName = "scan_session")
data class ScanSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mode: String,
    val lockedFactory: String?,
    val lockedPositionAA: String?,
    val startedAt: Long,
    val finishedAt: Long?,
    val status: String,
)

@Entity(
    tableName = "session_area",
    foreignKeys = [ForeignKey(entity = ScanSessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class SessionAreaEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: Long,
    val factory: String,
    val positionAA: String,
    val total: Int,
    val found: Int,
    val addedAt: Long,
)

@Entity(
    tableName = "session_item",
    foreignKeys = [ForeignKey(entity = ScanSessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class SessionItemEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: Long,
    val factory: String,
    val positionAA: String,
    val machineCode: String,
    val faName: String,
    val floor: String?,
    val codeRfid: String?,
    val state: String,
    val scannedAt: Long?,
)

@Entity(
    tableName = "misplaced_tag",
    foreignKeys = [ForeignKey(entity = ScanSessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class MisplacedTagEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: Long,
    val codeRfid: String,
    val machineCode: String,
    val factory: String,
    val positionAA: String,
    val seenAt: Long,
)
