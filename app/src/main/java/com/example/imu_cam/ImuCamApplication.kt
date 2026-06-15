package com.example.imu_cam

import android.app.Application
import com.example.imu_cam.background.BackgroundRecordingController
import com.example.imu_cam.sensor.SensorDataManager

class ImuCamApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SensorDataManager.init(this)
        BackgroundRecordingController.init(this)
    }
}
