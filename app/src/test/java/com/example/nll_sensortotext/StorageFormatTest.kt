package com.example.nll_sensortotext

import com.example.nll_sensortotext.storage.CsvSchema
import com.example.nll_sensortotext.storage.SessionNames
import com.example.nll_sensortotext.storage.SparseRadioCodec
import com.example.nll_sensortotext.model.LoggingConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageFormatTest {
    @Test
    fun csvEscapingHandlesCommasQuotesAndNewlines() {
        assertEquals("plain", CsvSchema.escape("plain"))
        assertEquals("\"a,b\"", CsvSchema.escape("a,b"))
        assertEquals("\"a\"\"b\"", CsvSchema.escape("a\"b"))
        assertEquals("\"a\nb\"", CsvSchema.escape("a\nb"))
    }

    @Test
    fun rowAlwaysMatchesFixedSchema() {
        val schema = CsvSchema(LoggingConfig())
        val row = schema.row(mapOf("absolute_timestamp_ms" to 10, "acc_x" to 1.25f))
        assertEquals(schema.columns.size, row.count { it == ',' } + 1)
        assertTrue(row.startsWith("10,1.25,"))
        assertTrue("record_type" !in schema.columns)
        assertTrue("sensor_timestamp_ns" !in schema.columns)
    }

    @Test
    fun sessionNameIsSafeForDownloadsFilename() {
        assertEquals("Test_01_bad_name", SessionNames.sanitize(" Test 01/bad:name "))
        assertEquals("Session", SessionNames.sanitize("   "))
    }

    @Test
    fun sparseRadioRowsExpandToWideRssiColumns() {
        val radioColumns = linkedMapOf<String, Int>()
        val encoded = SparseRadioCodec.encode(
            values = linkedMapOf(
                "absolute_timestamp_ms" to 1_000L,
                "BLE_Beacon/AA:BB" to -61,
                "WIFI_Lab/WiFi6/CH36/5180MHz/11:22" to -74
            ),
            staticColumns = setOf("absolute_timestamp_ms"),
            radioColumns = radioColumns
        )
        assertEquals(listOf("BLE_Beacon/AA:BB", "WIFI_Lab/WiFi6/CH36/5180MHz/11:22"), radioColumns.keys.toList())
        assertEquals("1000,-61,-74", SparseRadioCodec.expand("1000", encoded, radioColumns.size))
        assertEquals("1020,,", SparseRadioCodec.expand("1020", "", radioColumns.size))
    }
}
