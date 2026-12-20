package com.kushal.focusorb.sync.db

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kushal.focusorb.SessionHistoryStore
import com.kushal.focusorb.sync.core.*
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OutboxTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: SyncDatabase
    private lateinit var box: Outbox
    private val item = Wire.delete("heart_rate", "hr-9", Instant.EPOCH)

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, SyncDatabase::class.java).build()
        box = Outbox(db, context.noBackupFilesDir)
    }
    @After fun teardown() { db.close() }

    @Test fun replayAfterReopening() {
        // Closing an in-memory database destroys it. Only this restart test needs a real file.
        val name = "restart-" + UUID.randomUUID()
        fun open() = Room.databaseBuilder(context, SyncDatabase::class.java, name).build()
        fun <T> reopened(block: (SyncDatabase) -> T): T {
            val database = open()
            return try { block(database) } finally { database.close() }
        }
        try {
            val frozen = reopened {
                val first = Outbox(it, context.noBackupFilesDir)
                first.enqueue(item, "health")
                requireNotNull(first.next())
            }
            reopened {
                val restarted = Outbox(it, context.noBackupFilesDir)
                val replay = requireNotNull(restarted.next())
                assertEquals(frozen.id, replay.id)
                assertArrayEquals(frozen.body, replay.body)
                restarted.accept(replay)
                assertEquals(0, restarted.dao.count())
                assertNull(restarted.next())
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun acknowledgementDeletesOnlyItsLane() {
        box.enqueue(item, "health")
        val event = Wire.focus(10, 20, 0, 25, Outcome.COMPLETED, 0, org.json.JSONObject())
        box.enqueue(event, "event")
        val first = requireNotNull(box.next())
        box.accept(first)
        assertEquals(1, box.dao.count())
        val second = requireNotNull(box.next())
        val body = org.json.JSONObject(String(requireNotNull(second.body), Charsets.UTF_8))
        assertEquals("focus_session", body.getJSONArray("items").getJSONObject(0).getString("type"))
        box.accept(second)
        assertEquals(0, box.dao.count())
        assertNotNull(box.dao.status("uploaded"))
    }

    @Test fun parkedBatchSurvivesUntilExplicitRetry() {
        box.enqueue(item, "health")
        val frozen = requireNotNull(box.next())
        box.dao.park(frozen.id, "HTTP 409")
        assertNull(box.next())
        assertEquals(1, box.dao.count())
        box.dao.retry(frozen.id)
        assertArrayEquals(frozen.body, requireNotNull(box.next()).body)
    }

    @Test fun repeatedCloseOnlyEnqueuesOnce() {
        val row = Session(sessionUuid(10), 10, 0, 25)
        box.dao.save(row)
        for (end in listOf(20L, 30L)) box.transaction {
            SessionHistoryStore.close(box, requireNotNull(box.dao.session(10)), Outcome.COMPLETED, end)
        }
        assertEquals(20L, box.dao.session(10)?.endedAt)
        assertEquals(1, box.dao.count())
    }

    @Test fun cursorFailureRollsBackWholePage() {
        val initial = Cursor("sleep", "before", "incremental", "0", "0", "0", null)
        box.checkpoint(initial, emptyList())
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_checkpoint BEFORE UPDATE ON hc_cursor
            BEGIN SELECT RAISE(ABORT,'simulated failure'); END""")
        val next = initial.copy(token = "after")
        assertTrue(runCatching { box.checkpoint(next, listOf(item, item)) }.isFailure)
        assertEquals(initial, box.dao.cursor("sleep"))
        assertEquals(0, box.dao.count())
        sql.execSQL("DROP TRIGGER fail_checkpoint")
        box.checkpoint(next, listOf(item, item))
        assertEquals(next, box.dao.cursor("sleep"))
        assertEquals(2, box.dao.count())
    }
}
