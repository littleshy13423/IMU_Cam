package com.example.imu_cam.background

import com.example.imu_cam.model.ImuData
import com.example.imu_cam.model.LocationInfo
import com.example.imu_cam.model.LocationSample
import com.example.imu_cam.model.SnapshotInfo
import com.example.imu_cam.model.TimestampMatrix3
import com.example.imu_cam.model.TimestampSensor
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

object BackgroundLogQuery {

    private val gson = Gson()
    private const val DEFAULT_WINDOW_MS = 1000L

    fun queryAround(
        sessionDir: File,
        captureTimeMs: Long,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): BackgroundQueryResult {
        val centerUsec = captureTimeMs * 1000L
        val windowUsec = windowMs * 1000L
        val imuByChannel = linkedMapOf<String, MutableList<TimestampSensor>>()
        val matrices = mutableListOf<TimestampMatrix3>()
        val gpsTrack = mutableListOf<LocationSample>()
        val rtkEvents = mutableListOf<BackgroundRtkEventRecord>()

        readJsonl(File(sessionDir, "imu.jsonl")) { line ->
            val json = JsonParser.parseString(line).asJsonObject
            val t = json.get("t").asLong
            if (abs(t - centerUsec) > windowUsec) return@readJsonl
            val channel = json.get("ch").asString
            val sample = TimestampSensor(
                timeUsec = t,
                x = json.get("x").asDouble,
                y = json.get("y").asDouble,
                z = json.get("z").asDouble,
                sensorTimeNsec = json.get("sn")?.takeIf { !it.isJsonNull }?.asLong,
                accuracy = json.get("acc")?.takeIf { !it.isJsonNull }?.asInt,
                w = json.get("w")?.takeIf { !it.isJsonNull }?.asDouble,
                extra = json.get("extra")?.takeIf { !it.isJsonNull }?.asJsonArray?.map { it.asDouble },
            )
            imuByChannel.getOrPut(channel) { mutableListOf() }.add(sample)
        }

        readJsonl(File(sessionDir, "matrix.jsonl")) { line ->
            val json = JsonParser.parseString(line).asJsonObject
            val t = json.get("t").asLong
            if (abs(t - centerUsec) > windowUsec) return@readJsonl
            matrices.add(
                TimestampMatrix3(
                    timeUsec = t,
                    values = json.get("v").asJsonArray.map { it.asDouble },
                    sensorTimeNsec = json.get("sn")?.takeIf { !it.isJsonNull }?.asLong,
                ),
            )
        }

        readJsonl(File(sessionDir, "gps.jsonl")) { line ->
            val json = JsonParser.parseString(line).asJsonObject
            val t = json.get("t").asLong
            if (abs(t - centerUsec) > windowUsec) return@readJsonl
            gpsTrack.add(
                LocationSample(
                    timeUsec = t,
                    latitude = json.get("lat").asDouble,
                    longitude = json.get("lon").asDouble,
                    altitude = json.get("alt")?.takeIf { !it.isJsonNull }?.asDouble,
                    accuracyM = json.get("accuracy_m")?.takeIf { !it.isJsonNull }?.asFloat,
                    provider = json.get("provider")?.takeIf { !it.isJsonNull }?.asString,
                    speed = json.get("speed")?.takeIf { !it.isJsonNull }?.asFloat,
                    bearing = json.get("bearing")?.takeIf { !it.isJsonNull }?.asFloat,
                ),
            )
        }

        var rtkHeading: Double? = null
        var rtkState: String? = null
        var rtkLocation: LocationInfo? = null

        readJsonl(File(sessionDir, "rtk.jsonl")) { line ->
            val json = JsonParser.parseString(line).asJsonObject
            val t = json.get("t").asLong
            if (abs(t - centerUsec) > windowUsec) return@readJsonl
            val type = json.get("type").asString
            val record = BackgroundRtkEventRecord(
                type = type,
                timeUsec = t,
                latitude = json.get("lat")?.takeIf { !it.isJsonNull }?.asDouble,
                longitude = json.get("lon")?.takeIf { !it.isJsonNull }?.asDouble,
                altitude = json.get("alt")?.takeIf { !it.isJsonNull }?.asDouble,
                headingDeg = json.get("headingDeg")?.takeIf { !it.isJsonNull }?.asDouble,
                state = json.get("state")?.takeIf { !it.isJsonNull }?.asString,
            )
            rtkEvents.add(record)
            when (type) {
                "hdt" -> rtkHeading = record.headingDeg
                "heading_state" -> rtkState = record.state
                "gga" -> if (record.latitude != null && record.longitude != null) {
                    rtkLocation = LocationInfo(
                        latitude = record.latitude,
                        longitude = record.longitude,
                        altitude = record.altitude,
                        source = "rtk",
                    )
                }
            }
        }

        val angles = imuByChannel["angle"].orEmpty()
        val gravity = imuByChannel["gravity"].orEmpty()
        val snapshot = buildSnapshotFromParsed(angles, gravity, rtkHeading)

        val gpsLocation = gpsTrack.minByOrNull { abs(it.timeUsec - centerUsec) }?.let {
            LocationInfo(
                latitude = it.latitude,
                longitude = it.longitude,
                altitude = it.altitude,
                source = "gps",
            )
        }

        return BackgroundQueryResult(
            captureTimeMs = captureTimeMs,
            windowMs = windowMs,
            sessionDir = sessionDir.absolutePath,
            location = rtkLocation ?: gpsLocation,
            rtkAvailable = rtkEvents.isNotEmpty(),
            rtkHeadingDeg = rtkHeading,
            rtkState = rtkState,
            imu = ImuData(
                orientation = imuByChannel["orientation"].orEmpty(),
                angle = imuByChannel["angle"].orEmpty(),
                accelerometer = imuByChannel["accelerometer"].orEmpty(),
                gyroscope = imuByChannel["gyroscope"].orEmpty(),
                magnetometer = imuByChannel["magnetometer"].orEmpty(),
                gravity = imuByChannel["gravity"].orEmpty(),
                linearAcceleration = imuByChannel["linearAcceleration"].orEmpty(),
                rotationVector = imuByChannel["rotationVector"].orEmpty(),
                gameRotationVector = imuByChannel["gameRotationVector"].orEmpty(),
                accelerometerUncalibrated = imuByChannel["accelerometerUncalibrated"].orEmpty(),
                gyroscopeUncalibrated = imuByChannel["gyroscopeUncalibrated"].orEmpty(),
                magnetometerUncalibrated = imuByChannel["magnetometerUncalibrated"].orEmpty(),
                rotationMatrix = matrices,
                locationTrack = gpsTrack,
            ),
            snapshot = SnapshotInfo(
                builtinHeadingDeg = snapshot.builtinHeadingDeg,
                externalHeadingDeg = rtkHeading,
                pitchDeg = snapshot.pitchDeg,
                stability = snapshot.stability,
                magneticField = snapshot.magneticField,
            ),
            gpsTrack = gpsTrack,
            rtkEvents = rtkEvents,
        )
    }

