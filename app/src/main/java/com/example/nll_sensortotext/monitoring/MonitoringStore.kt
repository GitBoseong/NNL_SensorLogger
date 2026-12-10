package com.example.nll_sensortotext.monitoring

import com.example.nll_sensortotext.model.GnssReading
import com.example.nll_sensortotext.model.LoggingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object MonitoringStore {
    private val lock = Any()
    private val stateLock = Any()
    private var sessionMonitored = false
    private var openPanels = 0
    @Volatile internal var collectWaveforms = false
        private set
    private val sensors = mutableMapOf<Int, WaveformHistory>()
    private class RadioTrace(var name: String, val history: WaveformHistory = WaveformHistory())
    private val radios = RadioKind.entries.associateWith { linkedMapOf<String, RadioTrace>() }
    private val observedRates = mutableMapOf<Int, Double>()
    private val lastTimestamps = mutableMapOf<Int, Long>()
    private val intervalWindows = mutableMapOf<Int, ArrayDeque<Long>>()

    private val mutableState = MutableStateFlow(LoggingState())
    val state = mutableState.asStateFlow()

    fun begin(state: LoggingState, monitoringEnabled: Boolean) {
        synchronized(lock) {
            sessionMonitored = monitoringEnabled
            collectWaveforms = sessionMonitored || openPanels > 0
            sensors.clear()
            radios.values.forEach { it.clear() }
            observedRates.clear()
            lastTimestamps.clear()
            intervalWindows.clear()
        }
        mutableState.value = state
    }

    internal fun openPanel(): AutoCloseable {
        synchronized(lock) {
            openPanels++
            collectWaveforms = true
        }
        return AutoCloseable {
            synchronized(lock) {
                openPanels--
                collectWaveforms = sessionMonitored || openPanels > 0
            }
        }
    }

    fun update(transform: (LoggingState) -> LoggingState) {
        synchronized(stateLock) {
            mutableState.value = transform(mutableState.value)
        }
    }

    fun onSensor(type: Int, timestampNs: Long, values: List<Float>) {
        synchronized(lock) {
            sensors.getOrPut(type) { WaveformHistory() }.add(PlotPoint(timestampNs, values))
            updateRateLocked(type, timestampNs)
        }
    }

    fun onSensorTiming(type: Int, timestampNs: Long) {
        synchronized(lock) { updateRateLocked(type, timestampNs) }
    }

    internal fun sensorFrame(type: Int, nowNs: Long): PlotFrame = synchronized(lock) {
        sensors[type]?.frame(nowNs) ?: PlotFrame()
    }

    internal fun onRadio(kind: RadioKind, address: String, name: String, timestampNs: Long, rssi: Int) {
        if (address.isBlank()) return
        synchronized(lock) {
            val devices = radios.getValue(kind)
            // Keep the most recently observed devices when a route encounters many addresses.
            val trace = devices.remove(address) ?: RadioTrace(name)
            if (name.isNotBlank()) trace.name = name
            trace.history.add(PlotPoint(timestampNs, listOf(rssi.toFloat())))
            devices[address] = trace
            if (devices.size > 256) devices.remove(devices.keys.first())
        }
    }

    internal fun radioDevices(kind: RadioKind): List<RadioDevice> = synchronized(lock) {
        radios.getValue(kind).map { (address, trace) -> RadioDevice(address, trace.name) }
    }.sortedWith(compareBy({ it.name }, { it.address }))

    internal fun radioFrame(kind: RadioKind, address: String?, nowNs: Long): PlotFrame = synchronized(lock) {
        radios.getValue(kind)[address]?.history?.frame(nowNs) ?: PlotFrame()
    }

    fun observedRate(type: Int): Double = synchronized(lock) { observedRates[type] ?: 0.0 }

    fun updateGnss(reading: GnssReading) = update {
        it.copy(gnssReading = reading, gnssStatus = "${reading.provider} 위치 수신 중")
    }

    fun finish(error: String? = null) {
        update { it.copy(isRecording = false, loggingStarted = false, lastError = error ?: it.lastError) }
        synchronized(lock) {
            sessionMonitored = false
            collectWaveforms = openPanels > 0
            sensors.clear()
            radios.values.forEach { it.clear() }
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
