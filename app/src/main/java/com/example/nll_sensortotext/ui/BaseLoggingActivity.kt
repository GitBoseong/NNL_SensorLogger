package com.example.nll_sensortotext.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.nll_sensortotext.logging.LoggingService
import com.example.nll_sensortotext.model.DEFAULT_SAMPLING_RATE_HZ
import com.example.nll_sensortotext.model.GnssOptions
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.model.LoggingState
import com.example.nll_sensortotext.model.MAX_SAMPLING_RATE_HZ
import com.example.nll_sensortotext.model.SensorReading
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.ui.theme.NLL_SensorToTextTheme
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min

abstract class BaseLoggingActivity : ComponentActivity() {
    protected abstract val monitoringMode: Boolean
    private var pendingConfig: LoggingConfig? = null
    private val permissionMessage = mutableStateOf<String?>(null)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val original = pendingConfig ?: return@registerForActivityResult
        pendingConfig = null
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            !isGranted(Manifest.permission.WRITE_EXTERNAL_STORAGE, grants)
        ) {
            permissionMessage.value = "이 Android 버전에서 다운로드 폴더에 CSV를 만들려면 저장소 권한이 필요하다."
            return@registerForActivityResult
        }
        val fineLocationGranted = isGranted(Manifest.permission.ACCESS_FINE_LOCATION, grants)
        val coarseLocationGranted = isGranted(Manifest.permission.ACCESS_COARSE_LOCATION, grants)
        val locationGranted = fineLocationGranted || coarseLocationGranted
        val bleGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (isGranted(Manifest.permission.BLUETOOTH_SCAN, grants) && isGranted(Manifest.permission.BLUETOOTH_CONNECT, grants))
        val nearbyWifiGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            isGranted(Manifest.permission.NEARBY_WIFI_DEVICES, grants)
        val adjusted = original.copy(
            gnssEnabled = original.gnssEnabled && locationGranted,
            bleEnabled = original.bleEnabled && bleGranted && fineLocationGranted,
            wifiEnabled = original.wifiEnabled && fineLocationGranted && nearbyWifiGranted
        )
        val disabled = buildList {
            if (original.gnssEnabled && !adjusted.gnssEnabled) add("GPS")
            if (original.bleEnabled && !adjusted.bleEnabled) add("BLE")
            if (original.wifiEnabled && !adjusted.wifiEnabled) add("Wi-Fi")
        }
        permissionMessage.value = disabled.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " 기능이 권한 거부로 꺼졌다.")
            ?: if (original.gnssEnabled && coarseLocationGranted && !fineLocationGranted) {
                "대략적인 네트워크 위치를 사용한다. GPS 위치를 받으려면 정확한 위치 권한을 허용해야 한다."
            } else null
        launchService(adjusted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(SensorManager::class.java)
        val allSensors = manager.getSensorList(Sensor.TYPE_ALL).distinctBy { it.type }.sortedBy { it.name }
        setContent {
            NLL_SensorToTextTheme {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                    LoggerScreen(
                        monitoringMode = monitoringMode,
                        allSensors = allSensors,
                        permissionMessage = permissionMessage.value,
                        onStart = ::requestPermissionsAndStart,
                        onStop = ::stopService
                    )
                }
            }
        }
    }

    private fun requestPermissionsAndStart(config: LoggingConfig) {
        val permissions = buildList {
            if (config.gnssEnabled || config.wifiEnabled || config.bleEnabled) {
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (config.bleEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (config.wifiEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.distinct()
        val missing = permissions.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) launchService(config) else {
            pendingConfig = config
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun launchService(config: LoggingConfig) {
        val intent = Intent(this, LoggingService::class.java)
            .setAction(LoggingService.ACTION_START)
            .putExtra(LoggingService.EXTRA_CONFIG, config)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopService() {
        startService(Intent(this, LoggingService::class.java).setAction(LoggingService.ACTION_STOP))
    }

    private fun isGranted(permission: String, result: Map<String, Boolean>): Boolean =
        result[permission] ?: (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED)
}

private data class SensorOption(val type: Int, val name: String, val description: String)

private val defaultSensorTypes = listOf(
    SensorOption(Sensor.TYPE_ACCELEROMETER, "가속도계", "중력을 포함한 X·Y·Z축 가속도"),
    SensorOption(Sensor.TYPE_GYROSCOPE, "자이로스코프", "X·Y·Z축 회전 속도"),
    SensorOption(Sensor.TYPE_MAGNETIC_FIELD, "자기장 센서", "X·Y·Z축 주변 자기장 세기"),
    SensorOption(Sensor.TYPE_GAME_ROTATION_VECTOR, "게임 회전 벡터", "자기장 보정 없이 계산한 기기 방향"),
    SensorOption(Sensor.TYPE_PRESSURE, "기압 센서", "대기압을 이용한 고도 변화 추정")
)

private fun sensorMeaning(type: Int): String = when (type) {
    Sensor.TYPE_GRAVITY -> "중력 성분만 분리한 X·Y·Z축 가속도"
    Sensor.TYPE_LINEAR_ACCELERATION -> "중력을 제거한 기기의 선형 가속도"
    Sensor.TYPE_ROTATION_VECTOR -> "자기장 보정을 포함한 기기의 절대 방향"
    Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> "가속도계와 자기장으로 계산한 저전력 방향"
    Sensor.TYPE_ACCELEROMETER_UNCALIBRATED -> "바이어스 보정 전 가속도와 예상 바이어스"
    Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> "바이어스 보정 전 회전 속도와 예상 바이어스"
    Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> "보정 전 자기장과 예상 하드아이언 바이어스"
    Sensor.TYPE_LIGHT -> "주변 밝기(lux)"
    Sensor.TYPE_PROXIMITY -> "물체가 화면 가까이에 있는지 측정"
    Sensor.TYPE_RELATIVE_HUMIDITY -> "주변 상대 습도(%)"
    Sensor.TYPE_AMBIENT_TEMPERATURE -> "주변 공기 온도(℃)"
    Sensor.TYPE_STEP_COUNTER -> "재부팅 이후 누적 걸음 수"
    Sensor.TYPE_STEP_DETECTOR -> "걸음을 감지할 때마다 발생하는 이벤트"
    Sensor.TYPE_SIGNIFICANT_MOTION -> "기기의 큰 움직임을 한 번 감지하는 트리거"
    Sensor.TYPE_HEART_RATE -> "심박수(bpm)"
    Sensor.TYPE_POSE_6DOF -> "기기의 3차원 위치와 회전 자세"
    Sensor.TYPE_STATIONARY_DETECT -> "기기가 정지 상태인지 감지"
    Sensor.TYPE_MOTION_DETECT -> "기기가 움직이기 시작했는지 감지"
    else -> "제조사가 제공하는 추가 센서 값"
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun LoggerScreen(
    monitoringMode: Boolean,
    allSensors: List<Sensor>,
    permissionMessage: String?,
    onStart: (LoggingConfig) -> Unit,
    onStop: () -> Unit
) {
    val state by MonitoringStore.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var sessionName by remember { mutableStateOf("측정") }
    val availableTypes = remember(allSensors) { allSensors.map { it.type }.toSet() }
    var selectedDefaults by remember { mutableStateOf(defaultSensorTypes.map { it.type }.filter { it in availableTypes }.toSet()) }
    var selectedOthers by remember { mutableStateOf(emptySet<Int>()) }
    var presetRate by rememberSaveable { mutableStateOf<Int?>(DEFAULT_SAMPLING_RATE_HZ) }
    var customRateText by rememberSaveable { mutableStateOf("80") }
    var rateMenuExpanded by remember { mutableStateOf(false) }
    var gnss by remember { mutableStateOf(context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)) }
    var ble by remember { mutableStateOf(false) }
    var bleTjOnly by remember { mutableStateOf(false) }
    var wifi by remember { mutableStateOf(false) }
    var keepScreenOn by remember { mutableStateOf(true) }
    var gnssExpanded by remember { mutableStateOf(false) }
    var gnssOptions by remember { mutableStateOf(GnssOptions()) }
    var otherDialog by remember { mutableStateOf(false) }
    val bleAvailable = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) }
    val wifiAvailable = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI) }
    val actualRate = presetRate ?: customRateText.toIntOrNull()?.takeIf { it in 1..MAX_SAMPLING_RATE_HZ }

    KeepScreenOn(enabled = if (state.isRecording) state.keepScreenOn else keepScreenOn)

    if (state.isRecording) {
        RecordingScreen(state, monitoringMode, allSensors, onStop)
    } else {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("NNL 센서 로거", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                if (monitoringMode) "로깅 + 실시간 확인" else "PDR + RF 데이터 로거",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Text(
                "센서·GPS·RSSI를 하나의 CSV에 기록",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                value = sessionName,
                onValueChange = { sessionName = it },
                label = { Text("측정 이름") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(14.dp))
            ConfigCard("센서", "선택한 센서의 최신 값을 고정 주기 CSV 행에 기록한다.") {
                defaultSensorTypes.forEach { option ->
                    val available = option.type in availableTypes
                    ToggleRow(
                        label = option.name,
                        checked = option.type in selectedDefaults,
                        enabled = available,
                        detail = if (available) option.description else "이 기기에서 지원하지 않음",
                        onChange = { checked -> selectedDefaults = if (checked) selectedDefaults + option.type else selectedDefaults - option.type }
                    )
                }
                OutlinedButton(onClick = { otherDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("추가 센서 · ${selectedOthers.size}개 선택")
                }
            }
            Spacer(Modifier.height(12.dp))
            ConfigCard("CSV 기록 주기", "기본 50 Hz에서는 20ms마다 한 행을 기록한다.") {
                ExposedDropdownMenuBox(
                    expanded = rateMenuExpanded,
                    onExpandedChange = { rateMenuExpanded = it }
                ) {
                    OutlinedTextField(
                        value = presetRate?.let { "$it Hz" } ?: "직접 입력",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = rateMenuExpanded) },
                        modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = rateMenuExpanded,
                        onDismissRequest = { rateMenuExpanded = false }
                    ) {
                        listOf(10, 25, DEFAULT_SAMPLING_RATE_HZ, 100, MAX_SAMPLING_RATE_HZ).forEach { preset ->
                            DropdownMenuItem(
                                text = { Text("$preset Hz") },
                                onClick = {
                                    presetRate = preset
                                    rateMenuExpanded = false
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("직접 입력") },
                            onClick = {
                                presetRate = null
                                rateMenuExpanded = false
                            }
                        )
                    }
                }
                if (presetRate == null) {
                    OutlinedTextField(
                        value = customRateText,
                        onValueChange = { customRateText = it.filter(Char::isDigit) },
                        label = { Text("사용자 지정 주기 · 1~$MAX_SAMPLING_RATE_HZ Hz") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        isError = actualRate == null
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            ConfigCard("GPS", "위도·경도·고도를 1Hz로 기록한다.") {
                ToggleRow("GPS 사용", gnss, context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS), onChange = { gnss = it })
                TextButton(onClick = { gnssExpanded = !gnssExpanded }, enabled = gnss) { Text(if (gnssExpanded) "고급 항목 숨기기" else "고급 항목") }
                if (gnssExpanded && gnss) {
                    ToggleRow("수평 정확도", gnssOptions.accuracy, detail = "위치의 예상 오차 반경(m)", onChange = { gnssOptions = gnssOptions.copy(accuracy = it) })
                    ToggleRow("이동 속도", gnssOptions.speed, detail = "기기의 지면 기준 속도(m/s)", onChange = { gnssOptions = gnssOptions.copy(speed = it) })
                    ToggleRow("이동 방위", gnssOptions.bearing, detail = "진북 기준 이동 방향(도)", onChange = { gnssOptions = gnssOptions.copy(bearing = it) })
                    ToggleRow("수직 정확도", gnssOptions.verticalAccuracy, detail = "고도의 예상 오차(m)", onChange = { gnssOptions = gnssOptions.copy(verticalAccuracy = it) })
                    ToggleRow("속도 정확도", gnssOptions.speedAccuracy, detail = "속도의 예상 오차(m/s)", onChange = { gnssOptions = gnssOptions.copy(speedAccuracy = it) })
                    ToggleRow("방위 정확도", gnssOptions.bearingAccuracy, detail = "이동 방위의 예상 오차(도)", onChange = { gnssOptions = gnssOptions.copy(bearingAccuracy = it) })
                    ToggleRow("위성 수", gnssOptions.satelliteInfo, detail = "현재 관측한 GNSS 위성 개수", onChange = { gnssOptions = gnssOptions.copy(satelliteInfo = it) })
                }
            }
            Spacer(Modifier.height(12.dp))
            ConfigCard("무선 신호", "기기별 열에는 RSSI 값만 기록한다.") {
                ToggleRow("BLE 광고 수신", ble, bleAvailable, if (bleAvailable) "ScanResult 한 건을 CSV 한 행에 순서대로 기록" else "이 기기에서 지원하지 않음", onChange = { ble = it })
                ToggleRow("TJ 비콘만 수집", bleTjOnly, ble, "이름이 TJ로 시작하는 BLE 기기만 기록", onChange = { bleTjOnly = it })
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                ToggleRow("Wi-Fi 스캔", wifi, wifiAvailable, if (wifiAvailable) "AP마다 하나의 RSSI 열 추가" else "이 기기에서 지원하지 않음", onChange = { wifi = it })
            }
            Spacer(Modifier.height(12.dp))
            ConfigCard("화면", "백그라운드 로깅 동작에는 영향을 주지 않는다.") {
                ToggleRow("로깅 중 화면 켜기", keepScreenOn, onChange = { keepScreenOn = it })
            }
            permissionMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
            Button(
                onClick = {
                    actualRate?.let {
                        onStart(
                            LoggingConfig(
                                sessionName = sessionName,
                                enabledSensorTypes = selectedDefaults + selectedOthers,
                                otherSensorTypes = selectedOthers,
                                samplingRateHz = it,
                                gnssEnabled = gnss,
                                gnssOptions = gnssOptions,
                                bleEnabled = ble,
                                bleTjOnly = ble && bleTjOnly,
                                wifiEnabled = wifi,
                                keepScreenOn = keepScreenOn,
                                monitoringEnabled = monitoringMode
                            )
                        )
                    }
                },
                enabled = actualRate != null && (selectedDefaults.isNotEmpty() || selectedOthers.isNotEmpty() || gnss || ble || wifi),
                modifier = Modifier.fillMaxWidth().height(54.dp).padding(top = 2.dp)
            ) { Text("로깅 시작") }
            Spacer(Modifier.height(30.dp))
        }
    }

    if (otherDialog) {
        val otherSensors = allSensors.filter { sensor -> defaultSensorTypes.none { it.type == sensor.type } }
        AlertDialog(
            onDismissRequest = { otherDialog = false },
            title = { Text("추가 센서 선택") },
            text = {
                Column(Modifier.height(420.dp).verticalScroll(rememberScrollState())) {
                    if (otherSensors.isEmpty()) Text("사용 가능한 추가 센서가 없다.")
                    otherSensors.forEach { sensor ->
                        ToggleRow(
                            label = sensor.name,
                            detail = "${sensorMeaning(sensor.type)}\n유형 ${sensor.type} · ${sensor.vendor}",
                            checked = sensor.type in selectedOthers,
                            onChange = { checked -> selectedOthers = if (checked) selectedOthers + sensor.type else selectedOthers - sensor.type }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { otherDialog = false }) { Text("완료") } }
        )
    }
}

@Composable
private fun RecordingScreen(state: LoggingState, monitoringMode: Boolean, allSensors: List<Sensor>, onStop: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) { delay(100); tick++ }
    }
    val elapsedSeconds = (System.currentTimeMillis() - state.startedAtMs).coerceAtLeast(0L) / 1_000L
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (state.loggingStarted) "로깅 세션" else "입력 준비 확인",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            if (state.loggingStarted) "기록 중" else "센서 준비 중",
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        Text(
            if (state.loggingStarted) state.fileName else "GPS와 선택한 모든 센서가 준비되면 CSV 기록을 시작한다.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(18.dp)) {
                if (!state.loggingStarted) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(14.dp))
                    Text("첫 유효 데이터를 기다리는 중", style = MaterialTheme.typography.titleMedium)
                    Text(
                        state.readinessStatus,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    StatusLine("GPS", if (!state.gnssEnabled) "선택 안 함" else if (state.gnssReady) "준비됨" else "위치 대기 중")
                    StatusLine("센서", "${state.readySensorTypes.size} / ${state.enabledSensorTypes.size} 준비")
                    StatusLine("대기 시간", formatElapsed(elapsedSeconds))
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                } else {
                    StatusLine("경과 시간", formatElapsed(elapsedSeconds))
                }
                StatusLine("CSV 기록 주기", "${state.requestedRateHz} Hz")
                if (state.loggingStarted) {
                    StatusLine("실측 CSV 주기", "%.2f Hz".format(state.csvLoggingRateHz))
                    StatusLine("최근 1초 행 수", state.csvRowsLastSecond.toString())
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                StatusLine("GPS", onOff(state.gnssEnabled))
                StatusLine("GPS 상태", state.gnssStatus)
                StatusLine("BLE", onOff(state.bleEnabled))
                if (state.bleEnabled) StatusLine("TJ 비콘 필터", onOff(state.bleTjOnly))
                StatusLine("Wi-Fi", onOff(state.wifiEnabled))
                StatusLine("전체 행 수", "%,d".format(state.recordCount))
                StatusLine("파일 크기", formatBytes(state.fileSizeBytes))
                StatusLine("저장 위치", state.fileLocation)
            }
        }
        state.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (monitoringMode) {
            Spacer(Modifier.height(12.dp))
            ConfigCard("실시간 모니터", "그래프 표시는 CSV 생성과 독립적으로 동작한다.") {
                MonitoringPanel(allSensors, state.enabledSensorTypes, tick)
            }
            Spacer(Modifier.height(12.dp))
            ConfigCard("입력 상태", "가장 최근에 수신된 데이터") { RadioAndGnssStatus(state) }
        }
        Button(
            onClick = onStop,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().height(54.dp).padding(top = 2.dp)
        ) {
            Text(if (state.loggingStarted) "중지하고 저장" else "취소")
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun MonitoringPanel(allSensors: List<Sensor>, enabledTypes: Set<Int>, tick: Int) {
    val candidates = defaultSensorTypes.filter { option -> option.type in enabledTypes && allSensors.any { it.type == option.type } }
    var selectedType by remember { mutableIntStateOf(candidates.firstOrNull()?.type ?: Sensor.TYPE_ACCELEROMETER) }
    val samples = remember(tick, selectedType) { MonitoringStore.samples(selectedType, 2_000) }
    val latest = remember(tick, selectedType) { MonitoringStore.latest(selectedType) }
    val observed = remember(tick, selectedType) { MonitoringStore.observedRate(selectedType) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        candidates.forEach { option ->
            FilterChip(selected = selectedType == option.type, onClick = { selectedType = option.type }, label = { Text(option.name) })
        }
    }
    Spacer(Modifier.height(12.dp))
    Waveform(samples)
    Text("현재 값: ${latest?.values?.joinToString(prefix = "[", postfix = "]") { "%.4f".format(it) } ?: "데이터 대기 중"}")
    StatusLine("실측 콜백 주기", "%.2f Hz".format(observed))
}

@Composable
private fun Waveform(samples: List<SensorReading>) {
    val colors = listOf(Color(0xFFE53935), Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFF8E24AA))
    val background = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    Canvas(Modifier.fillMaxWidth().height(220.dp)) {
        drawRect(background)
        if (samples.size < 2) return@Canvas
        val axes = min(4, samples.maxOf { it.values.size })
        repeat(axes) { axis ->
            val values = samples.mapNotNull { it.values.getOrNull(axis) }
            if (values.size < 2) return@repeat
            val low = values.minOrNull() ?: 0f
            val high = values.maxOrNull() ?: 0f
            val span = max(0.000001f, high - low)
            for (index in 1 until values.size) {
                val x1 = size.width * (index - 1) / (values.size - 1)
                val x2 = size.width * index / (values.size - 1)
                val y1 = size.height - size.height * (values[index - 1] - low) / span
                val y2 = size.height - size.height * (values[index] - low) / span
                drawLine(colors[axis], Offset(x1, y1), Offset(x2, y2), strokeWidth = 2f, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun RadioAndGnssStatus(state: LoggingState) {
    state.gnssReading?.let { reading ->
        SectionTitle("GPS 상태")
        StatusLine("위도", "%.7f".format(reading.latitude))
        StatusLine("경도", "%.7f".format(reading.longitude))
        StatusLine("고도", reading.altitude?.let { "%.2f m".format(it) } ?: "—")
        StatusLine("정확도", reading.accuracy?.let { "%.2f m".format(it) } ?: "—")
    }
    if (state.bleEnabled) {
        SectionTitle("BLE 상태")
        StatusLine("감지한 기기", state.bleDetectedDevices.toString())
        StatusLine("광고 수신 건수", state.bleRecordCount.toString())
        StatusLine("최근 RSSI", state.latestBleRssi?.let { "$it dBm" } ?: "—")
    }
    if (state.wifiEnabled) {
        SectionTitle("Wi-Fi 상태")
        StatusLine("감지한 AP", state.wifiDetectedAps.toString())
        StatusLine("스캔 기록 수", state.wifiRecordCount.toString())
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    detail: String? = null,
    onChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun ConfigCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
            }
            content()
        }
    }
}

@Composable
private fun SectionTitle(value: String) {
    Spacer(Modifier.height(10.dp))
    Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(value)
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(enabled) {
        val window = (context as? ComponentActivity)?.window
        if (enabled) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

private fun formatElapsed(seconds: Long): String = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
private fun onOff(value: Boolean) = if (value) "켜짐" else "꺼짐"
