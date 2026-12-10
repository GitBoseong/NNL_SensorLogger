package com.example.nll_sensortotext.model

import java.io.Serializable

const val DEFAULT_SAMPLING_RATE_HZ = 50
const val MAX_SAMPLING_RATE_HZ = 200

data class GnssOptions(
    val accuracy: Boolean = false,
    val speed: Boolean = false,
    val bearing: Boolean = false,
    val verticalAccuracy: Boolean = false,
    val speedAccuracy: Boolean = false,
    val bearingAccuracy: Boolean = false,
    val satelliteInfo: Boolean = false
) : Serializable

data class LoggingConfig(
    val sessionName: String = "측정",
    val enabledSensorTypes: Set<Int> = emptySet(),
    val otherSensorTypes: Set<Int> = emptySet(),
    val samplingRateHz: Int = DEFAULT_SAMPLING_RATE_HZ,
    val gnssEnabled: Boolean = true,
    val gnssOptions: GnssOptions = GnssOptions(),
    val bleEnabled: Boolean = false,
    val bleTjOnly: Boolean = false,
    val wifiEnabled: Boolean = false,
    val keepScreenOn: Boolean = true,
    val monitoringEnabled: Boolean = false
) : Serializable

data class SensorReading(
    val type: Int,
    val name: String,
    val timestampNs: Long,
    val values: List<Float>
)

data class GnssReading(
    val provider: String,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double?,
    val accuracy: Float?,
    val speed: Float?,
    val bearing: Float?,
    val verticalAccuracy: Float?,
    val speedAccuracy: Float?,
    val bearingAccuracy: Float?,
    val satelliteCount: Int?,
    val timestampMs: Long
)

data class BleReading(
    val name: String,
    val mac: String,
    val rssi: Int
) {
    val columnName: String
        get() = "BLE_${name.radioLabel()}/$mac"
}

data class WifiReading(
    val ssid: String,
    val standard: String,
    val channel: Int?,
    val frequencyMhz: Int,
    val bssid: String,
    val rssi: Int
) {
    val columnName: String
        get() = buildString {
            append("WIFI_")
            append(ssid.radioLabel())
            append('/').append(standard)
            channel?.let { append("/CH").append(it) }
            append('/').append(frequencyMhz).append("MHz")
            append('/').append(bssid)
        }
}

private fun String.radioLabel(): String =
    trim().replace('\r', ' ').replace('\n', ' ').ifBlank { "UNKNOWN" }

data class LoggingState(
    val isRecording: Boolean = false,
    val loggingStarted: Boolean = false,
    val startedAtMs: Long = 0L,
    val recordCount: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val fileName: String = "",
    val fileLocation: String = "",
    val requestedRateHz: Int = DEFAULT_SAMPLING_RATE_HZ,
    val gnssEnabled: Boolean = false,
    val gnssStatus: String = "꺼짐",
    val bleEnabled: Boolean = false,
    val bleTjOnly: Boolean = false,
    val wifiEnabled: Boolean = false,
    val keepScreenOn: Boolean = true,
    val enabledSensorTypes: Set<Int> = emptySet(),
    val readySensorTypes: Set<Int> = emptySet(),
    val gnssReady: Boolean = false,
    val readinessStatus: String = "대기",
    val csvLoggingRateHz: Double = 0.0,
    val csvRowsLastSecond: Int = 0,
    val gnssReading: GnssReading? = null,
    val bleDetectedDevices: Int = 0,
    val bleRecordCount: Long = 0L,
    val latestBleRssi: Int? = null,
    val latestBleAtMs: Long? = null,
    val wifiDetectedAps: Int = 0,
    val wifiRecordCount: Long = 0L,
    val latestWifiAtMs: Long? = null,
    val lastError: String? = null
)
