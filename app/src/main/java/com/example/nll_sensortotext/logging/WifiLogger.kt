package com.example.nll_sensortotext.logging

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.example.nll_sensortotext.model.WifiReading
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.monitoring.RadioKind

class WifiLogger(private val context: Context, private val latestData: LatestDataStore) {
    private val manager = context.applicationContext.getSystemService(WifiManager::class.java)
    private val thread = HandlerThread("WifiScanRequests")
    private lateinit var handler: Handler
    private lateinit var session: WifiScanSession
    @Volatile private var running = false
    private var records = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!running || intent?.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
            val updated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
            val readings = session.freshResults(updated, ::readResults)
            if (readings.isNotEmpty()) {
                latestData.updateWifiSnapshot(readings)
                if (MonitoringStore.collectWaveforms) {
                    for (ap in readings) {
                        MonitoringStore.onRadio(RadioKind.WIFI, ap.bssid, ap.ssid, ap.observedAtUs * 1_000L, ap.rssi)
                    }
                }
                records += readings.size
                MonitoringStore.update {
                    it.copy(
                        wifiDetectedAps = readings.size,
                        wifiRecordCount = records,
                        latestWifiAtMs = System.currentTimeMillis()
                    )
                }
            }
            handler.post { scheduleNextRequest(updated) }
        }
    }

    private val requestScan = object : Runnable {
        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        override fun run() {
            if (!running) return
            val accepted = runCatching { manager.startScan() }.getOrDefault(false)
            if (!accepted) scheduleNextRequest(false)
        }
    }

    private fun scheduleNextRequest(succeeded: Boolean) {
        if (!running) return
        val next = session.nextRequestAtMs(SystemClock.uptimeMillis(), succeeded)
        handler.removeCallbacks(requestScan)
        handler.postAtTime(requestScan, next)
    }

    fun start(): Boolean {
        if (!context.packageManager.hasSystemFeature("android.hardware.wifi")) return false
        session = WifiScanSession(SystemClock.elapsedRealtimeNanos() / 1_000L)
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        thread.start()
        handler = Handler(thread.looper)
        running = true
        handler.post(requestScan)
        return true
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        runCatching { context.unregisterReceiver(receiver) }
        if (thread.isAlive) thread.quitSafely()
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun readResults(): List<WifiReading> {
        val results = runCatching { manager.scanResults }.getOrElse {
            MonitoringStore.update { state -> state.copy(lastError = "Wi-Fi 스캔 결과를 가져올 수 없음") }
            emptyList()
        }
        return results.mapNotNull { result ->
            val bssid = result.BSSID.orEmpty()
            if (bssid.isBlank()) return@mapNotNull null
            WifiReading(
                ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    result.wifiSsid?.toString().orEmpty()
                } else {
                    result.SSID.orEmpty()
                },
                standard = wifiStandard(result),
                channel = channelForFrequency(result.frequency),
                frequencyMhz = result.frequency,
                bssid = bssid,
                rssi = result.level,
                observedAtUs = result.timestamp
            )
        }
    }

    private fun wifiStandard(result: ScanResult): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "WiFi_LEGACY"
        return when (result.wifiStandard) {
            ScanResult.WIFI_STANDARD_11N -> "WiFi4"
            ScanResult.WIFI_STANDARD_11AC -> "WiFi5"
            ScanResult.WIFI_STANDARD_11AX -> "WiFi6"
            ScanResult.WIFI_STANDARD_11BE -> "WiFi7"
            else -> "WiFi_LEGACY"
        }
    }

    private fun channelForFrequency(frequencyMhz: Int): Int? = when (frequencyMhz) {
        2_484 -> 14
        in 2_412..2_472 -> (frequencyMhz - 2_407) / 5
        5_935 -> 2
        in 5_000..5_895 -> (frequencyMhz - 5_000) / 5
        in 5_955..7_115 -> (frequencyMhz - 5_950) / 5
        in 58_320..70_200 -> (frequencyMhz - 56_160) / 2_160
        else -> null
    }
}
