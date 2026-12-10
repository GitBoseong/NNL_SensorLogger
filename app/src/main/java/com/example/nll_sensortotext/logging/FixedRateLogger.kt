package com.example.nll_sensortotext.logging

import android.annotation.SuppressLint
import android.hardware.Sensor
import android.os.SystemClock
import android.util.Log
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.storage.CsvWriter
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal class FixedRateLogger(
    private val config: LoggingConfig,
    private val latestData: LatestDataStore,
    private val writer: CsvWriter<Map<String, Any?>>
) {
    private lateinit var grid: FixedRateTimeGrid
    private val sampleIndex = AtomicLong(0)
    private var executor: ScheduledExecutorService? = null
    private var windowStartNs = 0L
    private var windowStartRows = 0L

    @SuppressLint("DiscouragedApi")
    fun start() {
        if (executor != null) return
        val periodNs = 1_000_000_000L / config.samplingRateHz
        val firstTimestampMs = System.currentTimeMillis() + periodNs / 1_000_000L
        grid = FixedRateTimeGrid(firstTimestampMs, config.samplingRateHz)
        executor = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "FixedRateCsvLogger").apply { priority = Thread.MAX_PRIORITY }
        }.also { scheduler ->
            scheduler.scheduleAtFixedRate(::writeTick, grid.periodNs, grid.periodNs, TimeUnit.NANOSECONDS)
        }
    }

    fun stop() {
        executor?.shutdown()
        runCatching { executor?.awaitTermination(2, TimeUnit.SECONDS) }
        executor?.shutdownNow()
        executor = null
    }

    private fun writeTick() {
        val index = sampleIndex.getAndIncrement()
        writer.enqueue(latestData.snapshot(grid.timestampMs(index), config))
        val nowNs = SystemClock.elapsedRealtimeNanos()
        if (index == 0L) {
            windowStartNs = nowNs
            windowStartRows = 1L
            return
        }
        val elapsedNs = nowNs - windowStartNs
        if (elapsedNs >= 1_000_000_000L) {
            val rows = sampleIndex.get()
            val windowRows = rows - windowStartRows
            val rate = windowRows * 1_000_000_000.0 / elapsedNs
            MonitoringStore.update { it.copy(csvLoggingRateHz = rate, csvRowsLastSecond = windowRows.toInt()) }
            Log.d("NNL-Rate", "CSV logger: %.2f Hz (%d rows)".format(rate, windowRows))
            config.enabledSensorTypes.forEach { type ->
                val name = when (type) {
                    Sensor.TYPE_ACCELEROMETER -> "Accelerometer"
                    Sensor.TYPE_GYROSCOPE -> "Gyroscope"
                    Sensor.TYPE_MAGNETIC_FIELD -> "Magnetometer"
                    Sensor.TYPE_GAME_ROTATION_VECTOR -> "Game Rotation Vector"
                    Sensor.TYPE_PRESSURE -> "Pressure"
                    else -> "Sensor $type"
                }
                Log.d("NNL-Rate", "$name callback: %.2f Hz".format(MonitoringStore.observedRate(type)))
            }
            windowStartNs = nowNs
            windowStartRows = rows
        }
    }
}
