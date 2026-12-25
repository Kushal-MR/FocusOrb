package com.kushal.focusorb.presentation

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class EarnedStarsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = Instant.parse("2027-01-10T10:00:00Z")
    private fun at(time: String) = Instant.parse(time).toEpochMilli()

    @Test fun starsFromBeforeThisVersionAreAllKept() {
        val old = StarStorage.read("SMALL,EPIC,MEDIUM", null)
        assertEquals(listOf(StarSize.SMALL, StarSize.EPIC, StarSize.MEDIUM), old.map { it.size })
        assertEquals("SMALL,EPIC,MEDIUM", StarStorage.sizes(old))
        assertEquals(emptyList<EarnedStar>(), StarStorage.read(null, null))
        assertEquals(emptyList<EarnedStar>(), StarStorage.read("", ""))
    }

    @Test fun newStarsKeepTheirSessionBesideOldOnes() {
        val stars = listOf(EarnedStar(StarSize.LARGE), EarnedStar(StarSize.SMALL, 1_700_000_000_000, 2, 25), EarnedStar(StarSize.EPIC, 1_700_000_900_000, 0, 95))
        assertEquals(stars, StarStorage.read(StarStorage.sizes(stars), StarStorage.sessions(stars)))
        assertEquals(listOf(40, 25, 95), stars.map { it.minutes })
    }

    @Test fun aBrokenSecondListNeverCostsAStar() {
        for (broken in listOf("rubbish", "0:1", "9:5:0", ":::", "0:x:1", ",,", "0:1700000000000:0:60", "0:1700000000000:0:-5"))
            assertEquals(broken, listOf(EarnedStar(StarSize.SMALL), EarnedStar(StarSize.EPIC)), StarStorage.read("SMALL,EPIC", broken))
    }

    @Test fun oneSkyForEachMonthAndOldStarsFirst() {
        val stars = List(35) { EarnedStar(StarSize.SMALL) } + listOf(
            // Still December in London, but already January here.
            EarnedStar(StarSize.EPIC, at("2026-12-31T17:00:00Z"), 0), EarnedStar(StarSize.LARGE, at("2026-12-31T19:00:00Z"), 0))
        val skies = skies(stars, now, zone)
        assertEquals(listOf("Earlier", "Earlier", "December 2026", "January"), skies.map { it.title })
        assertEquals(listOf(30, 5, 1, 1), skies.map { it.stars.size })
        assertEquals(60, skies[2].minutes)
        // One more star changes nothing about the others.
        val more = skies(stars + EarnedStar(StarSize.SMALL, at("2027-01-09T09:00:00Z"), 1), now, zone)
        assertEquals(skies.take(3), more.take(3))
        assertEquals(skies[3].stars, more[3].stars.take(1))
    }

    @Test fun timeReadsNaturally() {
        assertEquals("20 min", hoursAndMinutes(20))
        assertEquals("2 h", hoursAndMinutes(120))
        assertEquals("3 h 20 min", hoursAndMinutes(200))
    }
}
