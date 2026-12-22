package com.kushal.focusorb.insights

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.core.sessionUuid
import com.kushal.focusorb.sync.db.Session
import com.kushal.focusorb.sync.db.SyncDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FocusRangeTest {
    @Test fun rangeIncludesTheStartExcludesTheEndAndEmitsOnCompletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, SyncDatabase::class.java).build()
        try {
            val dao = database.dao()
            runBlocking {
                val atStart = session(100)
                val inside = session(199)
                withContext(Dispatchers.IO) {
                    listOf(inside, session(200), atStart, session(99)).forEach { dao.save(it) }
                }

                val firstEmission = CompletableDeferred<Unit>()
                val updates = async {
                    dao.sessionsInRange(100, 200).onEach { firstEmission.complete(Unit) }.take(2).toList()
                }
                withTimeout(5_000) { firstEmission.await() }

                val completed = atStart.copy(endedAt = 210, outcome = Outcome.COMPLETED.name)
                withContext(Dispatchers.IO) { dao.save(completed) }
                assertEquals(
                    listOf(listOf(atStart, inside), listOf(completed, inside)),
                    withTimeout(5_000) { updates.await() }
                )
            }
        } finally {
            database.close()
        }
    }

    private fun session(start: Long): Session = Session(sessionUuid(start), start, 0, 20)
}
