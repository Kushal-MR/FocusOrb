package com.kushal.focusorb.ui

import com.kushal.focusorb.sync.db.Cursor
import com.kushal.focusorb.sync.settings.serverAddress
import org.junit.Assert.*
import org.junit.Test

class SyncSectionTest {
    @Test fun settingTheFirstAddressRequiresASecurePhonesScreenLock() {
        assertTrue(needsServerConfirmation(true, "", "https://home.example"))
        assertTrue(needsServerConfirmation(true, "https://home.example", "https://other.example"))
        assertFalse(needsServerConfirmation(true, "https://home.example", " https://home. example/ "))
        assertFalse(needsServerConfirmation(false, "", "https://home.example"))
    }

    @Test fun aSavedDebugAddressIsCalledOutInRelease() {
        val saved = serverAddress("http://localhost:8090", debug = true).toString()
        assertEquals("Check your server address", summary(refusedAddress = runCatching {
            serverAddress(saved, debug = false)
        }.isFailure))
    }

    @Test fun anEmptyOutboxIsOnlyUpToDateWhenCollectionIsHealthy() {
        assertEquals("Check Health Connect", summary(health = "Background Health Connect access required"))
        assertEquals("Check Health Connect", summary(health = "Collection interrupted. Retrying from the saved position."))
        assertEquals("Checking sync", summary(pending = null))
        assertEquals("Waiting for your server", summary(pending = 1))
        assertEquals("Up to date", summary(health = ""))
    }

    @Test fun firstCollectionNeedsASuccessfulIncrementalReadForEachType() {
        val sleep = Cursor("sleep", "token", "incremental", "", "", "", "observed")
        val heart = sleep.copy(type = "heart_rate")
        val resting = sleep.copy(type = "resting_heart_rate")
        val types = setOf(sleep.type, heart.type, resting.type)
        for (cursors in listOf(emptyList(), listOf(sleep, heart), listOf(sleep, heart, resting.copy(phase = "backfill")),
            listOf(sleep, heart, resting.copy(phase = "recovery")), listOf(sleep, heart, resting.copy(lastSuccess = null)))) {
            assertEquals("Collecting health data", summary(complete = firstCollectionComplete(types, cursors)))
        }
        assertEquals("Up to date", summary(complete = firstCollectionComplete(types, listOf(sleep, heart, resting))))
    }

    private fun summary(refusedAddress: Boolean = false, health: String? = null, complete: Boolean = true,
        pending: Int? = 0) =
        syncSummary(true, refusedAddress, false, false, health, complete, pending)
}
