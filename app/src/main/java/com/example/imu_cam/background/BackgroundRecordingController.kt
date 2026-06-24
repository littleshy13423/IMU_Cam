package com.example.imu_cam.background

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.imu_cam.ImuCamApplication
import com.example.imu_cam.util.StoragePaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackgroundRecordingState(
    val enabled: Boolean = false,
    val sessionPath: String? = null,
    val imuLines: Long = 0,
    val gpsLines: Long = 0,
    val rtkLines: Long = 0,
    val rtkConnected: Boolean = false,
    val startedAtMs: Long? = null,
)

object BackgroundRecordingController {

    private lateinit var appContext: Context

    private val _state = MutableStateFlow(BackgroundRecordingState())
    val state: StateFlow<BackgroundRecordingState> = _state.asStateFlow()

    internal var sessionLogger: BackgroundSessionLogger? = null
        private set

    private fun rtkConnected(): Boolean {
        if (!::appContext.isInitialized) return false
        return (appContext as ImuCamApplication).h11Connection.state.value.isConnected
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        val enabled = BackgroundRecordingPreferences.isEnabled(appContext)
        _state.update {
            it.copy(
                enabled = enabled,
                sessionPath = BackgroundRecordingPreferences.getActiveSessionDir(appContext),
                rtkConnected = rtkConnected(),
            )
        }
        if (enabled) {
            startRecording(restore = true)
        }
    }

    fun startRecording(restore: Boolean = false) {
        BackgroundRecordingPreferences.setEnabled(appContext, true)
        val intent = Intent(appContext, BackgroundRecordingService::class.java)
        ContextCompat.startForegroundService(appContext, intent)
        if (!restore) {
            _state.update {
                it.copy(
                    enabled = true,
                    startedAtMs = System.currentTimeMillis(),
                    rtkConnected = rtkConnected(),
                )
            }
        }
    }

    fun stopRecording() {
        BackgroundRecordingPreferences.setEnabled(appContext, false)
        appContext.stopService(Intent(appContext, BackgroundRecordingService::class.java))
        _state.update {
            BackgroundRecordingState(
                enabled = false,
                rtkConnected = rtkConnected(),
            )
        }
    }

    internal fun onServiceStarted(logger: BackgroundSessionLogger, sessionDir: File) {
        sessionLogger = logger
        _state.update {
            it.copy(
                enabled = true,
                sessionPath = sessionDir.absolutePath,
                startedAtMs = it.startedAtMs ?: System.currentTimeMillis(),
                rtkConnected = rtkConnected(),
            )
        }
    }

    internal fun onServiceStopped() {
        sessionLogger = null
        if (!BackgroundRecordingPreferences.isEnabled(appContext)) {
            _state.update {
                BackgroundRecordingState(rtkConnected = rtkConnected())
            }
        }
    }

    internal fun refreshStats() {
        val logger = sessionLogger ?: return
        val (imu, gps, rtk) = logger.lineCounts()
        _state.update {
            it.copy(
                imuLines = imu,
                gpsLines = gps,
                rtkLines = rtk,
                sessionPath = logger.currentSessionDir()?.absolutePath ?: it.sessionPath,
                rtkConnected = rtkConnected(),
            )
        }
    }

    fun exportQuery(captureTimeMs: Long, windowMs: Long = 1000L): Result<File> {
        return runCatching {
            val sessionPath = _state.value.sessionPath
                ?: BackgroundRecordingPreferences.getActiveSessionDir(appContext)
            val sessionDir = sessionPath?.let(::File)
                ?: BackgroundLogQuery.latestSessionDir(StoragePaths.backgroundSessionsDirectory(appContext))
                ?: error("没有可用的后台记录会话")
            val formatter = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
            val name = "query_${formatter.format(Date(captureTimeMs))}.json"
            val output = File(StoragePaths.backgroundExportsDirectory(appContext), name)
            BackgroundLogQuery.exportAround(sessionDir, captureTimeMs, output, windowMs)
            output
        }
    }
}
