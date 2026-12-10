package com.example.nll_sensortotext.logging

import com.example.nll_sensortotext.model.WifiReading

internal class WifiScanSession(private val startedAtUs: Long) {
    private val lastSeenUs = mutableMapOf<String, Long>()
    private var retryAtMs = 0L

    fun freshResults(updated: Boolean, readResults: () -> List<WifiReading>): List<WifiReading> {
        if (!updated) return emptyList()
        val fresh = linkedMapOf<String, WifiReading>()
        for (reading in readResults()) {
            val bssid = reading.bssid.lowercase()
            val seenUs = reading.observedAtUs
            if (seenUs < startedAtUs || seenUs <= (lastSeenUs[bssid] ?: 0L)) continue
            lastSeenUs[bssid] = seenUs
            fresh[bssid] = reading
        }
        return fresh.values.toList()
    }

    fun nextRequestAtMs(nowMs: Long, succeeded: Boolean): Long {
        // A rejected request can also generate a failure broadcast. Keep the original retry.
        if (nowMs < retryAtMs) return retryAtMs
        if (succeeded) return nowMs + 1_000L
        retryAtMs = nowMs + 5_000L
        return retryAtMs
    }
}
