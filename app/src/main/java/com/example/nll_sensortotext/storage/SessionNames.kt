package com.example.nll_sensortotext.storage

object SessionNames {
    fun sanitize(value: String): String = value.trim()
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .replace(Regex("\\s+"), "_")
        .trim('.', '_')
        .take(80)
        .ifBlank { "Session" }
}
