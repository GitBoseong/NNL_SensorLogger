package com.example.nll_sensortotext.storage

import android.content.Context
import com.example.nll_sensortotext.model.LoggingConfig

internal fun sensorCsvWriter(
    context: Context,
    fileName: String,
    config: LoggingConfig,
    onProgress: (Long, Long) -> Unit,
    onFinished: (Result<String>) -> Unit
): CsvWriter<Map<String, Any?>> {
    val schema = CsvSchema(config)
    if (!config.bleEnabled && !config.wifiEnabled) {
        return CsvWriter(context, fileName, schema.columns.joinToString(","), schema::row,
            onProgress, onFinished = onFinished)
    }

    val codec = SparseRadioCodec(schema)
    return CsvWriter(context, fileName.removeSuffix(".csv") + "_live.csv", codec.liveHeader,
        codec::liveRow, onProgress, finishFile = { live ->
            val wide = DownloadCsv.create(context, fileName)
            wide.write(codec.wideHeader, publishAtStart = false) { output ->
                live.read().bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.readLine() // Skip the live header, including its UTF-8 BOM.
                    reader.forEachLine { row -> output.line(codec.wideRow(row)) }
                }
            }
            // An interrupted export always leaves the published live CSV in Downloads.
            runCatching { live.delete() }
            wide.name
        }, onFinished = onFinished)
}
