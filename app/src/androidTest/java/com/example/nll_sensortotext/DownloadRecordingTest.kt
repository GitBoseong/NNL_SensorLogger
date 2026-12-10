package com.example.nll_sensortotext

import android.content.ContentUris
import android.os.Build
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.storage.CsvSchema
import com.example.nll_sensortotext.storage.sensorCsvWriter
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DownloadRecordingTest {
    @Test
    fun radioCsvIsReadableBeforeStopAndPublishesWideColumnsAfterStop() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val stem = "nnl_test_${UUID.randomUUID()}"
        fun find(name: String) = resolver.query(downloads, arrayOf("_id"),
            "_display_name = ? AND is_pending = 0", arrayOf(name), null)?.use {
            if (it.moveToFirst()) ContentUris.withAppendedId(downloads, it.getLong(0)) else null
        }
        val liveName = "${stem}_live.csv"
        val finalName = "$stem.csv"
        val checkpoint = CountDownLatch(1)
        val complete = CountDownLatch(1)
        var result: Result<String>? = null
        val config = LoggingConfig(bleEnabled = true, wifiEnabled = true)
        val schema = CsvSchema(config)
        val writer = sensorCsvWriter(context, finalName, config, { rows, _ ->
            if (rows == 3L) checkpoint.countDown()
        }, { result = it; complete.countDown() })
        val wifi = "WIFI_병원,\"테스트\"/AP"
        val ble = "BLE_비콘/01"
        try {
            val rows = listOf(mapOf("absolute_timestamp_ms" to 10),
                mapOf("absolute_timestamp_ms" to 15, wifi to -71),
                mapOf("absolute_timestamp_ms" to 20, ble to -54, wifi to -68))
            rows.forEach(writer::enqueue)
            assertTrue(checkpoint.await(10, TimeUnit.SECONDS))
            val live = resolver.openInputStream(requireNotNull(find(liveName)))!!.bufferedReader().use { it.readLines() }
            assertEquals(4, live.size)
            assertTrue(live.first().startsWith("\uFEFFabsolute_timestamp_ms"))
            assertTrue(live[2].contains("병원"))
            assertTrue(live[3].contains("-54"))
            writer.close()
            assertTrue(complete.await(10, TimeUnit.SECONDS))
            assertEquals(finalName, result!!.getOrThrow())
            val wide = resolver.openInputStream(requireNotNull(find(finalName)))!!.bufferedReader().use { it.readLines() }
            assertEquals("\uFEFF" + (schema.columns + listOf(wifi, ble)).joinToString(",") { CsvSchema.escape(it) }, wide[0])
            assertEquals(schema.row(rows[0]) + ",,", wide[1])
            assertEquals(schema.row(rows[1]) + ",-71,", wide[2])
            assertEquals(schema.row(rows[2]) + ",-68,-54", wide[3])
            assertNull(find(liveName))
        } finally {
            writer.close()
            complete.await(10, TimeUnit.SECONDS)
            listOf(liveName, finalName).forEach { name -> find(name)?.let { resolver.delete(it, null, null) } }
        }
    }
}
