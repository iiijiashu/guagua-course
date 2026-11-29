package com.example.npucourse.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import com.example.npucourse.domain.sports.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

class SportsLocationSource(context: Context) {
    private val app = context.applicationContext

    @Suppress("DEPRECATION")
    fun fixes(): Flow<AttendanceFix?> = callbackFlow {
        val manager = app.getSystemService(LocationManager::class.java)
        check(app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            "查看实时距离需要精确定位权限"
        }
        check(manager != null && manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) { "请开启系统 GPS 定位" }
        var expiry: Job? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                expiry?.cancel()
                val mock = if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider
                if (mock || location.provider != LocationManager.GPS_PROVIDER || !location.hasAccuracy() ||
                    !location.accuracy.isFinite() || location.accuracy < 0 ||
                    location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) {
                    trySend(null)
                    return
                }
                val fix = AttendanceFix(AttendanceGeo.toGcj02(Wgs84Point(location.latitude, location.longitude)),
                    location.accuracy.toDouble(), location.elapsedRealtimeNanos)
                val now = SystemClock.elapsedRealtimeNanos()
                if (!fix.fresh(now)) { trySend(null); return }
                trySend(fix)
                expiry = launch {
                    delay((15_000L - (now - fix.elapsedNanos) / 1_000_000L).coerceAtLeast(1L))
                    trySend(null)
                }
            }
            override fun onProviderDisabled(provider: String) { expiry?.cancel(); trySend(null) }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, listener, Looper.getMainLooper())
        awaitClose { manager.removeUpdates(listener); expiry?.cancel() }
    }
}
