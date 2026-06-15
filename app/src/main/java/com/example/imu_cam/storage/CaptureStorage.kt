package com.example.imu_cam.storage

import android.content.Context
import com.example.imu_cam.model.CaptureCameraInfo
import com.example.imu_cam.model.CaptureMetadata
import com.example.imu_cam.model.LocationInfo
import com.example.imu_cam.model.RtkInfo
import com.example.imu_cam.model.SnapshotInfo
import com.example.imu_cam.rtk.RtkDataManager
import com.example.imu_cam.sensor.SensorDataManager
import com.example.imu_cam.util.StoragePaths
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class CaptureStorage(private val context: Context) {

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val sequence = AtomicInteger(0)
    private val sensorData = SensorDataManager.getInstance()
    private val rtkData = RtkDataManager.getInstance()

    fun saveCapture(
        jpegBytes: ByteArray,
        captureTimeMs: Long,
        imageWidth: Int,
        imageHeight: Int,
        zoomRatio: Float? = null,
        cameraInfo: CaptureCameraInfo? = null,
    ): Result<CaptureMetadata> {
        return runCatching {
            val dir = StoragePaths.captureDirectory(context)
            val baseName = generateBaseName(captureTimeMs)
            val imageFileName = "$baseName.jpg"
            val imageFile = File(dir, imageFileName)
            imageFile.writeBytes(jpegBytes)

            val metadata = buildMetadata(
                captureTimeMs = captureTimeMs,
                imageFileName = imageFileName,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                zoomRatio = zoomRatio,
                cameraInfo = cameraInfo,
            )

            val jsonFile = File(dir, "$baseName.json")
            val tempFile = File(dir, "$baseName.json.tmp")
            tempFile.writeText(gson.toJson(metadata))
            if (jsonFile.exists()) {
                jsonFile.delete()
            }
            if (!tempFile.renameTo(jsonFile)) {
                tempFile.copyTo(jsonFile, overwrite = true)
                tempFile.delete()
            }
            metadata
        }
    }

    fun readMetadata(jsonFile: File): CaptureMetadata? {
        if (!jsonFile.exists()) return null
        return runCatching {
            gson.fromJson(jsonFile.readText(), CaptureMetadata::class.java)
        }.getOrNull()
    }

    private fun buildMetadata(
        captureTimeMs: Long,
        imageFileName: String,
        imageWidth: Int,
        imageHeight: Int,
        zoomRatio: Float? = null,
        cameraInfo: CaptureCameraInfo? = null,
    ): CaptureMetadata {
        val snapshotValues = sensorData.buildSnapshot(captureTimeMs)
        val rtkAvailable = rtkData.isRtkOrientationAvailable()
        val location = resolveLocation()
        val externalHeading = if (rtkAvailable) rtkData.latestHeadingDeg() else null

        return CaptureMetadata(
            captureTimeMs = captureTimeMs,
            imageFile = imageFileName,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            zoomRatio = cameraInfo?.zoom?.presetRatio ?: zoomRatio,
            camera = cameraInfo,
            location = location,
            imu = sensorData.buildImuExport(captureTimeMs),
            rtk = RtkInfo(
                available = rtkAvailable,
                orientation = if (rtkAvailable) rtkData.filterOrientationForCapture() else emptyList(),
                state = if (rtkAvailable) rtkData.latestHeadingState() else null,
                headingDeg = externalHeading,
            ),
            snapshot = SnapshotInfo(
                builtinHeadingDeg = snapshotValues.builtinHeadingDeg,
                externalHeadingDeg = externalHeading,
                pitchDeg = snapshotValues.pitchDeg,
                stability = snapshotValues.stability,
                magneticField = snapshotValues.magneticField,
            ),
        )
    }

    private fun resolveLocation(): LocationInfo? {
        rtkData.buildLocationInfo()?.let { return it }
        val gps = sensorData.getLastLocation() ?: return null
        return LocationInfo(
            latitude = gps.latitude,
            longitude = gps.longitude,
            altitude = gps.altitude,
            source = "gps",
        )
    }

    private fun generateBaseName(captureTimeMs: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        val timePart = formatter.format(Date(captureTimeMs))
        val millisPart = (captureTimeMs % 1000).toString().padStart(3, '0')
        val seq = sequence.incrementAndGet() % 1000
        return "${timePart}_${millisPart}_${seq.toString().padStart(3, '0')}"
    }
}
