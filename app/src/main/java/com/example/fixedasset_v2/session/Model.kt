package com.example.fixedasset_v2.session

/** An area is the pair (Factory, PositionAA): PositionAA names repeat across factories. */
data class AreaKey(val factory: String, val positionAA: String)

data class TagInfo(val codeRfid: String, val machineCode: String, val area: AreaKey)

/** codeRfid is null when the machine has no tag yet. */
data class Machine(val machineCode: String, val faName: String, val floor: String?, val codeRfid: String?)

enum class Mode { SINGLE, MULTI }

/** NOT_SCANNED and NO_TAG both count as missing. */
enum class ItemState { SCANNED, NOT_SCANNED, NO_TAG }

data class ItemStatus(val machine: Machine, val state: ItemState, val scannedAt: Long?)

data class AreaStatus(val area: AreaKey, val items: List<ItemStatus>, val addedAt: Long) {
    val total: Int get() = items.size
    val found: Int get() = items.count { it.state == ItemState.SCANNED }
    val isComplete: Boolean get() = total > 0 && found == total
}

/** A tag of another area read during a single-area session; area is where the machine belongs. */
data class MisplacedTag(val codeRfid: String, val machineCode: String, val area: AreaKey, val seenAt: Long)

sealed interface ScanEvent {
    /** Unknown EPC, already handled, or waiting for its area to load. */
    data object Ignored : ScanEvent
    data class Marked(val area: AreaKey, val machineCode: String) : ScanEvent
    /** SINGLE only, first sighting of that tag in the session. */
    data class Misplaced(val tag: MisplacedTag) : ScanEvent
    /** The caller must load this area's machines and call addArea. */
    data class NeedArea(val area: AreaKey) : ScanEvent
    /** SINGLE only: every machine of the locked area is scanned. */
    data object Completed : ScanEvent
}

fun normalizeEpc(raw: String): String = raw.trim().uppercase()
