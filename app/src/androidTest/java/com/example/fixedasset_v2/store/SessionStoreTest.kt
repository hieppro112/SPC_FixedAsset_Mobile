package com.example.fixedasset_v2.store

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.Machine
import com.example.fixedasset_v2.session.Mode
import com.example.fixedasset_v2.session.ScanEvent
import com.example.fixedasset_v2.session.ScanSession
import com.example.fixedasset_v2.session.TagInfo
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionStoreTest {

    private val a = AreaKey("Factory 2", "A1-1")
    private val b = AreaKey("Factory 3", "A1-1")
    private val tags = listOf(
        TagInfo("E200001D350B12181240C5C9", "A-1039", a),
        TagInfo("123456781234567812345678", "A-2001", b),
    )
    private val machinesA = listOf(
        Machine("A-1039", "CNC Swiss Type", "1F", "E200001D350B12181240C5C9"),
        Machine("A-1508", "CNC Auto Lathe", "1F", null),
    )

    private lateinit var db: AppDatabase
    private lateinit var store: SessionStore

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        store = SessionStore(db)
    }

    @After
    fun tearDown() = db.close()

    private fun scanned(): ScanSession = ScanSession(Mode.SINGLE, tags, lockedArea = a).apply {
        addArea(a, machinesA)
        onEpc("E200001D350B12181240C5C9")
        onEpc("123456781234567812345678")
    }

    @Test
    fun saveAndLoadInProgress_roundTrips() = runBlocking {
        val s = scanned()
        val id = store.start(Mode.SINGLE, a)
        store.save(id, s)

        val r = store.inProgress()!!
        assertEquals(id, r.id)
        assertEquals(a, r.lockedArea)
        assertEquals(s.areas, r.areas)
        assertEquals(s.misplaced, r.misplaced)

        val restored = ScanSession.restore(r.mode, tags, r.lockedArea, r.areas, r.misplaced)
        assertEquals(ScanEvent.Ignored, restored.onEpc("E200001D350B12181240C5C9"))
    }

    @Test
    fun start_rejectsSecondOpenSession() = runBlocking {
        store.start(Mode.MULTI, null)
        val failed = runCatching { store.start(Mode.SINGLE, a) }.isFailure
        assertTrue(failed)
    }

    @Test
    fun cancel_removesEverything() = runBlocking {
        val id = store.start(Mode.SINGLE, a)
        store.save(id, scanned())
        store.cancel(id)

        assertNull(store.inProgress())
        assertTrue(store.history().isEmpty())
        assertNull(store.get(id))
    }

    @Test
    fun finish_setsStatus() = runBlocking {
        val id = store.start(Mode.SINGLE, a)
        store.finish(id, scanned())

        val r = store.get(id)!!
        assertEquals(SessionStatus.INCOMPLETE, r.status)
        assertTrue(r.finishedAt != null)
        assertEquals(listOf(id), store.history().map { it.id })
        assertNull(store.inProgress())
    }
}
