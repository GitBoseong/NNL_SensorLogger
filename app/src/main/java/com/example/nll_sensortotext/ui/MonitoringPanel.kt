package com.example.nll_sensortotext.ui

import android.hardware.Sensor
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.nll_sensortotext.model.LoggingState
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.monitoring.PLOT_SECONDS
import com.example.nll_sensortotext.monitoring.PLOT_WINDOW_NS
import com.example.nll_sensortotext.monitoring.PlotFrame
import com.example.nll_sensortotext.monitoring.RadioDevice
import com.example.nll_sensortotext.monitoring.RadioKind
import kotlin.math.round

private enum class Signal(
    val label: String, val yLabel: String, val low: Float, val high: Float,
    val axes: String, val type: Int? = null, val radio: RadioKind? = null
) {
    ACC("가속도계", "가속도 (m/s²)", -20f, 20f, "XYZ", Sensor.TYPE_ACCELEROMETER),
    GYRO("자이로스코프", "각속도 (rad/s)", -10f, 10f, "XYZ", Sensor.TYPE_GYROSCOPE),
    MAG("자기장 센서", "자기장 (µT)", -100f, 100f, "XYZ", Sensor.TYPE_MAGNETIC_FIELD),
    ROTATION("게임 회전 벡터", "회전 벡터 성분 (무단위)", -1f, 1f, "XYZW", Sensor.TYPE_GAME_ROTATION_VECTOR),
    PRESSURE("기압 센서", "기압 (hPa)", -5f, 5f, "P", Sensor.TYPE_PRESSURE),
    BLE("BLE", "RSSI (dBm)", -120f, 0f, "", radio = RadioKind.BLE),
    WIFI("Wi-Fi", "RSSI (dBm)", -120f, 0f, "", radio = RadioKind.WIFI);

    fun enabled(state: LoggingState) = when (this) {
        BLE -> state.bleEnabled
        WIFI -> state.wifiEnabled
        else -> type in state.enabledSensorTypes
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MonitoringPanel(state: LoggingState, tick: Int) {
    val choices = Signal.entries.filter { it.enabled(state) }
    if (choices.isEmpty()) {
        Text("표시할 센서 또는 무선 신호가 없습니다.")
        return
    }
    DisposableEffect(Unit) {
        val panel = MonitoringStore.openPanel()
        onDispose { panel.close() }
    }
    var preferred by rememberSaveable { mutableStateOf(Signal.ACC) }
    val signal = preferred.takeIf { it in choices } ?: choices.first()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { item ->
            FilterChip(selected = signal == item, onClick = { preferred = item }, label = { Text(item.label) })
        }
    }
    val now = remember(tick) { SystemClock.elapsedRealtimeNanos() }
    val selections = remember { mutableStateMapOf<RadioKind, String>() }
    val radio = signal.radio
    val frame = if (radio == null) {
        remember(signal, now) { MonitoringStore.sensorFrame(requireNotNull(signal.type), now) }
    } else {
        val devices = remember(radio, now) { MonitoringStore.radioDevices(radio) }
        val device = devices.find { it.address == selections[radio] } ?: devices.firstOrNull()
        LaunchedEffect(radio, device?.address) {
            if (device != null) selections[radio] = device.address
        }
        RadioPicker(radio, devices, device) { selections[radio] = it.address }
        remember(radio, device?.address, now) { MonitoringStore.radioFrame(radio, device?.address, now) }
    }
    Spacer(Modifier.height(10.dp))
    Waveform(signal, frame, now)
    if (radio == null) {
        val values = frame.latest?.values?.take(signal.axes.length)?.joinToString(", ") { "%.4f".format(it) }
        StatusLine("현재 값", values ?: "데이터 대기 중")
        val rate = remember(signal, now) { MonitoringStore.observedRate(requireNotNull(signal.type)) }
        StatusLine("실측 콜백 주기", "%.2f Hz".format(rate))
    } else {
        val latest = frame.latest
        val value = latest?.let {
            val age = (now - it.timestampNs).coerceAtLeast(0L) / 1_000_000_000.0
            "%d dBm · %.1f초 전".format(it.values.first().toInt(), age)
        }
        StatusLine("마지막 관측", value ?: "데이터 대기 중")
    }
}

private fun RadioDevice.label() = if (name.isBlank()) address else "$name · $address"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadioPicker(
    kind: RadioKind, devices: List<RadioDevice>, selected: RadioDevice?, onSelect: (RadioDevice) -> Unit
) {
    var expanded by remember(kind) { mutableStateOf(false) }
    val label = if (kind == RadioKind.BLE) "BLE 기기" else "Wi-Fi AP"
    ExposedDropdownMenuBox(expanded, onExpandedChange = { expanded = it && devices.isNotEmpty() }) {
        OutlinedTextField(
            value = selected?.label() ?: "첫 관측 대기 중", onValueChange = {}, readOnly = true,
            label = { Text(label) }, singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            devices.forEach { device ->
                DropdownMenuItem(text = { Text(device.label()) }, onClick = {
                    onSelect(device)
                    expanded = false
                })
            }
        }
    }
}

@Composable
private fun Waveform(signal: Signal, frame: PlotFrame, nowNs: Long) {
    val scheme = MaterialTheme.colorScheme
    val series = listOf(scheme.primary, Color(0xFFDC792F), Color(0xFF279783), Color(0xFFAE68B9))
    val tickStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val center = if (signal == Signal.PRESSURE) round(frame.firstValue ?: 1013f) else 0f
    val low = center + signal.low
    val high = center + signal.high
    val yLabels = remember(low, high, measurer, tickStyle) {
        (0..4).map { i ->
            val value = high - (high - low) * i / 4
            measurer.measure(if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString(), tickStyle)
        }
    }
    val xLabels = remember(measurer, tickStyle) {
        (-PLOT_SECONDS..0 step 2).map { measurer.measure(it.toString(), tickStyle) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(signal.yLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        if (signal.axes.length > 1) signal.axes.forEachIndexed { i, axis ->
            Text(axis.toString(), style = MaterialTheme.typography.labelMedium, color = series[i])
        }
    }
    Canvas(Modifier.fillMaxWidth().height(190.dp)) {
        val left = yLabels.maxOf { it.size.width } + 6.dp.toPx()
        val top = yLabels.first().size.height / 2f + 2.dp.toPx()
        val right = size.width - xLabels.last().size.width / 2f - 2.dp.toPx()
        val bottom = size.height - xLabels.maxOf { it.size.height } - 6.dp.toPx()
        if (right <= left || bottom <= top) return@Canvas
        val width = right - left
        val height = bottom - top
        drawRect(scheme.surfaceVariant.copy(alpha = .3f), Offset(left, top), Size(width, height))
        yLabels.forEachIndexed { i, label ->
            val y = top + height * i / yLabels.lastIndex
            drawLine(scheme.outlineVariant, Offset(left, y), Offset(right, y), 1.dp.toPx())
            drawText(label, topLeft = Offset(left - 4.dp.toPx() - label.size.width, y - label.size.height / 2f))
        }
        xLabels.forEachIndexed { i, label ->
            val x = left + width * i / xLabels.lastIndex
            drawLine(scheme.outlineVariant, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
            drawText(label, topLeft = Offset(x - label.size.width / 2f, bottom + 3.dp.toPx()))
        }
        clipRect(left, top, right, bottom) {
            val windowStart = nowNs - PLOT_WINDOW_NS
            fun x(time: Long) = left + width * ((time - windowStart).toDouble() / PLOT_WINDOW_NS).toFloat()
            fun y(value: Float) = bottom - height * ((value - low) / (high - low))
            if (signal.radio != null) {
                for (point in frame.points) {
                    drawCircle(series[0], 2.6.dp.toPx(), Offset(x(point.timestampNs), y(point.values[0])))
                }
            } else {
                repeat(signal.axes.length) { axis ->
                    val path = Path()
                    var connected = false
                    for (point in frame.points) {
                        val value = point.values.getOrNull(axis)
                        if (value == null || !value.isFinite()) {
                            connected = false
                            continue
                        }
                        val px = x(point.timestampNs)
                        val py = y(value)
                        if (connected) path.lineTo(px, py) else {
                            path.moveTo(px, py)
                            drawCircle(series[axis], 1.dp.toPx(), Offset(px, py))
                        }
                        connected = true
                    }
                    drawPath(path, series[axis], style = Stroke(width = 1.4.dp.toPx()))
                }
            }
        }
    }
    Text("현재 기준 시간 (초)", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
}
