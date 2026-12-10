package com.example.nll_sensortotext.logging

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.example.nll_sensortotext.model.BleReading
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.monitoring.RadioKind

class BleLogger(
    context: Context,
    private val latestData: LatestDataStore,
    private val tjOnly: Boolean
) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val scanner get() = manager.adapter?.bluetoothLeScanner
    private val detected = mutableSetOf<String>()
    private var records = 0L

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = record(result)

        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::record)

        override fun onScanFailed(errorCode: Int) {
            MonitoringStore.update { it.copy(lastError = "BLE 스캔 실패: $errorCode") }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val bleScanner = scanner ?: return false
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()
        bleScanner.startScan(null, settings, callback)
        return true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        runCatching { scanner?.stopScan(callback) }
    }

    @SuppressLint("MissingPermission")
    private fun record(result: ScanResult) {
        val deviceName = result.scanRecord?.deviceName
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { result.device.name }.getOrNull().orEmpty()
        if (!acceptsBleDeviceName(deviceName, tjOnly)) return
        val address = runCatching { result.device.address }.getOrDefault("")
        if (MonitoringStore.collectWaveforms) {
            MonitoringStore.onRadio(RadioKind.BLE, address, deviceName, result.timestampNanos, result.rssi)
        }
        latestData.updateBle(
            BleReading(
                name = deviceName,
                mac = address,
                rssi = result.rssi
            )
        )
        synchronized(detected) {
            detected.add(address)
            records++
            MonitoringStore.update {
                it.copy(
                    bleDetectedDevices = detected.size,
                    bleRecordCount = records,
                    latestBleRssi = result.rssi,
                    latestBleAtMs = System.currentTimeMillis()
                )
            }
        }
    }
}

internal fun acceptsBleDeviceName(deviceName: String, tjOnly: Boolean): Boolean =
    !tjOnly || deviceName.startsWith("TJ")
