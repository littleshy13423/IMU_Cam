package com.example.imu_cam.model

import com.google.gson.annotations.SerializedName

data class TimestampSensor(
    @SerializedName("time_usec") val timeUsec: Long,
    val x: Double,
    val y: Double,
    val z: Double,
    /** 传感器硬件时间戳（自 boot 起的纳秒），便于高精度对齐。 */
    @SerializedName("sensor_time_nsec") val sensorTimeNsec: Long? = null,
    /** Android SensorManager 精度等级（0=不可靠 … 3=高）。 */
    val accuracy: Int? = null,
    /** 旋转向量第四分量等。 */
    val w: Double? = null,
    /** 未校准传感器的偏置等附加分量。 */
    val extra: List<Double>? = null,
) {
    fun withTimestampMs(timestampMs: Long) = copy(timeUsec = timestampMs * 1000L)
}

/** 3×3 旋转矩阵（行优先 9 元），由加速度计 + 磁力计融合得到。 */
data class TimestampMatrix3(
    @SerializedName("time_usec") val timeUsec: Long,
    val values: List<Double>,
    @SerializedName("sensor_time_nsec") val sensorTimeNsec: Long? = null,
)

data class LocationSample(
    @SerializedName("time_usec") val timeUsec: Long,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    @SerializedName("accuracy_m") val accuracyM: Float? = null,
    val provider: String? = null,
    val speed: Float? = null,
    val bearing: Float? = null,
)

data class ImuMeta(
    /** full_buffer=内存环形缓冲全量；around_capture=快门±windowMs */
    @SerializedName("exportMode") val exportMode: String,
    @SerializedName("bufferCapacity") val bufferCapacity: Int,
    @SerializedName("captureWindowMs") val captureWindowMs: Long,
    @SerializedName("snapshotWindowMs") val snapshotWindowMs: Long,
    @SerializedName("sensorDelay") val sensorDelay: String = "SENSOR_DELAY_GAME",
    @SerializedName("activeSensors") val activeSensors: List<String> = emptyList(),
    @SerializedName("sampleCounts") val sampleCounts: Map<String, Int> = emptyMap(),
    @SerializedName("sensorAccuracy") val sensorAccuracy: Map<String, Int> = emptyMap(),
)

data class ImuData(
    val meta: ImuMeta? = null,
    val orientation: List<TimestampSensor> = emptyList(),
    val angle: List<TimestampSensor> = emptyList(),
    val accelerometer: List<TimestampSensor> = emptyList(),
    val gyroscope: List<TimestampSensor> = emptyList(),
    val magnetometer: List<TimestampSensor> = emptyList(),
    val gravity: List<TimestampSensor> = emptyList(),
    @SerializedName("linearAcceleration") val linearAcceleration: List<TimestampSensor> = emptyList(),
    @SerializedName("rotationVector") val rotationVector: List<TimestampSensor> = emptyList(),
    @SerializedName("gameRotationVector") val gameRotationVector: List<TimestampSensor> = emptyList(),
    @SerializedName("accelerometerUncalibrated") val accelerometerUncalibrated: List<TimestampSensor> = emptyList(),
    @SerializedName("gyroscopeUncalibrated") val gyroscopeUncalibrated: List<TimestampSensor> = emptyList(),
    @SerializedName("magnetometerUncalibrated") val magnetometerUncalibrated: List<TimestampSensor> = emptyList(),
    @SerializedName("rotationMatrix") val rotationMatrix: List<TimestampMatrix3> = emptyList(),
    @SerializedName("locationTrack") val locationTrack: List<LocationSample> = emptyList(),
)

data class LocationInfo(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val source: String,
)

data class RtkInfo(
    val available: Boolean,
    val orientation: List<TimestampSensor> = emptyList(),
    val state: String? = null,
    @SerializedName("headingDeg") val headingDeg: Double? = null,
)

data class SnapshotInfo(
    @SerializedName("builtinHeadingDeg") val builtinHeadingDeg: Double? = null,
    @SerializedName("externalHeadingDeg") val externalHeadingDeg: Double? = null,
    @SerializedName("pitchDeg") val pitchDeg: Double? = null,
    val stability: String? = null,
    val magneticField: String? = null,
)

/** 快门时刻的数码变焦配置（含 UI 预设与 CameraX 实际值）。 */
data class ZoomCaptureInfo(
    @SerializedName("presetRatio") val presetRatio: Float,
    @SerializedName("presetLabel") val presetLabel: String,
    @SerializedName("actualRatio") val actualRatio: Float? = null,
    @SerializedName("linearZoom") val linearZoom: Float? = null,
    @SerializedName("minRatio") val minRatio: Float? = null,
    @SerializedName("maxRatio") val maxRatio: Float? = null,
    @SerializedName("availablePresets") val availablePresets: List<Float> = emptyList(),
)

/** 快门时刻使用的相机与变焦信息。 */
data class CaptureCameraInfo(
    @SerializedName("lensFacing") val lensFacing: String,
    @SerializedName("cameraId") val cameraId: String? = null,
    @SerializedName("physicalCameraIds") val physicalCameraIds: List<String> = emptyList(),
    val zoom: ZoomCaptureInfo,
)

data class CaptureMetadata(
    val version: Int = 1,
    @SerializedName("captureTimeMs") val captureTimeMs: Long,
    @SerializedName("imageFile") val imageFile: String,
    @SerializedName("imageWidth") val imageWidth: Int,
    @SerializedName("imageHeight") val imageHeight: Int,
    @SerializedName("zoomRatio") val zoomRatio: Float? = null,
    val camera: CaptureCameraInfo? = null,
    val location: LocationInfo? = null,
    val imu: ImuData = ImuData(),
    val rtk: RtkInfo = RtkInfo(available = false),
    val snapshot: SnapshotInfo? = null,
)

data class CaptureItem(
    val baseName: String,
    val imageFile: java.io.File,
    val jsonFile: java.io.File,
    val metadata: CaptureMetadata?,
    val modifiedMs: Long,
)
