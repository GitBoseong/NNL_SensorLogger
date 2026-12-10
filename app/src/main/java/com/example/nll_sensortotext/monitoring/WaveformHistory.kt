package com.example.nll_sensortotext.monitoring

internal const val PLOT_SECONDS = 10
internal const val PLOT_WINDOW_NS = PLOT_SECONDS * 1_000_000_000L

internal data class PlotPoint(val timestampNs: Long, val values: List<Float>)
internal data class PlotFrame(
    val points: List<PlotPoint> = emptyList(),
    val latest: PlotPoint? = null,
    val firstValue: Float? = null
)

/** Accessed under MonitoringStore's lock. The time window also expires while a source is silent. */
internal class WaveformHistory {
    private val points = ArrayDeque<PlotPoint>()
    private var firstValue: Float? = null
    private var latest: PlotPoint? = null

    fun add(point: PlotPoint) {
        if (firstValue == null) firstValue = point.values.firstOrNull()?.takeIf { it.isFinite() }
        if (point.timestampNs >= (latest?.timestampNs ?: 0L)) latest = point
        val cutoff = (latest?.timestampNs ?: point.timestampNs) - PLOT_WINDOW_NS
        if (point.timestampNs < cutoff) return
        while (points.isNotEmpty() && (points.first().timestampNs < cutoff || points.size >= 4_096)) {
            points.removeFirst()
        }
        points.addLast(point)
    }

    fun frame(nowNs: Long): PlotFrame {
        val window = (nowNs - PLOT_WINDOW_NS)..nowNs
        return PlotFrame(points.filter { it.timestampNs in window }, latest, firstValue)
    }
}

internal enum class RadioKind { BLE, WIFI }

internal data class RadioDevice(val address: String, val name: String)
