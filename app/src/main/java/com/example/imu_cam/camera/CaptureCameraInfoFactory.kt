package com.example.imu_cam.camera

import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import com.example.imu_cam.model.CaptureCameraInfo
import com.example.imu_cam.model.ZoomCaptureInfo

object CaptureCameraInfoFactory {

    @OptIn(ExperimentalCamera2Interop::class)
    fun from(camera: Camera, presetRatio: Float): CaptureCameraInfo {
        val cameraInfo = camera.cameraInfo
        val camera2Info = Camera2CameraInfo.from(cameraInfo)
        val zoomState = cameraInfo.zoomState.value
        val lensFacing = when (cameraInfo.lensFacing) {
            CameraSelector.LENS_FACING_BACK -> "back"
            CameraSelector.LENS_FACING_FRONT -> "front"
            else -> "unknown"
        }
        return CaptureCameraInfo(
            lensFacing = lensFacing,
            cameraId = camera2Info.cameraId,
            physicalCameraIds = cameraInfo.physicalCameraInfos.map {
                Camera2CameraInfo.from(it).cameraId
            }.sorted(),
            zoom = ZoomCaptureInfo(
                presetRatio = presetRatio,
                presetLabel = CameraZoomLevels.label(presetRatio),
                actualRatio = zoomState?.zoomRatio,
                linearZoom = zoomState?.linearZoom,
                minRatio = zoomState?.minZoomRatio,
                maxRatio = zoomState?.maxZoomRatio,
                availablePresets = CameraZoomLevels.ratios,
            ),
        )
    }
}
