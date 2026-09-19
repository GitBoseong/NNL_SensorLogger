package com.example.nll_sensortotext.storage

import com.example.nll_sensortotext.model.LoggingConfig

class CsvSchema(config: LoggingConfig) {
    val columns: List<String> = buildList {
        add("absolute_timestamp_ms")
        addAll(listOf("acc_x", "acc_y", "acc_z"))
        addAll(listOf("gyro_x", "gyro_y", "gyro_z"))
        addAll(listOf("mag_x", "mag_y", "mag_z"))
        addAll(listOf("grv_w", "grv_x", "grv_y", "grv_z"))
        add("pressure")
        addAll(listOf("latitude", "longitude", "altitude"))

        if (config.gnssEnabled) {
            if (config.gnssOptions.accuracy) add("gnss_accuracy")
            if (config.gnssOptions.speed) add("gnss_speed")
            if (config.gnssOptions.bearing) add("gnss_bearing")
            if (config.gnssOptions.verticalAccuracy) add("gnss_vertical_accuracy")
            if (config.gnssOptions.speedAccuracy) add("gnss_speed_accuracy")
            if (config.gnssOptions.bearingAccuracy) add("gnss_bearing_accuracy")
            if (config.gnssOptions.satelliteInfo) add("gnss_satellite_count")
        }

        config.otherSensorTypes.sorted().forEach { type ->
            repeat(4) { index -> add("sensor_${type}_value_$index") }
        }
    }

    fun row(values: Map<String, Any?>): String = columns.joinToString(",") { escape(values[it]?.toString().orEmpty()) }

    companion object {
        fun escape(value: String): String {
            if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return value
            return "\"${value.replace("\"", "\"\"")}\""
        }
    }
}
