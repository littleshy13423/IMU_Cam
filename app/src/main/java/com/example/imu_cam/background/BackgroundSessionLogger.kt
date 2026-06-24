package com.example.imu_cam.background

import android.content.Context
import com.example.imu_cam.model.LocationSample
import com.example.imu_cam.model.TimestampMatrix3
import com.example.imu_cam.model.TimestampSensor
import com.example.imu_cam.sensor.SensorDataManager
import com.example.imu_cam.util.StoragePaths
import com.google.gson.Gson
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class BackgroundSessionLogger(
    private val context: Context,
) {
    private val gson = Gson()
    private val sensorData = SensorDataManager.getInstance()

    private var sessionDir: File? = null
    private var imuWriter: BufferedWriter? = null
    private var matrixWriter: BufferedWriter? = null
    private var gpsWriter: BufferedWriter? = null

    private val imuLineCount = AtomicLong(0)
    private val gpsLineCount = AtomicLong(0)

    private val imuListener: (String, TimestampSensor) -> Unit = { channel, sample ->
        appendImu(channel, sample)
    }
    private val matrixListener: (TimestampMatrix3) -> Unit = { sample ->
        appendMatrix(sample)
    }
    private val locationListener: (LocationSample) -> Unit = { sample ->
        appendGps(sample)
    }

    fun startSession(): File {
        stopSession()
        val startMs = System.currentTimeMillis()
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        val sessionId = formatter.format(Date(startMs))
        val dir = File(StoragePaths.backgroundSessionsDirectory(context), sessionId)
        dir.mkdirs()
        sessionDir = dir
        imuWriter = openWriter(File(dir, "imu.jsonl"))
        matrixWriter = openWriter(File(dir, "matrix.jsonl"))
        gpsWriter = openWriter(File(dir, "gps.jsonl"))
        imuLineCount.set(0)
        gpsLineCount.set(0)

        val sessionInfo = BackgroundSessionInfo(
            sessionId = sessionId,
            startTimeMs = startMs,
            rtkConnected = false,
        )
        File(dir, "session.json").writeText(gson.toJson(sessionInfo))

        sensorData.addImuSampleListener(imuListener)
        sensorData.addRotationMatrixListener(matrixListener)
        sensorData.addLocationSampleListener(locationListener)

        BackgroundRecordingPreferences.setActiveSessionDir(context, dir.absolutePath)
        return dir
    }

    fun stopSession() {
        sensorData.removeImuSampleListener(imuListener)
        sensorData.removeRotationMatrixListener(matrixListener)
        sensorData.removeLocationSampleListener(locationListener)

        val dir = sessionDir
        if (dir != null) {
            runCatching {
                val infoFile = File(dir, "session.json")
                if (infoFile.exists()) {
                    val info = gson.fromJson(infoFile.readText(), BackgroundSessionInfo::class.java)
                    val updated = info.copy(
                        endTimeMs = System.currentTimeMillis(),
                        rtkConnected = false,
                    )
                    infoFile.writeText(gson.toJson(updated))
                }
            }
        }

        closeWriter(imuWriter)
        closeWriter(matrixWriter)
        closeWriter(gpsWriter)
        imuWriter = null
        matrixWriter = null
        gpsWriter = null
        sessionDir = null
        BackgroundRecordingPreferences.setActiveSessionDir(context, null)
    }

    fun currentSessionDir(): File? = sessionDir

    fun lineCounts(): Triple<Long, Long, Long> {
        return Triple(imuLineCount.get(), gpsLineCount.get(), 0L)
    }

    private fun appendImu(channel: String, sample: TimestampSensor) {
        writeLine(imuWriter, gson.toJson(sample.toJsonlLine(channel)))
        imuLineCount.incrementAndGet()
    }

    private fun appendMatrix(sample: TimestampMatrix3) {
        writeLine(matrixWriter, gson.toJson(sample.toJsonlLine()))
    }

    private fun appendGps(sample: LocationSample) {
        writeLine(gpsWriter, gson.toJson(sample.toJsonlLine()))
        gpsLineCount.incrementAndGet()
    }

    private fun openWriter(file: File): BufferedWriter {
        return BufferedWriter(FileWriter(file, true))
    }

    private fun writeLine(writer: BufferedWriter?, json: String) {
        val target = writer ?: return
        synchronized(target) {
            target.write(json)
            target.newLine()
            target.flush()
        }
    }

    private fun closeWriter(writer: BufferedWriter?) {
        runCatching { writer?.close() }
    }
}
