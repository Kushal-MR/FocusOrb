package com.kushal.focusorb.insights

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kushal.focusorb.sync.health.RationaleActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class HealthConnectInsightsTest {
    @Test fun readsFourteenDaysFromThePhone() {
        // Keep a real activity resumed so the test exercises the foreground permission path.
        ActivityScenario.launch(RationaleActivity::class.java).use {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val repository = SleepRepository(context)
            runBlocking {
                val today = LocalDate.now()
                val days = available(repository.nights(14, today))
                assertEquals(List(14) { today.minusDays(13L - it) }, days.map { it.date })
                for (day in days) {
                    val night = day.night
                    Log.i(
                        "InsightsCheck",
                        "date=${day.date} start=${night?.start} end=${night?.end} " +
                            "asleepMinutes=${night?.asleepMinutes} inBedMinutes=${night?.inBedMinutes} " +
                            "sessionCount=${night?.sessionCount} napMinutes=${day.naps.sumOf { it.asleepMinutes }}"
                    )
                }
                val latestNights = days.mapNotNull { it.night }.takeLast(3)
                for (night in latestNights) {
                    val hr = available(repository.heartRate(night))
                    Log.i(
                        "InsightsCheck",
                        "date=${night.date} hrCount=${hr.count} hrMin=${hr.minBpm} " +
                            "hrAvg=${hr.averageBpm} hrSegments=${hr.segments.size}"
                    )
                }
            }
        }
    }

    private fun <T> available(result: SleepResult<T>): T = when (result) {
        is SleepResult.Available -> result.value
        is SleepResult.PermissionMissing -> {
            assumeTrue("Missing Health Connect permissions: ${result.permissions}", false)
            error("Assumption should have skipped the test")
        }
        SleepResult.Unavailable -> throw AssertionError("Health Connect is unavailable on this phone")
        is SleepResult.Failed -> throw AssertionError("Health Connect read failed", result.cause)
    }
}