    fun exportAround(
        sessionDir: File,
        captureTimeMs: Long,
        outputFile: File,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): BackgroundQueryResult {
        val result = queryAround(sessionDir, captureTimeMs, windowMs)
        outputFile.parentFile?.mkdirs()
        outputFile.writeText(gson.toJson(result))
        return result
    }

    fun latestSessionDir(sessionsRoot: File): File? {
        if (!sessionsRoot.isDirectory) return null
        return sessionsRoot.listFiles()
            ?.filter { it.isDirectory && File(it, "session.json").exists() }
            ?.maxByOrNull { it.lastModified() }
    }

    private inline fun readJsonl(file: File, crossinline block: (String) -> Unit) {
        if (!file.exists()) return
        file.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.forEach { line ->
                runCatching { block(line) }
            }
        }
    }

    private fun buildSnapshotFromParsed(
        angles: List<TimestampSensor>,
        gravity: List<TimestampSensor>,
        rtkHeading: Double?,
    ): SnapshotInfo {
        val avgAngle = averageSensor(angles)
        val avgGravity = averageSensor(gravity)
        val pitch = avgAngle?.y?.let { Math.toDegrees(it).coerceIn(-90.0, 90.0) }
            ?: avgGravity?.let { sample ->
                val horizontal = sqrt(sample.x * sample.x + sample.y * sample.y)
                Math.toDegrees(atan2(-sample.z, horizontal)).coerceIn(-90.0, 90.0)
            }
        val heading = avgAngle?.x?.let { normalizeHeading(Math.toDegrees(it)) }
        return SnapshotInfo(
            builtinHeadingDeg = heading,
            externalHeadingDeg = rtkHeading,
            pitchDeg = pitch,
        )
    }

    private fun averageSensor(samples: List<TimestampSensor>): TimestampSensor? {
        if (samples.isEmpty()) return null
        val count = samples.size.toDouble()
        return TimestampSensor(
            timeUsec = samples.map { it.timeUsec }.average().toLong(),
            x = samples.sumOf { it.x } / count,
            y = samples.sumOf { it.y } / count,
            z = samples.sumOf { it.z } / count,
        )
    }

    private fun normalizeHeading(value: Double): Double {
        var angle = value % 360.0
        if (angle < 0) angle += 360.0
        return angle
    }
}
