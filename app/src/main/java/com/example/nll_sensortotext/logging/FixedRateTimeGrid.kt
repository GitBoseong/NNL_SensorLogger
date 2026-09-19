package com.example.nll_sensortotext.logging

class FixedRateTimeGrid(val startEpochMs: Long, rateHz: Int) {
    val periodNs: Long = 1_000_000_000L / rateHz.coerceIn(1, 400)

    fun timestampMs(sampleIndex: Long): Long = startEpochMs + (sampleIndex * periodNs) / 1_000_000L
}
