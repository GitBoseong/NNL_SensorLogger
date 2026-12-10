package com.example.nll_sensortotext.logging

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.example.nll_sensortotext.MainActivity
import com.example.nll_sensortotext.R
import com.example.nll_sensortotext.model.LoggingConfig
import com.example.nll_sensortotext.model.MAX_SAMPLING_RATE_HZ
import com.example.nll_sensortotext.model.LoggingState
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.storage.sensorCsvWriter
import com.example.nll_sensortotext.storage.CsvWriter
import com.example.nll_sensortotext.storage.SessionNames
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LoggingService : Service() {
    companion object {
        const val ACTION_START = "com.example.nll_sensortotext.START"
        const val ACTION_STOP = "com.example.nll_sensortotext.STOP"
        const val EXTRA_CONFIG = "logging_config"
        private const val CHANNEL_ID = "logging_session"
        private const val NOTIFICATION_ID = 1001
    }

    private val handler = Handler(Looper.getMainLooper())
    private var config: LoggingConfig? = null
    private var latestData: LatestDataStore? = null
    private var csvWriter: CsvWriter<Map<String, Any?>>? = null
    private var stopReason: String? = null
    private var fixedRateLogger: FixedRateLogger? = null
    private var sensorLogger: SensorLogger? = null
    private var gnssLogger: GnssLogger? = null
    private var bleLogger: BleLogger? = null
    private var wifiLogger: WifiLogger? = null
    private var readinessTracker: SourceReadinessTracker? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var stopping = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!MonitoringStore.state.value.isRecording) return
            updateNotification()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSession()
            ACTION_START -> {
                if (!MonitoringStore.state.value.isRecording) {
                    intent.readConfig()?.let(::startSession)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startSession(input: LoggingConfig) {
        val requestedConfig = input.copy(samplingRateHz = input.samplingRateHz.coerceIn(1, MAX_SAMPLING_RATE_HZ))
        stopping = false
        stopReason = null
        config = requestedConfig
        val preparingAt = System.currentTimeMillis()
        val tracker = SourceReadinessTracker(
            requiredSensorTypes = requestedConfig.enabledSensorTypes,
            gnssRequired = requestedConfig.gnssEnabled
        )
        readinessTracker = tracker
        val readiness = tracker.snapshot()
        val initial = LoggingState(
            isRecording = true,
            loggingStarted = false,
            startedAtMs = preparingAt,
            fileLocation = "다운로드 폴더 (센서 준비 후 생성)",
            requestedRateHz = requestedConfig.samplingRateHz,
            gnssEnabled = requestedConfig.gnssEnabled,
            gnssStatus = if (requestedConfig.gnssEnabled) "GPS 위치 대기 중" else "꺼짐",
            bleEnabled = requestedConfig.bleEnabled,
            bleTjOnly = requestedConfig.bleTjOnly,
            wifiEnabled = requestedConfig.wifiEnabled,
            keepScreenOn = requestedConfig.keepScreenOn,
            enabledSensorTypes = requestedConfig.enabledSensorTypes,
            readySensorTypes = readiness.readySensorTypes,
            gnssReady = readiness.gnssReady,
            readinessStatus = readinessStatus(readiness)
        )
        MonitoringStore.begin(initial, requestedConfig.monitoringEnabled)
        startAsForeground(requestedConfig)
        acquireWakeLock()

        val data = LatestDataStore()
        latestData = data

        val sensors = SensorLogger(this, requestedConfig, data) { type ->
            tracker.markSensorReady(type)?.let {
                handler.post {
                    if (readinessTracker === tracker) onReadinessChanged(tracker.snapshot())
                }
            }
        }
        sensorLogger = sensors
        val registered = runCatching { sensors.start() }.getOrElse {
            stopSession("센서 오류: ${it.message ?: it.javaClass.simpleName}")
            return
        }
        val missing = requestedConfig.enabledSensorTypes - registered
        if (missing.isNotEmpty()) {
            stopSession("선택한 센서를 등록할 수 없음: ${missing.sorted().joinToString()}")
            return
        }
        if (requestedConfig.gnssEnabled) {
            val gnss = GnssLogger(this, requestedConfig.gnssOptions, data) {
                tracker.markGnssReady()?.let {
                    handler.post {
                        if (readinessTracker === tracker) onReadinessChanged(tracker.snapshot())
                    }
                }
            }
            gnssLogger = gnss
            val active = runCatching { gnss.start() }.getOrElse {
                stopSession("GPS 오류: ${it.message ?: it.javaClass.simpleName}")
                return
            }
            if (!active) {
                stopSession("GPS가 필요하지만 사용할 수 있는 위치 공급자가 없다.")
                return
            }
        }
        if (requestedConfig.bleEnabled) {
            bleLogger = BleLogger(this, data, requestedConfig.bleTjOnly).also { logger ->
                val active = runCatching { logger.start() }.getOrElse { reportFeatureError("BLE", it); false }
                if (!active) MonitoringStore.update { it.copy(bleEnabled = false) }
            }
        }
        handler.post(ticker)
        onReadinessChanged(tracker.snapshot())
    }

    private fun onReadinessChanged(readiness: SourceReadiness) {
        if (stopping || !MonitoringStore.state.value.isRecording) return
        MonitoringStore.update {
            it.copy(
                readySensorTypes = readiness.readySensorTypes,
                gnssReady = readiness.gnssReady,
                readinessStatus = readinessStatus(readiness)
            )
        }
        updateNotification()
        if (readiness.allReady) beginFixedRateLogging()
    }

    private fun beginFixedRateLogging() {
        if (stopping || fixedRateLogger != null || csvWriter != null) return
        val activeConfig = config ?: return
        val data = latestData ?: return
        val startedAt = System.currentTimeMillis()
        if (activeConfig.wifiEnabled) {
            wifiLogger = WifiLogger(this, data).also { logger ->
                val active = runCatching { logger.start() }.getOrElse { reportFeatureError("Wi-Fi", it); false }
                if (!active) MonitoringStore.update { it.copy(wifiEnabled = false) }
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date(startedAt))
        val fileName = "${stamp}_${SessionNames.sanitize(activeConfig.sessionName)}.csv"
        val writer = sensorCsvWriter(
            context = this,
            fileName = fileName,
            config = activeConfig,
            onProgress = { count, size -> MonitoringStore.update { it.copy(recordCount = count, fileSizeBytes = size) } },
            onFinished = { result ->
                handler.post {
                    csvWriter = null
                    val failure = result.exceptionOrNull()
                    if (!stopping) stopSession("CSV 저장 오류 · ${failure?.message}")
                    else finishSession(result.getOrNull(), failure?.let { "CSV 저장 오류 · ${it.message}" } ?: stopReason)
                }
            }
        )
        csvWriter = writer
        fixedRateLogger = FixedRateLogger(activeConfig, data, writer).also { it.start() }
        MonitoringStore.update {
            it.copy(
                loggingStarted = true,
                startedAtMs = startedAt,
                fileName = writer.fileName,
                fileLocation = "Downloads/${writer.fileName}",
                readinessStatus = "선택한 모든 입력 준비 완료"
            )
        }
        updateNotification()
        Toast.makeText(this, "모든 센서 준비 완료 · 로깅 시작", Toast.LENGTH_SHORT).show()
    }

    private fun stopSession(error: String? = null) {
        if (stopping) return
        stopping = true
        stopReason = error
        handler.removeCallbacks(ticker)
        runCatching { fixedRateLogger?.stop() }
        runCatching { sensorLogger?.stop() }
        runCatching { gnssLogger?.stop() }
        runCatching { bleLogger?.stop() }
        runCatching { wifiLogger?.stop() }
        val writer = csvWriter
        if (writer != null) writer.close() else finishSession(null, error)
    }

    private fun finishSession(fileName: String?, error: String?) {
        releaseWakeLock()
        sensorLogger = null
        fixedRateLogger = null
        latestData = null
        gnssLogger = null
        bleLogger = null
        wifiLogger = null
        readinessTracker = null
        csvWriter = null
        config = null
        MonitoringStore.finish(error)
        stopForeground(STOP_FOREGROUND_REMOVE)

        if (error != null) Toast.makeText(applicationContext, error, Toast.LENGTH_LONG).show()
        else if (fileName != null) {
            MonitoringStore.update { it.copy(fileName = fileName, fileLocation = "Downloads/$fileName") }
            Toast.makeText(applicationContext, "저장 완료 · Download/$fileName", Toast.LENGTH_LONG).show()
        }

        stopSelf()
    }

    override fun onDestroy() {
        if (MonitoringStore.state.value.isRecording) stopSession("로깅 서비스가 중지됨")
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startAsForeground(config: LoggingConfig) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = 0
            if (config.gnssEnabled) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (config.bleEnabled || config.wifiEnabled)) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            if (types != 0) startForeground(NOTIFICATION_ID, notification, types)
            else startForeground(NOTIFICATION_ID, notification)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): android.app.Notification {
        val state = MonitoringStore.state.value
        val elapsed = ((System.currentTimeMillis() - state.startedAtMs).coerceAtLeast(0L) / 1_000L)
        val stopIntent = Intent(this, LoggingService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPendingIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sensor)
            .setContentTitle("NNL 센서 로거")
            .setContentText(
                if (state.loggingStarted) {
                    "기록 중 ${formatElapsed(elapsed)} · ${state.requestedRateHz} Hz · GPS ${onOff(state.gnssEnabled)} · BLE ${onOff(state.bleEnabled)} · Wi-Fi ${onOff(state.wifiEnabled)}"
                } else {
                    "준비 중 · ${state.readinessStatus}"
                }
            )
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "중지", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "센서 로깅", NotificationManager.IMPORTANCE_LOW)
            channel.description = "센서 데이터 로깅 상태를 표시한다."
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    @android.annotation.SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:LoggingSession").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun reportFeatureError(feature: String, error: Throwable) {
        MonitoringStore.update { it.copy(lastError = "$feature: ${error.message ?: error.javaClass.simpleName}") }
    }

    @Suppress("DEPRECATION")
    private fun Intent.readConfig(): LoggingConfig? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getSerializableExtra(EXTRA_CONFIG, LoggingConfig::class.java)
    } else getSerializableExtra(EXTRA_CONFIG) as? LoggingConfig

    private fun onOff(value: Boolean) = if (value) "켜짐" else "꺼짐"

    private fun readinessStatus(readiness: SourceReadiness): String {
        val sensors = "센서 ${readiness.readySensorTypes.size}/${readiness.requiredSensorTypes.size}"
        return if (readiness.gnssRequired) {
            "GPS ${if (readiness.gnssReady) "준비" else "대기"} · $sensors"
        } else sensors
    }

    private fun formatElapsed(seconds: Long): String = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}
