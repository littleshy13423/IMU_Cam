package com.example.imu_cam.background

import android.content.Context
import com.example.imu_cam.ImuCamApplication
import com.example.imu_cam.model.LocationSample
import com.example.imu_cam.model.TimestampMatrix3
import com.example.imu_cam.model.TimestampSensor
import com.example.imu_cam.sensor.SensorDataManager
import com.example.imu_cam.util.StoragePaths
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private var nmeaWriter: BufferedWriter? = null

    private val imuLineCount = AtomicLong(0)
    private val gpsLineCount = AtomicLong(0)
    private val nmeaLineCount = AtomicLong(0)

    private val imuListener: (String, TimestampSensor) -> Unit = { channel, sample ->
        appendImu(channel, sample)
    }
    private val matrixListener: (TimestampMatrix3) -> Unit = { sample ->
        appendMatrix(sample)
    }
    private val locationListener: (LocationSample) -> Unit = { sample ->
        appendGps(sample)
    }

    private var nmeaScope: CoroutineScope? = null
    private var nmeaJob: Job? = null
    private var timeSyncWriter: BufferedWriter? = null
    private var timeSyncJob: Job? = null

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

        val app = context.applicationContext as ImuCamApplication
        val sessionInfo = BackgroundSessionInfo(
            sessionId = sessionId,
            startTimeMs = startMs,
            rtkConnected = app.h11Connection.state.value.isConnected,
        )
        File(dir, "session.json").writeText(gson.toJson(sessionInfo))
        writeTimeSync(dir, app)

        sensorData.addImuSampleListener(imuListener)
        sensorData.addRotationMatrixListener(matrixListener)
        sensorData.addLocationSampleListener(locationListener)

        startNmeaListener()
        startTimeSyncLog(app)

        BackgroundRecordingPreferences.setActiveSessionDir(context, dir.absolutePath)
        return dir
    }

    fun stopSession() {
        sensorData.removeImuSampleListener(imuListener)
        sensorData.removeRotationMatrixListener(matrixListener)
        sensorData.removeLocationSampleListener(locationListener)

        stopNmeaListener()
        stopTimeSyncLog()

        val dir = sessionDir
        if (dir != null) {
            runCatching {
                val infoFile = File(dir, "session.json")
                if (infoFile.exists()) {
                    val info = gson.fromJson(infoFile.readText(), BackgroundSessionInfo::class.java)
                    val app = context.applicationContext as ImuCamApplication
                    val updated = info.copy(
                        endTimeMs = System.currentTimeMillis(),
                        rtkConnected = app.h11Connection.state.value.isConnected,
                    )
                    infoFile.writeText(gson.toJson(updated))
                }
            }
            writeTimeSync(dir, context.applicationContext as ImuCamApplication)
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
        return Triple(imuLineCount.get(), gpsLineCount.get(), nmeaLineCount.get())
    }

    private fun writeTimeSync(dir: File, app: ImuCamApplication) {
        val state = app.timeSyncTracker.state()
        val json = gson.toJson(mapOf(
            "wallTimeMs" to System.currentTimeMillis(),
            "offsetMs" to state.offsetMs,
            "quality" to state.quality.name,
            "iqrMs" to state.iqrMs,
            "sampleCount" to state.sampleCount,
        ))
        val stable = File(dir, "time_sync.json")
        val tmp = File(dir, "time_sync.json.tmp")
        tmp.writeText(json)
        if (stable.exists()) stable.delete()
        tmp.renameTo(stable)
    }

    private fun startTimeSyncLog(app: ImuCamApplication) {
        val dir = sessionDir ?: return
        val sessionStartMs = System.currentTimeMillis()
        timeSyncWriter = openWriter(File(dir, "time_sync.csv"))
        timeSyncWriter?.let { w ->
            synchronized(w) { w.write("wall_time_ms,gps_fix_time_ms,fix_age_ms,clock_error_ms,provider,accuracy_m\n"); w.flush() }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var lastLoggedFixMs = 0L
        timeSyncJob = scope.launch {
            try {
                while (isActive) {
                    val fix = app.phoneGpsTracker.lastFix
                    if (fix != null && fix.wallTimeMs >= sessionStartMs && fix.wallTimeMs != lastLoggedFixMs) {
                        lastLoggedFixMs = fix.wallTimeMs
                        timeSyncWriter?.let { w ->
                            synchronized(w) {
                                w.write("${fix.wallTimeMs},${fix.gpsTimeMs},${fix.fixAgeMs},${fix.clockErrorMs},gps,${fix.accuracyM}\n")
                                w.flush()
                            }
                        }
                    }
                    kotlinx.coroutines.delay(10_000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }
    }

    private fun stopTimeSyncLog() {
        timeSyncJob?.cancel()
        timeSyncJob = null
        closeWriter(timeSyncWriter)
        timeSyncWriter = null
    }

    private fun startNmeaListener() {
        val dir = sessionDir ?: return
        nmeaWriter = openWriter(File(dir, "raw_nmea.csv"))
        nmeaLineCount.set(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        nmeaScope = scope
        val app = context.applicationContext as ImuCamApplication
        nmeaJob = scope.launch {
            try {
                app.h11Connection.rawNmea.collect { line ->
                    try {
                        val w = nmeaWriter ?: return@collect
                        synchronized(w) {
                            w.write("${System.currentTimeMillis()},$line\n")
                            w.flush()
                        }
                        nmeaLineCount.incrementAndGet()
                    } catch (e: Exception) {
                        android.util.Log.w("BgSessionLogger", "NMEA write failed: ${e.message}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("BgSessionLogger", "NMEA collection error: ${e.message}")
            }
        }
    }

    private fun stopNmeaListener() {
        nmeaJob?.cancel()
        nmeaJob = null
        nmeaScope?.cancel()
        nmeaScope = null
        closeWriter(nmeaWriter)
        nmeaWriter = null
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
