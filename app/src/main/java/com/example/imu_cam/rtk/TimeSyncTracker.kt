package com.example.imu_cam.rtk

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.min

class TimeSyncTracker {
    private val TAG = "TimeSync"
    private val maxSamples = 200
    private val validMin = -5000L
    private val validMax = 5000L
    private val minForGood = 10

    private val samples = java.util.Collections.synchronizedList(mutableListOf<Long>())

    @Volatile
    private var currentMedian = 0L
    @Volatile
    private var currentIqr = 0L
    @Volatile
    private var currentQuality = Quality.STARTING
    @Volatile
    private var lastQuality = Quality.STARTING
    @Volatile
    private var lastFixTime = 0L

    private val _syncState = MutableStateFlow(SyncState(0, Quality.STARTING, 0, 0))
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    enum class Quality {
        STARTING,
        COLLECTING,
        GOOD,
        DEGRADED,
        BAD,
    }

    data class SyncState(
        val offsetMs: Long,
        val quality: Quality,
        val iqrMs: Long,
        val sampleCount: Int,
    )

    fun reset() {
        synchronized(samples) {
            samples.clear()
        }
        currentMedian = 0
        currentIqr = 0
        currentQuality = Quality.STARTING
        lastQuality = Quality.STARTING
        lastFixTime = 0
        emitState()
    }

    fun addFix(wallTimeMs: Long, gpsTimeMs: Long, fixAgeMs: Long, accuracyMeters: Float) {
        if (fixAgeMs > 200) return
        if (accuracyMeters > 50f) return
        val clockError = wallTimeMs - gpsTimeMs - fixAgeMs
        if (clockError !in validMin..validMax) return
        lastFixTime = wallTimeMs
        synchronized(samples) {
            samples.add(clockError)
            if (samples.size > maxSamples) {
                samples.removeAt(0)
            }
        }
        recompute()
    }

    fun heartbeat(nowMs: Long) {
        val sinceFix = nowMs - lastFixTime
        val size = synchronized(samples) { samples.size }
        if (size == 0) {
            Log.d(TAG, "HEARTBEAT|waiting for first GPS fix|since_start=${nowMs / 1000}s")
        } else {
            Log.d(TAG, "HEARTBEAT|offset=${currentMedian}ms|quality=${currentQuality}|samples=${size}|since_last_fix=${sinceFix / 1000}s")
            if (sinceFix > 30_000 && currentQuality == Quality.GOOD) {
                currentQuality = Quality.DEGRADED
                emitState()
                Log.d(TAG, "QUALITY|STALE|since_last_fix=${sinceFix / 1000}s")
            }
        }
    }

    fun state(): SyncState {
        val size = synchronized(samples) { samples.size }
        return SyncState(currentMedian, currentQuality, currentIqr, size)
    }
    fun currentOffsetMs(): Long = currentMedian
    fun isReady(): Boolean = currentQuality >= Quality.GOOD

    private fun recompute() {
        if (samples.isEmpty()) {
            currentMedian = 0
            currentIqr = 0
            currentQuality = Quality.STARTING
            return
        }
        val sorted = synchronized(samples) { samples.sorted() }
        val n = sorted.size
        currentMedian = sorted[n / 2]
        val q1 = sorted[n / 4]
        val q3 = sorted[min(3 * n / 4, n - 1)]
        currentIqr = q3 - q1
        currentQuality = when {
            n < 5 -> Quality.STARTING
            n < minForGood -> Quality.COLLECTING
            currentIqr < 20 -> Quality.GOOD
            currentIqr < 50 -> Quality.DEGRADED
            else -> Quality.BAD
        }
        emitState()
        if (currentQuality != lastQuality) {
            val msg = "${lastQuality}→${currentQuality}|median=${currentMedian}ms|iqr=${currentIqr}ms"
            Log.d(TAG, "QUALITY|$msg|samples=${n}")
            lastQuality = currentQuality
        }
    }

    private fun emitState() {
        val size = synchronized(samples) { samples.size }
        _syncState.value = SyncState(currentMedian, currentQuality, currentIqr, size)
    }
}
