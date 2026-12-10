package com.example.nll_sensortotext

import com.example.nll_sensortotext.logging.LatestDataStore
import com.example.nll_sensortotext.logging.WifiScanSession
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.model.WifiReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiScanSessionTest {
    private val a = WifiReading("Lab", "WiFi5", 36, 5_180, "00:00:00:00:00:0a", -60, 1_000_000)
    private val b = a.copy(bssid = "00:00:00:00:00:02", rssi = -70)

    @Test
    fun onlyNewObservationsReachCsvEvenWhenRssiStaysTheSame() {
        val session = WifiScanSession(startedAtUs = a.observedAtUs)
        val store = LatestDataStore()
        val config = LoggingConfig(wifiEnabled = true)
        fun deliver(vararg readings: WifiReading) {
            store.updateWifiSnapshot(session.freshResults(true) { readings.toList() })
        }

        // Ignore a pre-session entry even for a previously unseen BSSID.
        deliver(a, b.copy(observedAtUs = a.observedAtUs - 1))
        val first = store.snapshot(10L, config)
        assertEquals(-60, first[a.columnName])
        assertFalse(b.columnName in first)

        // Changing only the RSSI does not make a cached observation new.
        deliver(a.copy(bssid = a.bssid.uppercase(), rssi = -55), b)
        // A second successful batch can arrive before the next CSV tick.
        deliver(a.copy(observedAtUs = a.observedAtUs + 1), b.copy(observedAtUs = b.observedAtUs - 1))
        val second = store.snapshot(15L, config)
        assertEquals(mapOf(b.columnName to -70), second.filterKeys { it.startsWith("WIFI_") })
        val third = store.snapshot(20L, config)
        assertEquals(-60, third[a.columnName])
        assertFalse(b.columnName in third)

        deliver(a, b)
        assertFalse(store.snapshot(25L, config).keys.any { it.startsWith("WIFI_") })
    }

    @Test
    fun unsuccessfulBroadcastNeverReadsCachedResultsOrConsumesFreshObservations() {
        val session = WifiScanSession(startedAtUs = a.observedAtUs)
        assertTrue(session.freshResults(false) { error("Cached results were requested") }.isEmpty())
        assertEquals(listOf(a), session.freshResults(true) { listOf(a) })
    }

    @Test
    fun oneBatchKeepsTheNewestObservationForEachBssid() {
        val session = WifiScanSession(startedAtUs = a.observedAtUs)
        val newer = a.copy(observedAtUs = a.observedAtUs + 1, rssi = -65)
        assertEquals(listOf(newer, b), session.freshResults(true) { listOf(a, b, newer, a) })
    }

    @Test
    fun broadcastsDuringBackoffKeepTheSameFiveSecondRetry() {
        val session = WifiScanSession(startedAtUs = 0)
        assertEquals(2_000L, session.nextRequestAtMs(1_000L, succeeded = true))
        assertEquals(7_000L, session.nextRequestAtMs(2_000L, succeeded = false))
        assertEquals(7_000L, session.nextRequestAtMs(2_015L, succeeded = false))
        assertEquals(7_000L, session.nextRequestAtMs(2_050L, succeeded = true))
        assertEquals(8_500L, session.nextRequestAtMs(7_500L, succeeded = true))
    }
}
