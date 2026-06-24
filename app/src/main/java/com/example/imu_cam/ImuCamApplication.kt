package com.example.imu_cam

import android.app.Application
import com.example.imu_cam.background.BackgroundRecordingController
import com.example.imu_cam.rtk.H11RawConnection
import com.example.imu_cam.rtk.PhoneGpsTracker
import com.example.imu_cam.rtk.TimeSyncTracker
import com.example.imu_cam.sensor.SensorDataManager
import com.example.imu_cam.util.StoragePaths

class ImuCamApplication : Application() {
    val h11Connection = H11RawConnection(this)
    lateinit var phoneGpsTracker: PhoneGpsTracker
        private set
    val timeSyncTracker: TimeSyncTracker = TimeSyncTracker()

    override fun onCreate() {
        super.onCreate()
        SensorDataManager.init(this)
        BackgroundRecordingController.init(this)
        val logDir = StoragePaths.rawLogsDirectory(this).absolutePath
        phoneGpsTracker = PhoneGpsTracker(
            appContext = this,
            logDir = logDir,
            onNewFix = { wallTimeMs, gpsTimeMs, fixAgeMs, accuracy ->
                timeSyncTracker.addFix(wallTimeMs, gpsTimeMs, fixAgeMs, accuracy)
            },
        )
        phoneGpsTracker.start()
    }
}
