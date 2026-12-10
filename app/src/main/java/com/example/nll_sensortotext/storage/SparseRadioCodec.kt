package com.example.nll_sensortotext.storage

import org.json.JSONObject

/** The last live CSV field carries complete device names even before the final wide header exists. */
internal class SparseRadioCodec(private val schema: CsvSchema) {
    private val fixedColumns = schema.columns.toHashSet()
    private val radioColumns = linkedSetOf<String>()
    val liveHeader = (schema.columns + "radio_rssi_json").joinToString(",")
    val wideHeader get() = (schema.columns + radioColumns).joinToString(",") { CsvSchema.escape(it) }

    fun liveRow(values: Map<String, Any?>): String {
        var radio: JSONObject? = null
        for ((key, value) in values) {
            if (key in fixedColumns || value == null) continue
            if (radio == null) radio = JSONObject()
            radio.put(key, value)
            radioColumns.add(key)
        }
        return schema.row(values) + "," + CsvSchema.escape(radio?.toString().orEmpty())
    }

    fun wideRow(line: String): String {
        // The fixed fields produced by LatestDataStore contain only numbers or blanks.
        // A populated JSON field is always CSV-quoted because its keys contain double quotes.
        val start = line.indexOf('"')
        val fixed = if (start < 0) line.dropLast(1) else line.substring(0, start - 1)
        if (start < 0) return fixed + ",".repeat(radioColumns.size)
        val radio = JSONObject(line.substring(start + 1, line.length - 1).replace("\"\"", "\""))
        return buildString {
            append(fixed)
            for (column in radioColumns) {
                append(',')
                if (radio.has(column)) append(radio.getInt(column))
            }
        }
    }
}
