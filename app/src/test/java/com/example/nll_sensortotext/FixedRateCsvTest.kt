package com.example.nll_sensortotext

import com.example.nll_sensortotext.logging.FixedRateTimeGrid
import com.example.nll_sensortotext.logging.LatestDataStore
import com.example.nll_sensortotext.model.BleReading
import com.example.nll_sensortotext.model.GnssReading
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.model.WifiReading
import com.example.nll_sensortotext.storage.CsvSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class FixedRateCsvTest {
    @Test
    fun fiftyHertzGridHasExactTwentyMillisecondIntervals() {
        val grid = FixedRateTimeGrid(1_789_816_059_280L, LoggingConfig().samplingRateHz)
        val timestamps = (0L until 3_000L).map(grid::timestampMs)
        assertTrue(timestamps.zipWithNext().all { (a, b) -> b - a == 20L })
        assertEquals(1_789_816_059_280L + 59_980L, timestamps.last())
    }

    @Test
    fun twoHundredHertzIsTheFastestCsvRate() {
        for (rateHz in listOf(200, 201, 400)) {
            val grid = FixedRateTimeGrid(1_000L, rateHz)
            assertEquals(1_005L, grid.timestampMs(1))
            assertEquals(2_000L, grid.timestampMs(200))
        }
    }

    @Test
    fun generatedCsvHasExpectedTenAndSixtySecondRowCounts() {
        val schema = CsvSchema(LoggingConfig())
        val grid = FixedRateTimeGrid(1_000L, 50)
        val output = Files.createTempFile("nnl-fixed-grid", ".csv")
        Files.newBufferedWriter(output).use { writer ->
            writer.appendLine(schema.columns.joinToString(","))
            repeat(3_000) { index ->
                writer.appendLine(schema.row(mapOf("absolute_timestamp_ms" to grid.timestampMs(index.toLong()))))
            }
        }
        val lines = Files.readAllLines(output)
        assertEquals(3_001, lines.size)
        assertEquals(500, lines.drop(1).count { line ->
            line.substringBefore(',').toLong() < grid.startEpochMs + 10_000L
        })
        assertEquals(3_000, lines.size - 1)
        Files.deleteIfExists(output)
    }

    @Test
    fun radioColumnsAreDiscoveredFromScanResults() {
        val base = CsvSchema(LoggingConfig())
        assertEquals(
            listOf(
                "absolute_timestamp_ms",
                "acc_x", "acc_y", "acc_z",
                "gyro_x", "gyro_y", "gyro_z",
                "mag_x", "mag_y", "mag_z",
                "grv_w", "grv_x", "grv_y", "grv_z",
                "pressure", "latitude", "longitude", "altitude"
            ),
            base.columns
        )
        assertFalse(base.columns.any { it.startsWith("BLE_") })
        assertFalse(base.columns.any { it.startsWith("WIFI_") })

        val config = LoggingConfig(bleEnabled = true, wifiEnabled = true)
        val radio = CsvSchema(config)
        assertEquals(base.columns, radio.columns)

        val latest = LatestDataStore()
        val ble = BleReading("Beacon", "AA:BB:CC:DD:EE:FF", -61)
        val secondBle = BleReading("Tag", "11:22:33:44:55:66", -72)
        val wifi = WifiReading(
            ssid = "Hallym Univ",
            standard = "WiFi5",
            channel = 52,
            frequencyMhz = 5_260,
            bssid = "24:f2:7f:ff:5c:74",
            rssi = -87,
            observedAtUs = 900_000L
        )
        latest.updateBle(ble)
        latest.updateWifiSnapshot(listOf(wifi))
        val first = latest.snapshot(1_000L, config)
        assertEquals(-61, first["BLE_Beacon/AA:BB:CC:DD:EE:FF"])
        assertEquals(-87, first["WIFI_Hallym Univ/WiFi5/CH52/5260MHz/24:f2:7f:ff:5c:74"])

        latest.updateBle(secondBle)
        val second = latest.snapshot(1_020L, config)
        assertEquals(-72, second["BLE_Tag/11:22:33:44:55:66"])
        assertFalse(second.keys.any { it.startsWith("WIFI_") })
        assertFalse(latest.snapshot(1_040L, config).keys.any { it.startsWith("BLE_") })
    }

    @Test
    fun everyBleScanResultIsQueuedInArrivalOrder() {
        val config = LoggingConfig(bleEnabled = true)
        val latest = LatestDataStore()
        latest.updateBle(BleReading("TJ-1", "AA:BB", -50))
        latest.updateBle(BleReading("TJ-1", "AA:BB", -51))
        latest.updateBle(BleReading("TJ-2", "CC:DD", -60))

        assertEquals(-50, latest.snapshot(1_000L, config)["BLE_TJ-1/AA:BB"])
        assertEquals(-51, latest.snapshot(1_020L, config)["BLE_TJ-1/AA:BB"])
        assertEquals(-60, latest.snapshot(1_040L, config)["BLE_TJ-2/CC:DD"])
    }

    @Test
    fun gnssIsWrittenAtOneHertzUsingTheLatestFix() {
        val config = LoggingConfig(gnssEnabled = true)
        val latest = LatestDataStore()
        latest.updateGnss(gnss(latitude = 37.1, longitude = 127.1, altitude = 101.0))

        val first = latest.snapshot(1_000L, config)
        assertEquals(37.1, first["latitude"])
        assertEquals(127.1, first["longitude"])
        assertEquals(101.0, first["altitude"])
        assertFalse("latitude" in latest.snapshot(1_020L, config))

        latest.updateGnss(gnss(latitude = 37.2, longitude = 127.2, altitude = 102.0))
        assertFalse("latitude" in latest.snapshot(1_980L, config))
        val nextSecond = latest.snapshot(2_000L, config)
        assertEquals(37.2, nextSecond["latitude"])
        assertEquals(127.2, nextSecond["longitude"])
        assertEquals(102.0, nextSecond["altitude"])
    }

    private fun gnss(latitude: Double, longitude: Double, altitude: Double) = GnssReading(
        provider = "gps",
        latitude = latitude,
        longitude = longitude,
        altitude = altitude,
        accuracy = null,
        speed = null,
        bearing = null,
        verticalAccuracy = null,
        speedAccuracy = null,
        bearingAccuracy = null,
        satelliteCount = null,
        timestampMs = 0L
    )
}
