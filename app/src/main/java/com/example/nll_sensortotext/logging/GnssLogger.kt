package com.example.nll_sensortotext.logging

import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.nll_sensortotext.model.GnssOptions
import com.example.nll_sensortotext.model.GnssReading
import com.example.nll_sensortotext.monitoring.MonitoringStore

class GnssLogger(
    context: Context,
    private val options: GnssOptions,
    private val latestData: LatestDataStore,
    private val onGnssReady: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val manager = context.getSystemService(LocationManager::class.java)
    private val thread = HandlerThread("GnssCallbacks")
    private var satelliteCount: Int? = null
    private var statusRegistered = false
    private var lastGpsFixElapsedMs = Long.MIN_VALUE
    private var waitForGpsFix = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val nowElapsedMs = SystemClock.elapsedRealtime()
            if (location.provider == LocationManager.GPS_PROVIDER) {
                lastGpsFixElapsedMs = nowElapsedMs
            } else if (
                location.provider == LocationManager.NETWORK_PROVIDER &&
                nowElapsedMs - lastGpsFixElapsedMs < GPS_FIX_PRIORITY_WINDOW_MS
            ) {
                return
            }
            val reading = GnssReading(
                provider = location.provider ?: "위치",
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = location.altitude.takeIf { location.hasAltitude() },
                accuracy = location.accuracy.takeIf { options.accuracy && location.hasAccuracy() },
                speed = location.speed.takeIf { options.speed && location.hasSpeed() },
                bearing = location.bearing.takeIf { options.bearing && location.hasBearing() },
                verticalAccuracy = if (Build.VERSION.SDK_INT >= 26 && options.verticalAccuracy && location.hasVerticalAccuracy()) location.verticalAccuracyMeters else null,
                speedAccuracy = if (Build.VERSION.SDK_INT >= 26 && options.speedAccuracy && location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null,
                bearingAccuracy = if (Build.VERSION.SDK_INT >= 26 && options.bearingAccuracy && location.hasBearingAccuracy()) location.bearingAccuracyDegrees else null,
                satelliteCount = satelliteCount.takeIf { options.satelliteInfo },
                timestampMs = location.time
            )
            latestData.updateGnss(reading)
            MonitoringStore.updateGnss(reading)
            if (!waitForGpsFix || location.provider == LocationManager.GPS_PROVIDER) {
                onGnssReady()
            }
        }

        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val statusCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            satelliteCount = status.satelliteCount
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val fineGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val providers = buildList {
            if (fineGranted && isProviderAvailable(LocationManager.GPS_PROVIDER)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if ((fineGranted || coarseGranted) && isProviderAvailable(LocationManager.NETWORK_PROVIDER)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
        }

        if (providers.isEmpty()) {
            MonitoringStore.update {
                it.copy(
                    gnssEnabled = false,
                    gnssStatus = "위치 공급자를 사용할 수 없음",
                    lastError = "위치 권한이 없거나 모든 위치 공급자가 꺼져 있다."
                )
            }
            return false
        }

        waitForGpsFix = LocationManager.GPS_PROVIDER in providers
        thread.start()
        val handler = Handler(thread.looper)
        MonitoringStore.update {
            it.copy(
                gnssStatus = if (providers == listOf(LocationManager.GPS_PROVIDER)) {
                    "GPS 위치 대기 중"
                } else if (LocationManager.GPS_PROVIDER in providers) {
                    "GPS 또는 네트워크 위치 대기 중"
                } else {
                    "네트워크 위치 대기 중"
                }
            )
        }
        providers.forEach { provider ->
            manager.requestLocationUpdates(provider, 1_000L, 0f, listener, thread.looper)
        }
        if (LocationManager.GPS_PROVIDER in providers && options.satelliteInfo) {
            statusRegistered = manager.registerGnssStatusCallback(statusCallback, handler)
        }
        return true
    }

    fun stop() {
        manager.removeUpdates(listener)
        if (statusRegistered) {
            manager.unregisterGnssStatusCallback(statusCallback)
            statusRegistered = false
        }
        if (thread.isAlive) thread.quitSafely()
    }

    private fun isProviderAvailable(provider: String): Boolean = runCatching {
        provider in manager.allProviders && manager.isProviderEnabled(provider)
    }.getOrDefault(false)

    private companion object {
        const val GPS_FIX_PRIORITY_WINDOW_MS = 10_000L
    }
}
