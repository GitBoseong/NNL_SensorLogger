package com.example.nll_sensortotext.logging

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.model.SensorReading
import com.example.nll_sensortotext.monitoring.MonitoringStore
import kotlin.math.max
import kotlin.math.sqrt

class SensorLogger(
    context: Context,
    private val config: LoggingConfig,
    private val latestData: LatestDataStore,
    private val onSensorReady: (Int) -> Unit = {}
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val thread = HandlerThread("SensorCallbacks")
    private lateinit var handler: Handler

    fun start(): Set<Int> {
        thread.start()
        handler = Handler(thread.looper)
        // The callback target stays ahead of the CSV grid without requesting FASTEST unconditionally.
        val callbackRateHz = max(100, config.samplingRateHz).coerceAtMost(400)
        val periodUs = (1_000_000L / callbackRateHz).toInt()
        return config.enabledSensorTypes.mapNotNullTo(linkedSetOf()) { type ->
            manager.getDefaultSensor(type)?.let { sensor ->
                type.takeIf { manager.registerListener(this, sensor, periodUs, 0, handler) }
            }
        }
    }

    fun stop() {
        manager.unregisterListener(this)
        if (thread.isAlive) thread.quitSafely()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = normalizeValues(event.sensor.type, event.values)
        latestData.updateSensor(event.sensor.type, values)
        onSensorReady(event.sensor.type)
        if (config.monitoringEnabled) {
            MonitoringStore.onSensor(
                SensorReading(event.sensor.type, event.sensor.name, event.timestamp, values.toList())
            )
        } else {
            MonitoringStore.onSensorTiming(event.sensor.type, event.timestamp)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun normalizeValues(type: Int, source: FloatArray): FloatArray {
        if (type != Sensor.TYPE_GAME_ROTATION_VECTOR || source.size >= 4) return source.copyOf()
        val x = source.getOrElse(0) { 0f }
        val y = source.getOrElse(1) { 0f }
        val z = source.getOrElse(2) { 0f }
        val w = sqrt(max(0f, 1f - x * x - y * y - z * z))
        return floatArrayOf(x, y, z, w)
    }
}
