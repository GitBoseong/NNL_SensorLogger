package com.example.nll_sensortotext

import com.example.nll_sensortotext.logging.SourceReadinessTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceReadinessTrackerTest {
    @Test
    fun waitsForEverySensorAndGnss() {
        val tracker = SourceReadinessTracker(setOf(1, 2), gnssRequired = true)

        assertFalse(tracker.snapshot().allReady)
        assertFalse(tracker.markSensorReady(1)!!.allReady)
        assertFalse(tracker.markGnssReady()!!.allReady)
        assertTrue(tracker.markSensorReady(2)!!.allReady)
    }

    @Test
    fun ignoresDuplicateAndUnrequestedSources() {
        val tracker = SourceReadinessTracker(setOf(1), gnssRequired = false)

        assertNull(tracker.markSensorReady(99))
        assertTrue(tracker.markSensorReady(1)!!.allReady)
        assertNull(tracker.markSensorReady(1))
        assertNull(tracker.markGnssReady())
    }

    @Test
    fun emptyRequirementsAreImmediatelyReady() {
        assertTrue(SourceReadinessTracker(emptySet(), gnssRequired = false).snapshot().allReady)
    }
}
