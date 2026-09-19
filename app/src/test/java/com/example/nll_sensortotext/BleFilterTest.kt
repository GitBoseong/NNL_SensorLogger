package com.example.nll_sensortotext

import com.example.nll_sensortotext.logging.acceptsBleDeviceName
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleFilterTest {
    @Test
    fun tjFilterMatchesReferenceBranchPrefixRule() {
        assertTrue(acceptsBleDeviceName("TJ-001", tjOnly = true))
        assertTrue(acceptsBleDeviceName("TJBeacon", tjOnly = true))
        assertFalse(acceptsBleDeviceName("Beacon-TJ", tjOnly = true))
        assertFalse(acceptsBleDeviceName("tj-001", tjOnly = true))
        assertFalse(acceptsBleDeviceName("", tjOnly = true))
        assertTrue(acceptsBleDeviceName("Any Beacon", tjOnly = false))
    }
}
