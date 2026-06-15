package com.example.imu_cam.sensor

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import com.example.imu_cam.model.ImuData
import com.example.imu_cam.model.ImuMeta
import com.example.imu_cam.model.LocationSample
import com.example.imu_cam.model.TimestampMatrix3
import com.example.imu_cam.model.TimestampSensor
import androidx.core.content.ContextCompat
import android.Manifest
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

class SensorDataManager private constructor(context: Context) : SensorEventListener, LocationListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val accelValues = FloatArray(3)
    private val magnetValues = FloatArray(3)
    private val gravityValues = FloatArray(3)
    private val rotationMatrix = FloatArray(9)
    private val remappedRotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var hasAccel = false
    private var hasMagnet = false
    private var hasGravitySensor = false

    private val maxBufferSize = 2000
    private val activeSensorNames = mutableListOf<String>()
    private val sensorAccuracy = mutableMapOf<Int, Int>()

    val accelerometerList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val gyroscopeList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val magnetometerList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val gravityList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val orientationList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val angleList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val linearAccelerationList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val rotationVectorList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val gameRotationVectorList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val accelerometerUncalibratedList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val gyroscopeUncalibratedList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val magnetometerUncalibratedList = ArrayDeque<TimestampSensor>(maxBufferSize)
    val rotationMatrixList = ArrayDeque<TimestampMatrix3>(maxBufferSize)
    val locationTrackList = ArrayDeque<LocationSample>(maxBufferSize)

    @Volatile
    private var lastLocation: Location? = null

    @Volatile
    var latestPitchDeg: Double? = null
        private set

    @Volatile
    var latestBuiltinHeadingDeg: Double? = null
        private set

    @Volatile
    var latestStability: String = "unknown"
        private set

    @Volatile
    var latestMagneticField: String = "unknown"
        private set

    private var started = false
    private var startRefCount = 0
    private val imuSampleListeners = java.util.concurrent.CopyOnWriteArraySet<(String, TimestampSensor) -> Unit>()
    private val rotationMatrixListeners = java.util.concurrent.CopyOnWriteArraySet<(TimestampMatrix3) -> Unit>()
    private val locationSampleListeners = java.util.concurrent.CopyOnWriteArraySet<(LocationSample) -> Unit>()

    @Synchronized
    fun start() {
        startRefCount++
        if (started) return
        started = true
        activeSensorNames.clear()
        registerSensor(Sensor.TYPE_ACCELEROMETER, SensorManager.SENSOR_DELAY_GAME, "accelerometer")
        registerSensor(Sensor.TYPE_GYROSCOPE, SensorManager.SENSOR_DELAY_GAME, "gyroscope")
        registerSensor(Sensor.TYPE_MAGNETIC_FIELD, SensorManager.SENSOR_DELAY_GAME, "magnetometer")
        registerSensor(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_GAME, "gravity")
        registerSensor(Sensor.TYPE_LINEAR_ACCELERATION, SensorManager.SENSOR_DELAY_GAME, "linearAcceleration")
        registerSensor(Sensor.TYPE_ROTATION_VECTOR, SensorManager.SENSOR_DELAY_GAME, "rotationVector")
        registerSensor(Sensor.TYPE_GAME_ROTATION_VECTOR, SensorManager.SENSOR_DELAY_GAME, "gameRotationVector")
        registerSensor(
            Sensor.TYPE_ACCELEROMETER_UNCALIBRATED,
            SensorManager.SENSOR_DELAY_GAME,
            "accelerometerUncalibrated",
        )
        registerSensor(
            Sensor.TYPE_GYROSCOPE_UNCALIBRATED,
            SensorManager.SENSOR_DELAY_GAME,
            "gyroscopeUncalibrated",
        )
        registerSensor(
            Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED,
            SensorManager.SENSOR_DELAY_GAME,
            "magnetometerUncalibrated",
        )
        startLocationUpdatesIfPermitted()
    }

    fun refreshLocationIfPermitted() {
        if (!started) return
        startLocationUpdatesIfPermitted()
    }

    @Synchronized
    fun stop() {
        if (startRefCount > 0) {
            startRefCount--
        }
        if (startRefCount > 0 || !started) return
        started = false
        sensorManager.unregisterListener(this)
        runCatching { locationManager.removeUpdates(this) }
    }

    fun isRunning(): Boolean = started

    fun addImuSampleListener(listener: (String, TimestampSensor) -> Unit) {
        imuSampleListeners.add(listener)
    }

    fun removeImuSampleListener(listener: (String, TimestampSensor) -> Unit) {
        imuSampleListeners.remove(listener)
    }

    fun addRotationMatrixListener(listener: (TimestampMatrix3) -> Unit) {
        rotationMatrixListeners.add(listener)
    }

    fun removeRotationMatrixListener(listener: (TimestampMatrix3) -> Unit) {
        rotationMatrixListeners.remove(listener)
    }

    fun addLocationSampleListener(listener: (LocationSample) -> Unit) {
        locationSampleListeners.add(listener)
    }

    fun removeLocationSampleListener(listener: (LocationSample) -> Unit) {
        locationSampleListeners.remove(listener)
    }

    fun getLastLocation(): Location? = lastLocation

    fun filterAroundTimestamp(
        source: List<TimestampSensor>,
        captureTimeMs: Long,
        windowMs: Long = SNAPSHOT_WINDOW_MS,
    ): List<TimestampSensor> {
        val centerUsec = captureTimeMs * 1000L
        val windowUsec = windowMs * 1000L
        return source.filter { abs(it.timeUsec - centerUsec) <= windowUsec }
    }

    fun filterMatrixAroundTimestamp(
        captureTimeMs: Long,
        windowMs: Long = SNAPSHOT_WINDOW_MS,
    ): List<TimestampMatrix3> {
        val centerUsec = captureTimeMs * 1000L
        val windowUsec = windowMs * 1000L
        return rotationMatrixList.filter { abs(it.timeUsec - centerUsec) <= windowUsec }
    }

    fun filterLocationAroundTimestamp(
        captureTimeMs: Long,
        windowMs: Long = CAPTURE_WINDOW_MS,
    ): List<LocationSample> {
        val centerUsec = captureTimeMs * 1000L
        val windowUsec = windowMs * 1000L
        return locationTrackList.filter { abs(it.timeUsec - centerUsec) <= windowUsec }
    }

    /** 快门时刻导出 IMU：内存缓冲全量 + 快门 ±captureWindow 的 GPS 轨迹。 */
    fun buildImuExport(captureTimeMs: Long): ImuData {
        val sampleCounts = linkedMapOf(
            "accelerometer" to accelerometerList.size,
            "gyroscope" to gyroscopeList.size,
            "magnetometer" to magnetometerList.size,
            "gravity" to gravityList.size,
            "orientation" to orientationList.size,
            "angle" to angleList.size,
            "linearAcceleration" to linearAccelerationList.size,
            "rotationVector" to rotationVectorList.size,
            "gameRotationVector" to gameRotationVectorList.size,
            "accelerometerUncalibrated" to accelerometerUncalibratedList.size,
            "gyroscopeUncalibrated" to gyroscopeUncalibratedList.size,
            "magnetometerUncalibrated" to magnetometerUncalibratedList.size,
            "rotationMatrix" to rotationMatrixList.size,
            "locationTrack" to locationTrackList.size,
        )
        val accuracyLabels = activeSensorNames.associateWith { name ->
            sensorTypeForName(name)?.let { sensorAccuracy[it] } ?: SensorManager.SENSOR_STATUS_UNRELIABLE
        }
        return ImuData(
            meta = ImuMeta(
                exportMode = "full_buffer",
                bufferCapacity = maxBufferSize,
                captureWindowMs = CAPTURE_WINDOW_MS,
                snapshotWindowMs = SNAPSHOT_WINDOW_MS,
                activeSensors = activeSensorNames.toList(),
                sampleCounts = sampleCounts,
                sensorAccuracy = accuracyLabels,
            ),
            orientation = orientationList.toList(),
            angle = angleList.toList(),
            accelerometer = accelerometerList.toList(),
            gyroscope = gyroscopeList.toList(),
            magnetometer = magnetometerList.toList(),
            gravity = gravityList.toList(),
            linearAcceleration = linearAccelerationList.toList(),
            rotationVector = rotationVectorList.toList(),
            gameRotationVector = gameRotationVectorList.toList(),
            accelerometerUncalibrated = accelerometerUncalibratedList.toList(),
            gyroscopeUncalibrated = gyroscopeUncalibratedList.toList(),
            magnetometerUncalibrated = magnetometerUncalibratedList.toList(),
            rotationMatrix = rotationMatrixList.toList(),
            locationTrack = filterLocationAroundTimestamp(captureTimeMs),
        )
    }

    fun buildSnapshot(captureTimeMs: Long): SnapshotValues {
        val filteredAngles = filterAroundTimestamp(angleList.toList(), captureTimeMs)
        val avgAngle = averageSensor(filteredAngles)
        val filteredGravity = filterAroundTimestamp(gravityList.toList(), captureTimeMs)
        val pitch = computePitchFromAngleSamples(avgAngle)
            ?: computePitchFromGravitySamples(filteredGravity)
            ?: latestPitchDeg
        val heading = avgAngle?.x?.let { normalizeHeadingDegrees(Math.toDegrees(it)) }
        return SnapshotValues(
            builtinHeadingDeg = heading ?: latestBuiltinHeadingDeg,
            pitchDeg = pitch,
            stability = latestStability,
            magneticField = latestMagneticField,
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        val timeMs = System.currentTimeMillis()
        val sample = createSample(event, timeMs)
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, accelValues, 0, 3)
                hasAccel = true
                pushSample(accelerometerList, sample, "accelerometer")
                updateDerivedOrientation(timeMs, event.timestamp)
                updateStability(sample)
                if (!hasGravitySensor) {
                    updatePitchFromGravityVector(accelValues)
                }
            }
            Sensor.TYPE_GYROSCOPE -> pushSample(gyroscopeList, sample, "gyroscope")
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, magnetValues, 0, 3)
                hasMagnet = true
                pushSample(magnetometerList, sample, "magnetometer")
                updateMagneticField(sample)
                updateDerivedOrientation(timeMs, event.timestamp)
            }
            Sensor.TYPE_GRAVITY -> {
                System.arraycopy(event.values, 0, gravityValues, 0, 3)
                pushSample(gravityList, sample, "gravity")
                if (!hasAccel || !hasMagnet) {
                    updatePitchFromGravityVector(gravityValues)
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> pushSample(linearAccelerationList, sample, "linearAcceleration")
            Sensor.TYPE_ROTATION_VECTOR -> pushSample(rotationVectorList, sample, "rotationVector")
            Sensor.TYPE_GAME_ROTATION_VECTOR -> pushSample(gameRotationVectorList, sample, "gameRotationVector")
            Sensor.TYPE_ACCELEROMETER_UNCALIBRATED -> pushSample(
                accelerometerUncalibratedList,
                sample,
                "accelerometerUncalibrated",
            )
            Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> pushSample(
                gyroscopeUncalibratedList,
                sample,
                "gyroscopeUncalibrated",
            )
            Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> pushSample(
                magnetometerUncalibratedList,
                sample,
                "magnetometerUncalibrated",
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        sensor?.type?.let { sensorAccuracy[it] = accuracy }
    }

    override fun onLocationChanged(location: Location) {
        lastLocation = location
        val sample = LocationSample(
            timeUsec = System.currentTimeMillis() * 1000L,
            latitude = location.latitude,
            longitude = location.longitude,
            altitude = location.altitude,
            accuracyM = location.accuracy,
            provider = location.provider,
            speed = location.speed,
            bearing = location.bearing,
        )
        pushLocationSample(sample)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    private fun registerSensor(type: Int, delay: Int, name: String) {
        sensorManager.getDefaultSensor(type)?.let { sensor ->
            if (type == Sensor.TYPE_GRAVITY) {
                hasGravitySensor = true
            }
            sensorManager.registerListener(this, sensor, delay)
            activeSensorNames.add(name)
            sensorAccuracy[type] = SensorManager.SENSOR_STATUS_UNRELIABLE
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdatesIfPermitted() {
        if (!hasLocationPermission()) return
        runCatching {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                1000L,
                0f,
                this,
            )
        }
        runCatching {
            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                1000L,
                0f,
                this,
            )
        }
        runCatching {
            lastLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun updateDerivedOrientation(timeMs: Long, sensorTimeNsec: Long) {
        if (!hasAccel || !hasMagnet) return
        if (!computeRemappedOrientation(orientationAngles)) return
        val orientationSample = TimestampSensor(
            timeUsec = timeMs * 1000L,
            sensorTimeNsec = sensorTimeNsec,
            accuracy = null,
            x = orientationAngles[0].toDouble(),
            y = orientationAngles[1].toDouble(),
            z = orientationAngles[2].toDouble(),
        )
        pushSample(orientationList, orientationSample, "orientation")
        pushSample(angleList, orientationSample.copy(), "angle")
        pushRotationMatrix(timeMs, sensorTimeNsec)
        latestBuiltinHeadingDeg = normalizeHeadingDegrees(Math.toDegrees(orientationAngles[0].toDouble()))
        latestPitchDeg = computePitchFromOrientation(orientationAngles)
    }

    private fun pushRotationMatrix(timeMs: Long, sensorTimeNsec: Long) {
        val matrixSample = TimestampMatrix3(
            timeUsec = timeMs * 1000L,
            sensorTimeNsec = sensorTimeNsec,
            values = remappedRotationMatrix.map { it.toDouble() },
        )
        if (rotationMatrixList.size >= maxBufferSize) {
            rotationMatrixList.removeFirst()
        }
        rotationMatrixList.addLast(matrixSample)
        rotationMatrixListeners.forEach { listener ->
            runCatching { listener(matrixSample) }
        }
    }

    private fun computeRemappedOrientation(outAngles: FloatArray): Boolean {
        if (!SensorManager.getRotationMatrix(rotationMatrix, null, accelValues, magnetValues)) {
            return false
        }
        if (!SensorManager.remapCoordinateSystem(
                rotationMatrix,
                SensorManager.AXIS_X,
                SensorManager.AXIS_Z,
                remappedRotationMatrix,
            )
        ) {
            return false
        }
        SensorManager.getOrientation(remappedRotationMatrix, outAngles)
        return true
    }

    private fun createSample(event: SensorEvent, timeMs: Long): TimestampSensor {
        val values = event.values
        val type = event.sensor.type
        val w = if (type == Sensor.TYPE_ROTATION_VECTOR || type == Sensor.TYPE_GAME_ROTATION_VECTOR) {
            values.getOrNull(3)?.toDouble()
        } else {
            null
        }
        val extraStart = if (w != null) 4 else 3
        val extra = if (values.size > extraStart) {
            values.copyOfRange(extraStart, values.size).map { it.toDouble() }
        } else if (values.size > 3 && w == null) {
            values.copyOfRange(3, values.size).map { it.toDouble() }
        } else {
            null
        }
        return TimestampSensor(
            timeUsec = timeMs * 1000L,
            sensorTimeNsec = event.timestamp,
            accuracy = sensorAccuracy[event.sensor.type],
            x = values[0].toDouble(),
            y = values[1].toDouble(),
            z = values[2].toDouble(),
            w = w,
            extra = extra,
        )
    }

    private fun sensorTypeForName(name: String): Int? = when (name) {
        "accelerometer" -> Sensor.TYPE_ACCELEROMETER
        "gyroscope" -> Sensor.TYPE_GYROSCOPE
        "magnetometer" -> Sensor.TYPE_MAGNETIC_FIELD
        "gravity" -> Sensor.TYPE_GRAVITY
        "linearAcceleration" -> Sensor.TYPE_LINEAR_ACCELERATION
        "rotationVector" -> Sensor.TYPE_ROTATION_VECTOR
        "gameRotationVector" -> Sensor.TYPE_GAME_ROTATION_VECTOR
        "accelerometerUncalibrated" -> Sensor.TYPE_ACCELEROMETER_UNCALIBRATED
        "gyroscopeUncalibrated" -> Sensor.TYPE_GYROSCOPE_UNCALIBRATED
        "magnetometerUncalibrated" -> Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED
        else -> null
    }

    private fun updatePitchFromGravityVector(values: FloatArray) {
        if (values.all { it == 0f }) return
        latestPitchDeg = computePitchFromGravityPortrait(values)
    }

    private fun computePitchFromOrientation(orientationAngles: FloatArray): Double {
        return Math.toDegrees(orientationAngles[1].toDouble()).coerceIn(-90.0, 90.0)
    }

    private fun computePitchFromAngleSamples(avgAngle: TimestampSensor?): Double? {
        return avgAngle?.y?.let { Math.toDegrees(it).coerceIn(-90.0, 90.0) }
    }

    private fun updateStability(accel: TimestampSensor) {
        val magnitude = sqrt(accel.x * accel.x + accel.y * accel.y + accel.z * accel.z)
        val delta = abs(magnitude - GRAVITY)
        latestStability = when {
            delta < 0.5 -> "good"
            delta < 1.5 -> "fair"
            else -> "poor"
        }
    }

    private fun updateMagneticField(sample: TimestampSensor) {
        val magnitude = sqrt(sample.x * sample.x + sample.y * sample.y + sample.z * sample.z)
        latestMagneticField = when {
            magnitude < 20 -> "weak"
            magnitude > 70 -> "strong"
            else -> "normal"
        }
    }

    private fun computePitchFromGravityPortrait(values: FloatArray): Double {
        val gx = values[0].toDouble()
        val gy = values[1].toDouble()
        val gz = values[2].toDouble()
        val horizontal = sqrt(gx * gx + gy * gy)
        return Math.toDegrees(atan2(-gz, horizontal)).coerceIn(-90.0, 90.0)
    }

    private fun computePitchFromGravitySamples(samples: List<TimestampSensor>): Double? {
        if (samples.isEmpty()) return null
        val avgX = samples.sumOf { it.x } / samples.size
        val avgY = samples.sumOf { it.y } / samples.size
        val avgZ = samples.sumOf { it.z } / samples.size
        return computePitchFromGravityPortrait(floatArrayOf(avgX.toFloat(), avgY.toFloat(), avgZ.toFloat()))
    }

    private fun pushSample(
        buffer: ArrayDeque<TimestampSensor>,
        sample: TimestampSensor,
        channel: String,
    ) {
        if (buffer.size >= maxBufferSize) {
            buffer.removeFirst()
        }
        buffer.addLast(sample)
        imuSampleListeners.forEach { listener ->
            runCatching { listener(channel, sample) }
        }
    }

    private fun pushLocationSample(sample: LocationSample) {
        if (locationTrackList.size >= maxBufferSize) {
            locationTrackList.removeFirst()
        }
        locationTrackList.addLast(sample)
        locationSampleListeners.forEach { listener ->
            runCatching { listener(sample) }
        }
    }

    data class SnapshotValues(
        val builtinHeadingDeg: Double?,
        val pitchDeg: Double?,
        val stability: String?,
        val magneticField: String?,
    )

    companion object {
        private const val SNAPSHOT_WINDOW_MS = 20L
        private const val CAPTURE_WINDOW_MS = 2000L
        private const val GRAVITY = 9.81

        @Volatile
        private var instance: SensorDataManager? = null

        fun init(context: Context) {
            if (instance == null) {
                synchronized(this) {
                    if (instance == null) {
                        instance = SensorDataManager(context.applicationContext)
                    }
                }
            }
        }

        fun getInstance(): SensorDataManager {
            return requireNotNull(instance) { "SensorDataManager not initialized" }
        }
    }
}

private fun averageSensor(samples: List<TimestampSensor>): TimestampSensor? {
    if (samples.isEmpty()) return null
    val count = samples.size.toDouble()
    return TimestampSensor(
        timeUsec = samples.map { it.timeUsec }.average().roundToInt().toLong(),
        x = samples.sumOf { it.x } / count,
        y = samples.sumOf { it.y } / count,
        z = samples.sumOf { it.z } / count,
    )
}

private fun normalizeHeadingDegrees(value: Double): Double {
    var angle = value % 360.0
    if (angle < 0) angle += 360.0
    return angle
}
