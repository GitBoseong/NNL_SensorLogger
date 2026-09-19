package com.example.nll_sensortotext.logging

data class SourceReadiness(
    val requiredSensorTypes: Set<Int>,
    val readySensorTypes: Set<Int>,
    val gnssRequired: Boolean,
    val gnssReady: Boolean
) {
    val allReady: Boolean
        get() = readySensorTypes.containsAll(requiredSensorTypes) && (!gnssRequired || gnssReady)
}

/** Tracks the first usable value from every source that gates CSV creation. */
class SourceReadinessTracker(
    requiredSensorTypes: Set<Int>,
    private val gnssRequired: Boolean
) {
    private val requiredSensors = requiredSensorTypes.toSet()
    private val readySensors = linkedSetOf<Int>()
    private var locationReady = false

    @Synchronized
    fun markSensorReady(type: Int): SourceReadiness? {
        if (type !in requiredSensors || !readySensors.add(type)) return null
        return snapshotLocked()
    }

    @Synchronized
    fun markGnssReady(): SourceReadiness? {
        if (!gnssRequired || locationReady) return null
        locationReady = true
        return snapshotLocked()
    }

    @Synchronized
    fun snapshot(): SourceReadiness = snapshotLocked()

    private fun snapshotLocked() = SourceReadiness(
        requiredSensorTypes = requiredSensors,
        readySensorTypes = readySensors.toSet(),
        gnssRequired = gnssRequired,
        gnssReady = locationReady
    )
}
