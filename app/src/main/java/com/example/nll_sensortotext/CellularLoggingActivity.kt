package com.example.nll_sensortotext

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.*
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.nll_sensortotext.storage.CsvSchema
import com.example.nll_sensortotext.storage.CsvWriter
import com.example.nll_sensortotext.storage.cellularCsvWriter
import java.util.*
import java.util.concurrent.atomic.AtomicLong

open class CellularLoggingActivity : AppCompatActivity() {

    // Managers
    private lateinit var telephonyManager: TelephonyManager
    private lateinit var locationManager: LocationManager

    // UI Elements
    private lateinit var txtTitle: TextView
    private lateinit var txtStatus: TextView
    private lateinit var txtGpsStatus: TextView
    private lateinit var txtCellSummary: TextView
    private lateinit var txtLoggingStats: TextView
    private lateinit var txtNeighborHeader: TextView
    private lateinit var txtServingCell: TextView
    private lateinit var txtNeighborCells: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button

    // State Variables
    @Volatile private var currentLocation: Location? = null
    @Volatile private var latestCellInfos: List<CellInfo> = emptyList()
    @Volatile private var isLogging = false

    private var loggingStartTime = 0L
    private val totalLoggedObservations = AtomicLong(0L)

    // Rate Calculation
    private val updateTimestamps = LinkedList<Long>()
    @Volatile private var currentUpdateRate = 0.0

    private var csvWriter: CsvWriter<String>? = null

