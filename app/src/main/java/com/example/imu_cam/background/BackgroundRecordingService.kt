package com.example.imu_cam.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.imu_cam.MainActivity
import com.example.imu_cam.R
import com.example.imu_cam.sensor.SensorDataManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BackgroundRecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sensorData = SensorDataManager.getInstance()
    private var logger: BackgroundSessionLogger? = null
    private var statsJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        sensorData.start()
        logger = BackgroundSessionLogger(applicationContext).also { activeLogger ->
            val sessionDir = activeLogger.startSession()
            BackgroundRecordingController.onServiceStarted(activeLogger, sessionDir)
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        statsJob = serviceScope.launch {
            while (isActive) {
                BackgroundRecordingController.refreshStats()
                delay(2000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            BackgroundRecordingController.stopRecording()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_STICKY
    }

    override fun onDestroy() {
        statsJob?.cancel()
        serviceScope.cancel()
        logger?.stopSession()
        logger = null
        sensorData.stop()
        BackgroundRecordingController.onServiceStopped()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        createChannel()
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BackgroundRecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val state = BackgroundRecordingController.state.value
        val lines = "IMU ${state.imuLines} | GPS ${state.gpsLines} | RTK ${state.rtkLines}"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("IMU_Cam 后台记录中")
            .setContentText(lines)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "后台 IMU/GPS 记录",
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "background_recording"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.example.imu_cam.action.STOP_BACKGROUND"
    }
}
