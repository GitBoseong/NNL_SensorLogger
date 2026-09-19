package com.example.nll_sensortotext.logging

import android.hardware.Sensor
import com.example.nll_sensortotext.model.BleReading
import com.example.nll_sensortotext.model.GnssReading
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.model.WifiReading
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

class LatestDataStore {
    private val sensors = ConcurrentHashMap<Int, AtomicReference<FloatArray?>>()
    private val gnss = AtomicReference<GnssReading?>(null)
    private val radioLock = Any()
    private val pendingBle = ArrayDeque<Pair<String, Int>>()
    private val pendingWifi = linkedMapOf<String, Int>()
    private var lastGnssEmissionMs: Long? = null

    fun updateSensor(type: Int, values: FloatArray) {
        sensors.getOrPut(type) { AtomicReference(null) }.set(values.copyOf())
    }

    fun updateGnss(reading: GnssReading) = gnss.set(reading)
    fun updateBle(reading: BleReading) = synchronized(radioLock) {
        pendingBle.addLast(reading.columnName to reading.rssi)
    }

    fun updateWifiSnapshot(readings: List<WifiReading>) = synchronized(radioLock) {
        pendingWifi.clear()
        readings.forEach { reading -> pendingWifi[reading.columnName] = reading.rssi }
    }

    fun snapshot(timestampMs: Long, config: LoggingConfig): Map<String, Any?> {
        val values = mutableMapOf<String, Any?>("absolute_timestamp_ms" to timestampMs)
        putVector(values, Sensor.TYPE_ACCELEROMETER, "acc", 3)
        putVector(values, Sensor.TYPE_GYROSCOPE, "gyro", 3)
        putVector(values, Sensor.TYPE_MAGNETIC_FIELD, "mag", 3)
        sensors[Sensor.TYPE_GAME_ROTATION_VECTOR]?.get()?.let { vector ->
            values["grv_w"] = vector.getOrNull(3)
            values["grv_x"] = vector.getOrNull(0)
            values["grv_y"] = vector.getOrNull(1)
            values["grv_z"] = vector.getOrNull(2)
        }
        values["pressure"] = sensors[Sensor.TYPE_PRESSURE]?.get()?.getOrNull(0)

        val gnssReading = gnss.get()
        val emitGnss = synchronized(radioLock) {
            gnssReading != null && shouldEmitGnssLocked(timestampMs)
        }
        if (emitGnss) gnssReading?.let { reading ->
            values["latitude"] = reading.latitude
            values["longitude"] = reading.longitude
            values["altitude"] = reading.altitude
            if (config.gnssOptions.accuracy) values["gnss_accuracy"] = reading.accuracy
            if (config.gnssOptions.speed) values["gnss_speed"] = reading.speed
            if (config.gnssOptions.bearing) values["gnss_bearing"] = reading.bearing
            if (config.gnssOptions.verticalAccuracy) values["gnss_vertical_accuracy"] = reading.verticalAccuracy
            if (config.gnssOptions.speedAccuracy) values["gnss_speed_accuracy"] = reading.speedAccuracy
            if (config.gnssOptions.bearingAccuracy) values["gnss_bearing_accuracy"] = reading.bearingAccuracy
            if (config.gnssOptions.satelliteInfo) values["gnss_satellite_count"] = reading.satelliteCount
        }

        synchronized(radioLock) {
            if (config.bleEnabled) {
                pendingBle.removeFirstOrNull()?.let { (column, rssi) -> values[column] = rssi }
            }
            if (config.wifiEnabled) {
                values.putAll(pendingWifi)
                pendingWifi.clear()
            }
        }

        config.otherSensorTypes.forEach { type ->
            sensors[type]?.get()?.let { vector ->
                vector.take(4).forEachIndexed { index, value -> values["sensor_${type}_value_$index"] = value }
            }
        }
        return values
    }

    private fun shouldEmitGnssLocked(timestampMs: Long): Boolean {
        val previous = lastGnssEmissionMs
        if (previous != null && timestampMs - previous < GNSS_INTERVAL_MS) return false
        lastGnssEmissionMs = timestampMs
        return true
    }

    private fun putVector(target: MutableMap<String, Any?>, type: Int, prefix: String, size: Int) {
        sensors[type]?.get()?.let { vector ->
            val axes = listOf("x", "y", "z")
            repeat(size) { index -> target["${prefix}_${axes[index]}"] = vector.getOrNull(index) }
        }
    }

    private companion object {
        const val GNSS_INTERVAL_MS = 1_000L
    }
}
