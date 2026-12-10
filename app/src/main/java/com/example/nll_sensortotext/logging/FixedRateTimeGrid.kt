package com.example.nll_sensortotext.logging

import com.example.nll_sensortotext.model.MAX_SAMPLING_RATE_HZ

class FixedRateTimeGrid(val startEpochMs: Long, rateHz: Int) {
    val periodNs: Long = 1_000_000_000L / rateHz.coerceIn(1, MAX_SAMPLING_RATE_HZ)

    fun timestampMs(sampleIndex: Long): Long = startEpochMs + (sampleIndex * periodNs) / 1_000_000L
}
