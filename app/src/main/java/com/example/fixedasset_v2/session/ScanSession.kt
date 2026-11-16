package com.example.fixedasset_v2.session

/**
 * Scan rules for one session (spec 6.2), free of Android and the RFID SDK.
 * Not thread-safe: feed it from a single thread.
 */
class ScanSession(
    val mode: Mode,
    tags: List<TagInfo>,
    lockedArea: AreaKey? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val tagsByEpc: Map<String, TagInfo> = tags.associateBy { normalizeEpc(it.codeRfid) }

    // machineKey(machineCode) -> status, in the order the API returned them
    private class AreaState(val addedAt: Long, val items: LinkedHashMap<String, ItemStatus>)

    private val areaStates = LinkedHashMap<AreaKey, AreaState>()
    private val misplacedByEpc = LinkedHashMap<String, MisplacedTag>()

    // Known EPCs read so far; replayed when their area is added later.
    private val seenEpcs = HashSet<String>()
    private val pendingAreas = LinkedHashSet<AreaKey>()
    private var closed = false

    var lockedArea: AreaKey? = lockedArea
        private set

    val areas: List<AreaStatus>
        get() = areaStates.map { (key, st) -> AreaStatus(key, st.items.values.toList(), st.addedAt) }

    val misplaced: List<MisplacedTag>
        get() = misplacedByEpc.values.toList()

    fun onEpc(raw: String): ScanEvent {
        if (closed) return ScanEvent.Ignored
        val epc = normalizeEpc(raw)
        val tag = tagsByEpc[epc] ?: return ScanEvent.Ignored
        return when (mode) {
            Mode.SINGLE -> onSingle(epc, tag)
            Mode.MULTI -> onMulti(epc, tag)
        }
    }

    private fun onMulti(epc: String, tag: TagInfo): ScanEvent {
        if (tag.area in areaStates) return mark(tag)
        seenEpcs.add(epc)
        return if (pendingAreas.add(tag.area)) ScanEvent.NeedArea(tag.area) else ScanEvent.Ignored
    }

    /** True while an area the session depends on has no machine list yet (Finish would hide missing machines). */
    fun awaitingAreas(): Boolean {
        if (pendingAreas.isNotEmpty()) return true
        val locked = lockedArea
        return mode == Mode.SINGLE && locked != null && locked !in areaStates
    }

    /** After Finish/Cancel: further reads and late area loads no longer change the session. */
    fun close() {
        closed = true
    }

    /** Areas that were requested by NeedArea but never added (e.g. the load failed). */
    fun retryNeedArea(): List<AreaKey> = pendingAreas.toList()

    private fun onSingle(epc: String, tag: TagInfo): ScanEvent {
        val locked = lockedArea
        if (locked == null) {
            lockedArea = tag.area
            seenEpcs.add(epc)
            pendingAreas.add(tag.area)
            return ScanEvent.NeedArea(tag.area)
        }
        if (tag.area != locked) {
            if (epc in misplacedByEpc) return ScanEvent.Ignored
            val m = MisplacedTag(tag.codeRfid, tag.machineCode, tag.area, clock())
            misplacedByEpc[epc] = m
            return ScanEvent.Misplaced(m)
        }
        seenEpcs.add(epc)
        return mark(tag)
    }

    /** Adds an area's machine list and applies EPCs already read for it. */
    fun addArea(area: AreaKey, machines: List<Machine>): ScanEvent {
        if (closed || area in areaStates) return ScanEvent.Ignored
        val items = LinkedHashMap<String, ItemStatus>()
        for (m in machines) {
            val state = if (m.codeRfid.isNullOrBlank()) ItemState.NO_TAG else ItemState.NOT_SCANNED
            items[machineKey(m.machineCode)] = ItemStatus(m, state, null)
        }
        areaStates[area] = AreaState(clock(), items)
        pendingAreas.remove(area)

        var result: ScanEvent = ScanEvent.Ignored
        for (epc in seenEpcs) {
            val tag = tagsByEpc.getValue(epc)
            if (tag.area == area && mark(tag) == ScanEvent.Completed) result = ScanEvent.Completed
        }
        return result
    }

    private fun mark(tag: TagInfo): ScanEvent {
        val st = areaStates[tag.area] ?: return ScanEvent.Ignored
        val key = machineKey(tag.machineCode)
        val item = st.items[key]
        // NO_TAG items stay missing: the area list is the snapshot the user is checking against.
        if (item == null || item.state != ItemState.NOT_SCANNED) return ScanEvent.Ignored
        st.items[key] = item.copy(state = ItemState.SCANNED, scannedAt = clock())
        if (mode == Mode.SINGLE && isComplete()) return ScanEvent.Completed
        return ScanEvent.Marked(tag.area, item.machine.machineCode)
    }

    fun isComplete(): Boolean = when (mode) {
        Mode.SINGLE -> areas.firstOrNull { it.area == lockedArea }?.isComplete == true
        Mode.MULTI -> areaStates.isNotEmpty() && areas.all { it.isComplete }
    }

    companion object {
        // SQL Server joins ignore case and trailing spaces; match the same way here.
        private fun machineKey(code: String) = code.trim().uppercase()

        /** Rebuilds a session saved on the device (spec: an open session survives restarts). */
        fun restore(
            mode: Mode,
            tags: List<TagInfo>,
            lockedArea: AreaKey?,
            areas: List<AreaStatus>,
            misplaced: List<MisplacedTag>,
            clock: () -> Long = System::currentTimeMillis,
        ): ScanSession {
            val s = ScanSession(mode, tags, lockedArea, clock)
            for (a in areas) {
                s.areaStates[a.area] = AreaState(a.addedAt, LinkedHashMap(a.items.associateBy { machineKey(it.machine.machineCode) }))
            }
            for (m in misplaced) s.misplacedByEpc[normalizeEpc(m.codeRfid)] = m
            return s
        }
    }
}
