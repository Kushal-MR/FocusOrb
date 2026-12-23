package com.kushal.focusorb.demo

import com.kushal.focusorb.insights.HeartRatePoint
import com.kushal.focusorb.insights.SleepRepository
import com.kushal.focusorb.sync.work.SyncApplication
import java.time.Duration
import java.time.Instant
import kotlin.math.exp
import kotlin.random.Random

/** Gives the made-up sessions a made-up heart rate: it settles over the first minutes, one reading every two. */
class DemoApplication : SyncApplication() {
    override fun onCreate() {
        super.onCreate()
        SleepRepository.sampleHeartRate = { start, end ->
            val random = Random(start.epochSecond)
            val minutes = Duration.between(start, end).toMinutes()
            (0 until minutes step 2).map { minute ->
                HeartRatePoint(start.plusSeconds(minute * 60), 66 + 17 * exp(-minute / (minutes * 0.22)) + random.nextInt(-3, 4))
            }
        }
    }
}
