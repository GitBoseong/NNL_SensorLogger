package com.example.nll_sensortotext.storage

object SparseRadioCodec {
    fun encode(
        values: Map<String, Any?>,
        staticColumns: Set<String>,
        radioColumns: LinkedHashMap<String, Int>
    ): String = values.entries
        .asSequence()
        .filter { (key, value) -> key !in staticColumns && value != null }
        .joinToString(";") { (key, value) ->
            val id = radioColumns.getOrPut(key) { radioColumns.size }
            "$id:$value"
        }

    fun expand(staticRow: String, encodedRadio: String, radioColumnCount: Int): String {
        val radioValues = decode(encodedRadio)
        return buildString(staticRow.length + radioColumnCount * 2) {
            append(staticRow)
            repeat(radioColumnCount) { id ->
                append(',')
                radioValues[id]?.let(::append)
            }
        }
    }

    private fun decode(encoded: String): Map<Int, String> {
        if (encoded.isEmpty()) return emptyMap()
        return buildMap {
            encoded.split(';').forEach { entry ->
                val divider = entry.indexOf(':')
                if (divider > 0) {
                    val id = entry.substring(0, divider).toIntOrNull()
                    if (id != null) put(id, entry.substring(divider + 1))
                }
            }
        }
    }
}
