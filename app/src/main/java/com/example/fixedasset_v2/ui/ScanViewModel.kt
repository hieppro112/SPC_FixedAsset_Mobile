package com.example.fixedasset_v2.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fixedasset_v2.R
import com.example.fixedasset_v2.data.ApiClient
import com.example.fixedasset_v2.data.Settings
import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.AreaStatus
import com.example.fixedasset_v2.session.Mode
import com.example.fixedasset_v2.session.ScanEvent
import com.example.fixedasset_v2.session.ScanSession
import com.example.fixedasset_v2.store.AppDatabase
import com.example.fixedasset_v2.store.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Owns the ScanSession. Every access to the session happens on [engineExecutor] so the
 * SDK callback thread, network loads and saves never touch it concurrently.
 */
class ScanViewModel(app: Application) : AndroidViewModel(app) {

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val mode: Mode = Mode.SINGLE,
        val lockedArea: AreaKey? = null,
        val areas: List<AreaStatus> = emptyList(),
        val banner: String? = null,
        val info: String? = null,
        /** An area's machine list is still loading; finishing now would hide its missing machines. */
        val awaiting: Boolean = false,
        /** Finish/Cancel was confirmed and is being written; the screen closes when it is done. */
        val closing: Closing? = null,
        /** Floor-plan pictures of the areas that have one. */
        val layouts: Map<AreaKey, AreaLayout> = emptyMap(),
        /** MULTI: the area of the latest scanned tag, whose picture is shown. */
        val focusArea: AreaKey? = null,
    ) {
        val ready: Boolean get() = !loading && error == null && closing == null
        val missing: Int get() = areas.sumOf { it.total - it.found }
    }

    enum class Closing { SAVING, CANCELLING }

    sealed interface Effect {
        data object Beep : Effect
        data class Done(val sessionId: Long, val completed: Boolean) : Effect
        data object Cancelled : Effect
    }

    private val settings = Settings(app)
    private val store = SessionStore(AppDatabase.get(app))

    private val engineExecutor = Executors.newSingleThreadExecutor()
    private val engine = engineExecutor.asCoroutineDispatcher()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    // Confined to the engine thread.
    private var session: ScanSession? = null
    private var sessionId = 0L
    private var closed = false
    private var uiDirty = false
    private var saveDirty = false
    private var lastSave = 0L
    private val loadingAreas = HashSet<AreaKey>()
    private var focusArea: AreaKey? = null
    private val layouts = HashMap<AreaKey, AreaLayout>()
    private val loadingLayouts = HashSet<AreaKey>()
    private val noLayout = HashSet<AreaKey>()
    private val layoutRetryAt = HashMap<AreaKey, Long>()

    private var openArgs: Triple<Mode, AreaKey?, Boolean>? = null
    private var opening = false

    /** Starts a new session, or resumes the IN_PROGRESS one when [resume] is true. */
    fun open(mode: Mode, area: AreaKey?, resume: Boolean) {
        if (openArgs != null) return
        openArgs = Triple(mode, area, resume)
        load()
    }

    fun retry() {
        if (session == null) load()
    }

    private fun load() {
        val (mode, area, resume) = openArgs ?: return
        if (opening) return
        opening = true
        _state.update { it.copy(loading = true, error = null, mode = mode, lockedArea = area) }
        viewModelScope.launch {
            try {
                // Off the main thread: indexing every tag and restoring a saved session is real work
                // on the C72, and doing it on the main thread froze the loading spinner.
                val (id, s) = withContext(Dispatchers.Default) {
                    val api = ApiClient(settings.apiBaseUrl)
                    val tags = withContext(Dispatchers.IO) { api.tags() }
                    // An open session always wins: Android may recreate this screen from its original
                    // "new session" intent after killing the process, and that must resume, not fail.
                    val open = store.inProgress()
                    if (open != null) {
                        open.id to ScanSession.restore(open.mode, tags, open.lockedArea, open.areas, open.misplaced)
                    } else if (resume) {
                        error("Không còn phiên đang dở")
                    } else {
                        // Load the picked area before creating the session, so a network error leaves nothing behind.
                        val machines = area?.let { withContext(Dispatchers.IO) { api.machines(it) } }
                        val id = store.start(mode, area)
                        id to ScanSession(mode, tags, area).also { s -> if (area != null) s.addArea(area, machines!!) }
                    }
                }
                withContext(engine) {
                    session = s
                    sessionId = id
                    uiDirty = true
                    saveDirty = true
                    _state.update {
                        it.copy(loading = false, mode = s.mode, lockedArea = s.lockedArea, areas = s.areas, awaiting = s.awaitingAreas())
                    }
                    loadPending()
                }
                startLoops()
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }
            } finally {
                opening = false
            }
        }
    }

    /** Called on the SDK thread for every read. */
    fun onEpc(raw: String) {
        engineExecutor.execute {
            val s = session ?: return@execute
            if (!closed) handle(s.onEpc(raw))
        }
    }

    private fun handle(e: ScanEvent) {
        when (e) {
            ScanEvent.Ignored -> return
            is ScanEvent.Marked -> focusArea = e.area
            is ScanEvent.Misplaced -> {
                val m = e.tag
                val text = getApplication<Application>().getString(
                    R.string.misplaced_banner, m.machineCode, m.area.factory, m.area.positionAA)
                _state.update { it.copy(banner = text) }
                _effects.trySend(Effect.Beep)
            }
            is ScanEvent.NeedArea -> loadArea(e.area)
            ScanEvent.Completed -> complete()
        }
        uiDirty = true
        saveDirty = true
    }

    // Engine thread. Pending areas plus a locked area whose list never loaded (e.g. after a restart),
    // and pictures that are missing or failed earlier.
    private fun loadPending() {
        val s = session ?: return
        s.retryNeedArea().forEach { loadArea(it) }
        val locked = s.lockedArea
        if (s.mode == Mode.SINGLE && locked != null && s.areas.none { it.area == locked }) loadArea(locked)
        s.areas.forEach { loadLayout(it.area) }
    }

    // Engine thread.
    private fun loadArea(area: AreaKey) {
        loadLayout(area) // in parallel with the machine list
        if (!loadingAreas.add(area)) return
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { ApiClient(settings.apiBaseUrl).machines(area) } }
            withContext(engine) {
                loadingAreas.remove(area)
                val s = session ?: return@withContext
                if (closed) return@withContext
                result.onSuccess {
                    _state.update { st -> st.copy(info = null) }
                    if (focusArea == null) focusArea = area
                    handle(s.addArea(area, it))
                    uiDirty = true
                    saveDirty = true
                }.onFailure {
                    val text = getApplication<Application>().getString(
                        R.string.area_load_failed, "${area.factory} · ${area.positionAA}")
                    _state.update { st -> st.copy(info = text) }
                }
            }
        }
    }

    /**
     * Engine thread. The picture is optional: on failure the list still works, and the picture is
     * tried again later (backing off, so a dead locator server isn't hammered every 5 s).
     */
    private fun loadLayout(area: AreaKey) {
        if (closed || area in layouts || area in noLayout || area in loadingLayouts) return
        if (System.currentTimeMillis() < (layoutRetryAt[area] ?: 0L)) return
        loadingLayouts.add(area)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val api = ApiClient(settings.apiBaseUrl)
                    api.layout(area)?.let { info ->
                        val bytes = api.layoutImage(area)
                        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                            ?: throw IllegalStateException("Ảnh khu vực không đọc được")
                        AreaLayout(info, image)
                    }
                }
            }
            withContext(engine) {
                loadingLayouts.remove(area)
                result.onSuccess { layout ->
                    if (layout == null) {
                        noLayout.add(area)
                    } else {
                        layouts[area] = layout
                        layoutRetryAt.remove(area)
                        _state.update { it.copy(layouts = layouts.toMap()) }
                    }
                }.onFailure {
                    layoutRetryAt[area] = System.currentTimeMillis() + LAYOUT_RETRY_MS
                }
            }
        }
    }

    private fun startLoops() {
        viewModelScope.launch(engine) {
            var sinceRetry = 0L
            while (isActive && !closed) {
                delay(REFRESH_MS)
                val s = session ?: continue
                if (uiDirty) {
                    uiDirty = false
                    _state.update {
                        it.copy(lockedArea = s.lockedArea, areas = s.areas, awaiting = s.awaitingAreas(), focusArea = focusArea)
                    }
                }
                val now = System.currentTimeMillis()
                if (saveDirty && now - lastSave >= SAVE_MS) saveNow()
                sinceRetry += REFRESH_MS
                if (sinceRetry >= RETRY_MS) {
                    sinceRetry = 0
                    loadPending()
                }
            }
        }
    }

    // Engine thread. The snapshot is an independent copy, so it can be written from another thread.
    private fun snapshot(s: ScanSession) = ScanSession.restore(s.mode, emptyList(), s.lockedArea, s.areas, s.misplaced)

    private fun saveNow() {
        val s = session ?: return
        if (closed) return
        saveDirty = false
        lastSave = System.currentTimeMillis()
        val snap = snapshot(s)
        val id = sessionId
        appScope.launch { writeLock.withLock { store.save(id, snap) } }
    }

    /** Persists right away, e.g. when the screen goes to the background. */
    fun flush() {
        engineExecutor.execute { if (saveDirty) saveNow() }
    }

    // Engine thread.
    private fun complete() {
        val s = session ?: return
        if (closed) return
        closed = true
        s.close()
        val snap = snapshot(s)
        val id = sessionId
        _state.update { it.copy(lockedArea = s.lockedArea, areas = s.areas, closing = Closing.SAVING) }
        appScope.launch {
            writeLock.withLock { store.finish(id, snap) }
            _effects.trySend(Effect.Done(id, completed = true))
        }
    }

    fun finishSession() {
        engineExecutor.execute {
            val s = session ?: return@execute
            if (closed) return@execute
            closed = true
            s.close()
            val snap = snapshot(s)
            val id = sessionId
            _state.update { it.copy(closing = Closing.SAVING) }
            appScope.launch {
                writeLock.withLock { store.finish(id, snap) }
                _effects.trySend(Effect.Done(id, snap.isComplete()))
            }
        }
    }

    fun cancelSession() {
        engineExecutor.execute {
            val s = session ?: return@execute
            if (closed) return@execute
            closed = true
            s.close()
            val id = sessionId
            _state.update { it.copy(closing = Closing.CANCELLING) }
            appScope.launch {
                writeLock.withLock { store.cancel(id) }
                _effects.trySend(Effect.Cancelled)
            }
        }
    }

    fun dismissBanner() = _state.update { it.copy(banner = null) }

    override fun onCleared() {
        flush()
        engineExecutor.shutdown()
    }

    private companion object {
        const val REFRESH_MS = 200L
        const val SAVE_MS = 1000L
        const val RETRY_MS = 5000L
        const val LAYOUT_RETRY_MS = 30_000L

        // Saves must outlive the screen (back button, process going to background).
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // Keeps writes in launch order so an older save can never land after finish/cancel.
        val writeLock = Mutex()
    }
}