    // Handlers
    private val uiHandler = Handler(Looper.getMainLooper())
    private val PERMISSION_REQUEST_CODE = 1001
    private val requiredPermissions = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }.toTypedArray()

    // Telephony Callback Reference (Android 12+)
    private var telephonyCallback: Any? = null
    private var phoneStateListener: PhoneStateListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cellularlogging)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Initialize System Services
        telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        // Initialize Views
        txtTitle = findViewById(R.id.txtTitle)
        txtStatus = findViewById(R.id.txtStatus)
        txtGpsStatus = findViewById(R.id.txtGpsStatus)
        txtCellSummary = findViewById(R.id.txtCellSummary)
        txtLoggingStats = findViewById(R.id.txtLoggingStats)
        txtNeighborHeader = findViewById(R.id.txtNeighborHeader)
        txtServingCell = findViewById(R.id.txtServingCell)
        txtNeighborCells = findViewById(R.id.txtNeighborCells)
        btnStart = findViewById(R.id.btnStartLogging)
        btnStop = findViewById(R.id.btnStopLogging)

        btnStart.setOnClickListener { startLogging() }
        btnStop.setOnClickListener { stopLogging() }

        if (!hasAllPermissions()) {
            ActivityCompat.requestPermissions(this, requiredPermissions, PERMISSION_REQUEST_CODE)
        } else {
            initDataCollection()
        }
    }

    private fun hasAllPermissions(): Boolean {
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun initDataCollection() {
        initGps()
        registerTelephonyUpdates()
        startUiLoop()
    }

    // --- GPS Logic ---
    @SuppressLint("MissingPermission")
    private fun initGps() {
        if (!hasAllPermissions()) return
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                1000L,
                0f,
                gpsListener
            )
            val last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null) {
                currentLocation = last
                updateGpsUi(last)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            currentLocation = loc
            updateGpsUi(loc)
        }
        @Suppress("DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            txtGpsStatus.text = "GPS: OFF / DISABLED"
        }
    }

    private fun updateGpsUi(loc: Location) {
        val latStr = String.format(Locale.US, "%.5f", loc.latitude)
        val lonStr = String.format(Locale.US, "%.5f", loc.longitude)
        val altStr = String.format(Locale.US, "%.1f", loc.altitude)
        txtGpsStatus.text = "GPS: FIXED (Lat: $latStr, Lon: $lonStr, Alt: ${altStr}m)"
    }

    // --- Event-Driven Telephony Updates ---
    @SuppressLint("MissingPermission")
    private fun registerTelephonyUpdates() {
        if (!hasAllPermissions()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CellInfoListener {
                override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>) {
                    handleNewCellInfo(cellInfo)
                }
            }
            telephonyManager.registerTelephonyCallback(mainExecutor, callback)
            telephonyCallback = callback
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in API level 31")
                override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>?) {
                    if (cellInfo != null) {
                        handleNewCellInfo(cellInfo)
                    }
                }
            }
            @Suppress("DEPRECATION")
            telephonyManager.listen(listener, PhoneStateListener.LISTEN_CELL_INFO)
            phoneStateListener = listener
        }

        forceCellInfoSnapshot()
    }

    @SuppressLint("MissingPermission")
    private fun forceCellInfoSnapshot() {
        if (!hasAllPermissions()) return
        try {
            val infos = telephonyManager.allCellInfo ?: emptyList()
            if (infos.isNotEmpty()) {
                handleNewCellInfo(infos)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                telephonyManager.requestCellInfoUpdate(
                    mainExecutor,
                    object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                            handleNewCellInfo(cellInfo)
                        }
                    }
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun handleNewCellInfo(cellInfoList: List<CellInfo>) {
        val nowRealtime = SystemClock.elapsedRealtime()
        synchronized(updateTimestamps) {
            updateTimestamps.addLast(nowRealtime)
            while (updateTimestamps.isNotEmpty() && (nowRealtime - updateTimestamps.first()) > 3000L) {
                updateTimestamps.removeFirst()
            }
            currentUpdateRate = if (updateTimestamps.size > 1) {
                (updateTimestamps.size - 1) * 1000.0 / (updateTimestamps.last() - updateTimestamps.first())
            } else {
                0.0
            }
        }

        latestCellInfos = cellInfoList

        if (isLogging) {
            processAndEnqueueSnapshot(cellInfoList)
        }
    }

    // --- UI Update Loop ---
    private val uiRunnable = object : Runnable {
        override fun run() {
            updateMonitoringUi()
            if (isLogging) {
                updateLoggingStatsUi()
                forceCellInfoSnapshot()
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private fun startUiLoop() {
        uiHandler.removeCallbacks(uiRunnable)
        uiHandler.post(uiRunnable)
    }

    private fun updateMonitoringUi() {
        val infos = latestCellInfos
        var servingCount = 0
        var neighborCount = 0
        val ratSet = mutableSetOf<String>()

        val servingSb = StringBuilder()
        val neighborSb = StringBuilder()

        for (info in infos) {
            val isReg = info.isRegistered
            if (isReg) servingCount++ else neighborCount++

            val formatted = parseCellDetails(info)
            ratSet.add(formatted.rat)

            val detailText = formatted.displayText
            if (isReg) {
                servingSb.append("★ SERVING CELL (${formatted.rat}) ★\n$detailText\n\n")
            } else {
                neighborSb.append("• [ ${formatted.rat} ] $detailText\n")
            }
        }

        val ratString = if (ratSet.isEmpty()) "UNKNOWN" else ratSet.joinToString("/")
        val rateStr = String.format(Locale.US, "%.2f", currentUpdateRate)
        txtCellSummary.text = "Serving: $servingCount | Neighbors: $neighborCount | Network: $ratString | Rate: $rateStr Hz"
        txtNeighborHeader.text = "[ Neighbor Cells (Count: $neighborCount) ]"

        txtServingCell.text = if (servingSb.isEmpty()) "서빙셀 탐색 중..." else servingSb.toString().trimEnd()
        txtNeighborCells.text = if (neighborSb.isEmpty()) "이웃셀 없음" else neighborSb.toString().trimEnd()
    }

    private fun updateLoggingStatsUi() {
        val elapsedSec = (System.currentTimeMillis() - loggingStartTime) / 1000
        val hours = elapsedSec / 3600
        val mins = (elapsedSec % 3600) / 60
        val secs = elapsedSec % 60
        val timeStr = String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
        val count = totalLoggedObservations.get()
        txtLoggingStats.text = "기록시간: $timeStr | 총 observation: ${count}개"
    }

    // --- Logging Control ---
    private fun startLogging() {
        if (csvWriter != null) return
        if (!hasAllPermissions()) {
            ActivityCompat.requestPermissions(this, requiredPermissions, PERMISSION_REQUEST_CODE)
            return
        }

        isLogging = true
        loggingStartTime = System.currentTimeMillis()
        totalLoggedObservations.set(0L)

        val filename = "cellular_log_$loggingStartTime.csv"
        csvWriter = cellularCsvWriter(this, filename) { result ->
            uiHandler.post {
                isLogging = false
                csvWriter = null
                if (!isDestroyed) {
                    btnStart.isEnabled = true
                    btnStop.isEnabled = false
                    txtStatus.text = result.fold(
                        onSuccess = { "저장 완료 · Download/$it" },
                        onFailure = { "CSV 저장 오류 · ${it.message}" }
                    )
                }
            }
        }

        btnStart.isEnabled = false
        btnStop.isEnabled = true
        txtStatus.text = "수집 중 · Download/$filename"
        txtLoggingStats.visibility = View.VISIBLE

        if (latestCellInfos.isNotEmpty()) {
            processAndEnqueueSnapshot(latestCellInfos)
        } else {
            forceCellInfoSnapshot()
        }

        Toast.makeText(this, "Cellular Data Logging 시작", Toast.LENGTH_SHORT).show()
    }

    private fun stopLogging() {
        if (!isLogging) return
        isLogging = false

        btnStop.isEnabled = false
        txtStatus.text = "상태: 수집 종료 처리 중..."
        csvWriter?.close()
    }

    private fun processAndEnqueueSnapshot(infos: List<CellInfo>) {
        if (infos.isEmpty()) return

        val nowMs = System.currentTimeMillis()
        val loc = currentLocation
        val lat = formatVal(loc?.latitude)
        val lon = formatVal(loc?.longitude)
        val alt = formatVal(loc?.altitude)
        val gpsTs = formatVal(loc?.time)

        val opName = formatVal(telephonyManager.networkOperatorName)

        val writer = csvWriter ?: return

        for (cellInfo in infos) {
            val isReg = cellInfo.isRegistered
            val regVal = if (isReg) "1" else "0"

            val parsed = parseCellDetails(cellInfo)

            val line = listOf(
                nowMs.toString(),
                lat, lon, alt, gpsTs,
                parsed.rat, regVal,
                parsed.mcc, parsed.mnc, opName,
                parsed.ci, parsed.tac, parsed.pci,
                parsed.arfcn,
                parsed.dbm, parsed.asu, parsed.level,
                parsed.rsrp, parsed.rsrq, parsed.rssi, parsed.sinr, parsed.cqi, parsed.ta,
                parsed.ssRsrp, parsed.ssRsrq, parsed.ssSinr,
                parsed.csiRsrp, parsed.csiRsrq, parsed.csiSinr
            ).joinToString(",") { CsvSchema.escape(it.toString()) }

            writer.enqueue(line)
            totalLoggedObservations.incrementAndGet()
        }
    }

    // --- Cell Info Subtype Parser & Field Sanitizer ---
    private data class ParsedCellData(
        val rat: String,
        val mcc: String, val mnc: String,
        val ci: String, val tac: String, val pci: String,
        val psc: String, val bsic: String,
        val arfcn: String, val earfcn: String, val nrarfcn: String,
        val dbm: String, val asu: String, val level: String,
        val rssi: String, val rsrp: String, val rsrq: String,
        val sinr: String, val cqi: String, val ta: String,
        val ssRsrp: String, val ssRsrq: String, val ssSinr: String,
        val csiRsrp: String, val csiRsrq: String, val csiSinr: String,
        val displayText: String
    )

    private fun parseCellDetails(info: CellInfo): ParsedCellData {
        var rat = "UNKNOWN"
        var mcc = ""; var mnc = ""
        var ci = ""; var tac = ""; var pci = ""
        var psc = ""; var bsic = ""
        var arfcn = ""; var earfcn = ""; var nrarfcn = ""
        var dbm = ""; var asu = ""; var level = ""
        var rssi = ""; var rsrp = ""; var rsrq = ""
        var sinr = ""; var cqi = ""; var ta = ""
        var ssRsrp = ""; var ssRsrq = ""; var ssSinr = ""
        var csiRsrp = ""; var csiRsrq = ""; var csiSinr = ""
        var detail = ""

        when {
            info is CellInfoLte -> {
                rat = "LTE"
                val id = info.cellIdentity
                val sig = info.cellSignalStrength

                mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) formatVal(id.mccString) else @Suppress("DEPRECATION") formatVal(id.mcc)
                mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) formatVal(id.mncString) else @Suppress("DEPRECATION") formatVal(id.mnc)
                ci = formatVal(id.ci)
                tac = formatVal(id.tac)
                pci = formatVal(id.pci)
                earfcn = formatVal(id.earfcn)
                arfcn = earfcn

                dbm = formatVal(sig.dbm)
                asu = formatVal(sig.asuLevel)
                level = formatVal(sig.level)

                rssi = dbm
                rsrp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) formatVal(sig.rsrp) else ""
                rsrq = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) formatVal(sig.rsrq) else ""
                sinr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) formatVal(sig.rssnr) else ""
                cqi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) formatVal(sig.cqi) else ""
                ta = formatVal(sig.timingAdvance)

                detail = "PCI: ${valOrNa(pci)} | RSSI: ${valOrNa(rssi)} dBm | RSRP: ${valOrNa(rsrp)} dBm\n" +
                         "RSRQ: ${valOrNa(rsrq)} dB | SINR: ${valOrNa(sinr)} | CQI: ${valOrNa(cqi)} | TA: ${valOrNa(ta)}\n" +
                         "EARFCN: ${valOrNa(earfcn)} | TAC: ${valOrNa(tac)} | Cell ID: ${valOrNa(ci)}"
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info is CellInfoNr -> {
                rat = "NR"
                val id = info.cellIdentity as? CellIdentityNr
                val sig = info.cellSignalStrength as? CellSignalStrengthNr

                if (id != null) {
                    mcc = formatVal(id.mccString)
                    mnc = formatVal(id.mncString)
                    ci = formatVal(id.nci)
                    tac = formatVal(id.tac)
                    pci = formatVal(id.pci)
                    nrarfcn = formatVal(id.nrarfcn)
                    arfcn = nrarfcn
                }

                if (sig != null) {
                    dbm = formatVal(sig.dbm)
                    asu = formatVal(sig.asuLevel)
                    level = formatVal(sig.level)

                    ssRsrp = formatVal(sig.ssRsrp)
                    ssRsrq = formatVal(sig.ssRsrq)
                    ssSinr = formatVal(sig.ssSinr)
                    csiRsrp = formatVal(sig.csiRsrp)
                    csiRsrq = formatVal(sig.csiRsrq)
                    csiSinr = formatVal(sig.csiSinr)
                }

                detail = "PCI: ${valOrNa(pci)} | SS-RSRP: ${valOrNa(ssRsrp)} dBm | SS-SINR: ${valOrNa(ssSinr)} dB\n" +
                         "SS-RSRQ: ${valOrNa(ssRsrq)} dB | CSI-RSRP: ${valOrNa(csiRsrp)} dBm\n" +
                         "NRARFCN: ${valOrNa(nrarfcn)} | TAC: ${valOrNa(tac)} | NCI: ${valOrNa(ci)}"
            }

            info is CellInfoWcdma -> {
                rat = "WCDMA"
                val id = info.cellIdentity
                val sig = info.cellSignalStrength

                mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) formatVal(id.mccString) else @Suppress("DEPRECATION") formatVal(id.mcc)
                mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) formatVal(id.mncString) else @Suppress("DEPRECATION") formatVal(id.mnc)
                ci = formatVal(id.cid)
                tac = formatVal(id.lac)
                psc = formatVal(id.psc)
                arfcn = formatVal(id.uarfcn)

                dbm = formatVal(sig.dbm)
                asu = formatVal(sig.asuLevel)
                level = formatVal(sig.level)

                detail = "PSC: ${valOrNa(psc)} | Signal: ${valOrNa(dbm)} dBm | UARFCN: ${valOrNa(arfcn)}\n" +
                         "LAC: ${valOrNa(tac)} | CID: ${valOrNa(ci)}"
            }

            info is CellInfoGsm -> {
                rat = "GSM"
                val id = info.cellIdentity
                val sig = info.cellSignalStrength

                mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) formatVal(id.mccString) else @Suppress("DEPRECATION") formatVal(id.mcc)
                mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) formatVal(id.mncString) else @Suppress("DEPRECATION") formatVal(id.mnc)
                ci = formatVal(id.cid)
                tac = formatVal(id.lac)
                bsic = formatVal(id.bsic)
                arfcn = formatVal(id.arfcn)

                dbm = formatVal(sig.dbm)
                asu = formatVal(sig.asuLevel)
                level = formatVal(sig.level)

                detail = "BSIC: ${valOrNa(bsic)} | Signal: ${valOrNa(dbm)} dBm | ARFCN: ${valOrNa(arfcn)}\n" +
                         "LAC: ${valOrNa(tac)} | CID: ${valOrNa(ci)}"
            }

            else -> {
                rat = "UNKNOWN"
                detail = "CellInfo Subtype: ${info.javaClass.simpleName}"
            }
        }

        return ParsedCellData(
            rat = rat, mcc = mcc, mnc = mnc,
            ci = ci, tac = tac, pci = pci, psc = psc, bsic = bsic,
            arfcn = arfcn, earfcn = earfcn, nrarfcn = nrarfcn,
            dbm = dbm, asu = asu, level = level, rssi = rssi,
            rsrp = rsrp, rsrq = rsrq, sinr = sinr, cqi = cqi, ta = ta,
            ssRsrp = ssRsrp, ssRsrq = ssRsrq, ssSinr = ssSinr,
            csiRsrp = csiRsrp, csiRsrq = csiRsrq, csiSinr = csiSinr,
            displayText = detail
        )
    }

    private fun formatVal(value: Any?): String {
        if (value == null) return ""
        if (value is Number) {
            val l = value.toLong()
            if (l == Int.MAX_VALUE.toLong() || l == Long.MAX_VALUE ||
                l == Int.MIN_VALUE.toLong() || l == Long.MIN_VALUE ||
                (l == -1L && value !is Float && value !is Double)
            ) {
                return ""
            }
            if (value is Float || value is Double) {
                val d = value.toDouble()
                if (d.isNaN() || d.isInfinite()) return ""
            }
        }
        val str = value.toString().trim()
        if (str == "2147483647" || str == "9223372036854775807" || str == "-1" ||
            str == "N/A" || str == "UNAVAILABLE" || str == "null") {
            return ""
        }
        return str
    }

    private fun valOrNa(str: String): String {
        return str.ifEmpty { "N/A" }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            initDataCollection()
        } else {
            txtStatus.text = "상태: 권한 거부됨"
            Toast.makeText(this, "위치 및 전화 상태 권한이 필요합니다.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(uiRunnable)

        if (::locationManager.isInitialized) {
            try {
                locationManager.removeUpdates(gpsListener)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            telephonyCallback?.let {
                if (it is TelephonyCallback) {
                    try {
                        telephonyManager.unregisterTelephonyCallback(it)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
        } else {
            phoneStateListener?.let {
                @Suppress("DEPRECATION")
                try {
                    telephonyManager.listen(it, PhoneStateListener.LISTEN_NONE)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

        if (isLogging) {
            stopLogging()
        }
    }
}