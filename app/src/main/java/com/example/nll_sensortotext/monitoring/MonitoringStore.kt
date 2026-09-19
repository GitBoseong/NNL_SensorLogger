package com.example.nll_sensortotext.monitoring

import com.example.nll_sensortotext.model.GnssReading
import com.example.nll_sensortotext.model.LoggingState
import com.example.nll_sensortotext.model.SensorReading
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object MonitoringStore {
    private val lock = Any()
    private val stateLock = Any()
    private var maxPointsPerSensor = 500
    private val buffers = mutableMapOf<Int, ArrayDeque<SensorReading>>()
    private val latest = mutableMapOf<Int, SensorReading>()
    private val observedRates = mutableMapOf<Int, Double>()
    private val lastTimestamps = mutableMapOf<Int, Long>()
    private val intervalWindows = mutableMapOf<Int, ArrayDeque<Long>>()

    private val mutableState = MutableStateFlow(LoggingState())
    val state = mutableState.asStateFlow()

    fun begin(state: LoggingState) {
        synchronized(lock) {
            maxPointsPerSensor = (maxOf(100, state.requestedRateHz) * 10).coerceAtMost(4_000)
            buffers.clear()
            latest.clear()
            observedRates.clear()
            lastTimestamps.clear()
            intervalWindows.clear()
        }
        mutableState.value = state
    }

    fun update(transform: (LoggingState) -> LoggingState) {
        synchronized(stateLock) {
            mutableState.value = transform(mutableState.value)
        }
    }

    fun onSensor(reading: SensorReading) {
        synchronized(lock) {
            val buffer = buffers.getOrPut(reading.type) { ArrayDeque() }
            buffer.addLast(reading)
            while (buffer.size > maxPointsPerSensor) buffer.removeFirst()
            latest[reading.type] = reading
            updateRateLocked(reading.type, reading.timestampNs)
        }
    }

    fun onSensorTiming(type: Int, timestampNs: Long) {
        synchronized(lock) { updateRateLocked(type, timestampNs) }
    }

    fun latest(type: Int): SensorReading? = synchronized(lock) { latest[type] }

    fun samples(type: Int, max: Int = 500): List<SensorReading> = synchronized(lock) {
        val source = buffers[type] ?: return@synchronized emptyList()
        source.toList().takeLast(max)
    }

    fun observedRate(type: Int): Double = synchronized(lock) { observedRates[type] ?: 0.0 }

    fun updateGnss(reading: GnssReading) = update {
        it.copy(gnssReading = reading, gnssStatus = "${reading.provider} 위치 수신 중")
    }

    fun finish(error: String? = null) {
        update { it.copy(isRecording = false, loggingStarted = false, lastError = error ?: it.lastError) }
        synchronized(lock) {
            buffers.clear()
            latest.clear()
            observedRates.clear()
            lastTimestamps.clear()
            intervalWindows.clear()
        }
    }

    private fun updateRateLocked(type: Int, timestampNs: Long) {
        lastTimestamps.put(type, timestampNs)?.let { previous ->
            val interval = timestampNs - previous
            if (interval > 0L) {
                val window = intervalWindows.getOrPut(type) { ArrayDeque() }
                window.addLast(interval)
                while (window.size > 100) window.removeFirst()
                observedRates[type] = 1_000_000_000.0 / window.average()
            }
        }
    }
}
