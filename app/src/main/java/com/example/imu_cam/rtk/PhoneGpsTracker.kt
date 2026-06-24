package com.example.imu_cam.rtk

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.File

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tracks phone GPS fix timestamps and calculates clock error vs GPS UTC.
 * No location data is stored — only timestamps.
 *
 * Logs to: {logDir}/phone_gps_yyyyMMdd_HHmmss.csv
 * Format: wall_time_ms,gps_fix_time_ms,fix_age_ms,clock_error_ms,provider,accuracy_m
 *
 * phone_clock_error = wall_time_ms - gps_fix_time_ms - fix_age_ms
 */
data class GpsFix(
    val wallTimeMs: Long,
    val gpsTimeMs: Long,
    val fixAgeMs: Long,
    val clockErrorMs: Long,
    val accuracyM: Float,
)

class PhoneGpsTracker(
    private val appContext: Context,
    private val logDir: String,
    private val onNewFix: ((Long, Long, Long, Float) -> Unit)? = null,
) {
    private val TAG = "PhoneGpsTracker"
    @Volatile
    var lastFix: GpsFix? = null
        private set
    @Volatile
    private var fileWriter: BufferedWriter? = null
    private val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    private val locationListener = object : android.location.LocationListener {
        override fun onLocationChanged(location: Location) {
            logFix(location)
        }
        override fun onProviderDisabled(provider: String) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    fun start() {
        try {
            val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, locationListener)
        } catch (e: SecurityException) {
            Log.w(TAG, "Location permission not granted")
            return
        } catch (e: Exception) {
            Log.w(TAG, "Failed to request location updates: ${e.message}")
            return
        }
        try {
            File(logDir).mkdirs()
            val fileName = "phone_gps_${fmt.format(Date())}.csv"
            fileWriter = File(File(logDir), fileName).bufferedWriter()
            fileWriter?.write("wall_time_ms,gps_fix_time_ms,fix_age_ms,clock_error_ms,provider,accuracy_m\n")
            Log.d(TAG, "Logging phone GPS to $fileName")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open phone GPS log: ${e.message}")
        }
    }

    fun stop() {
        try {
            val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.removeUpdates(locationListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove location updates", e)
        }
        try {
            fileWriter?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to close phone GPS log", e)
        }
        fileWriter = null
    }

    private fun logFix(loc: Location) {
        val nowWall = System.currentTimeMillis()
        val nowBoot = SystemClock.elapsedRealtimeNanos()
        val fixBoot = loc.elapsedRealtimeNanos
        val fixAgeMs = (nowBoot - fixBoot) / 1_000_000L
        val clockErrorMs = nowWall - loc.time - fixAgeMs
        val acc = loc.accuracy
        val line = "$nowWall,${loc.time},$fixAgeMs,$clockErrorMs,gps,$acc"
        try {
            fileWriter?.let { w ->
                w.write(line)
                w.write("\n")
                w.flush()
            }
            lastFix = GpsFix(nowWall, loc.time, fixAgeMs, clockErrorMs, acc)
            Log.d(TAG, "PHONE_GPS|${loc.time}|now=${nowWall}|clock_error=${clockErrorMs}ms|acc=${acc}m")
            onNewFix?.invoke(nowWall, loc.time, fixAgeMs, acc)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write GPS fix log", e)
        }
    }
}
