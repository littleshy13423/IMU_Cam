package com.example.imu_cam.background

import com.example.imu_cam.model.ImuData
import com.example.imu_cam.model.LocationInfo
import com.example.imu_cam.model.LocationSample
import com.example.imu_cam.model.SnapshotInfo
import com.example.imu_cam.model.TimestampMatrix3
import com.example.imu_cam.model.TimestampSensor
import com.google.gson.annotations.SerializedName

data class BackgroundQueryResult(
    @SerializedName("captureTimeMs") val captureTimeMs: Long,
    @SerializedName("windowMs") val windowMs: Long,
    @SerializedName("sessionDir") val sessionDir: String,
    val location: LocationInfo? = null,
    @SerializedName("rtkAvailable") val rtkAvailable: Boolean = false,
    @SerializedName("rtkHeadingDeg") val rtkHeadingDeg: Double? = null,
    @SerializedName("rtkState") val rtkState: String? = null,
    val imu: ImuData = ImuData(),
    val snapshot: SnapshotInfo? = null,
    @SerializedName("gpsTrack") val gpsTrack: List<LocationSample> = emptyList(),
    @SerializedName("rtkEvents") val rtkEvents: List<BackgroundRtkEventRecord> = emptyList(),
)

data class BackgroundRtkEventRecord(
    val type: String,
    @SerializedName("time_usec") val timeUsec: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitude: Double? = null,
    @SerializedName("headingDeg") val headingDeg: Double? = null,
    val state: String? = null,
    val source: String = "rtk",
)

data class BackgroundSessionInfo(
    @SerializedName("sessionId") val sessionId: String,
    @SerializedName("startTimeMs") val startTimeMs: Long,
    @SerializedName("endTimeMs") val endTimeMs: Long? = null,
    @SerializedName("rtkConnected") val rtkConnected: Boolean = false,
    val note: String = "Parallel GPS + IMU + RTK logging for OEM camera timestamp alignment",
)

internal data class JsonlImuLine(
    val t: Long,
    val ch: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val sn: Long? = null,
    val acc: Int? = null,
    val w: Double? = null,
    val extra: List<Double>? = null,
)

internal data class JsonlMatrixLine(
    val t: Long,
    val ch: String = "rotationMatrix",
    val v: List<Double>,
    val sn: Long? = null,
)

internal data class JsonlGpsLine(
    val t: Long,
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    @SerializedName("accuracy_m") val accuracyM: Float? = null,
    val provider: String? = null,
    val speed: Float? = null,
    val bearing: Float? = null,
    val source: String = "gps",
)

internal data class JsonlRtkLine(
    val t: Long,
    val type: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val alt: Double? = null,
    @SerializedName("headingDeg") val headingDeg: Double? = null,
    val state: String? = null,
    val source: String = "rtk",
    @SerializedName("raw_nmea") val rawNmea: String? = null,
)

internal fun TimestampSensor.toJsonlLine(channel: String): JsonlImuLine {
    return JsonlImuLine(
        t = timeUsec,
        ch = channel,
        x = x,
        y = y,
        z = z,
        sn = sensorTimeNsec,
        acc = accuracy,
        w = w,
        extra = extra,
    )
}

internal fun TimestampMatrix3.toJsonlLine(): JsonlMatrixLine {
    return JsonlMatrixLine(
        t = timeUsec,
        v = values,
        sn = sensorTimeNsec,
    )
}

internal fun LocationSample.toJsonlLine(): JsonlGpsLine {
    return JsonlGpsLine(
        t = timeUsec,
        lat = latitude,
        lon = longitude,
        alt = altitude,
        accuracyM = accuracyM,
        provider = provider,
        speed = speed,
        bearing = bearing,
    )
}
