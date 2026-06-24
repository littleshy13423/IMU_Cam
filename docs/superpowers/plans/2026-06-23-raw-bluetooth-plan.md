# Raw Bluetooth Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the SDK-based RTK pipeline with raw Bluetooth NMEA logging + phone GPS time sync, removing all on-device NMEA parsing, NTRIP, and RTK heading extraction.

**Architecture:** Three new classes (`H11RawConnection`, `PhoneGpsTracker`, `TimeSyncTracker`) replace `RtkBluetoothManager` + `NtripClient` + `RtkDataManager`. Old files are deleted after all consumers are updated. Camera UI strips RTK fields. Settings UI kept as-is (backed by new connection class).

**Tech Stack:** Android SDK (Bluetooth SPP, LocationManager), Kotlin coroutines (StateFlow, SharedFlow), Gson (unchanged).

---

## File Structure

### New files
- `app/src/main/java/com/example/imu_cam/rtk/H11RawConnection.kt` — Bluetooth SPP connect/read/disconnect + NMEA CSV logging
- `app/src/main/java/com/example/imu_cam/rtk/PhoneGpsTracker.kt` — Phone GPS listener for clock error (port from `h11_raw_spp`)
- `app/src/main/java/com/example/imu_cam/rtk/TimeSyncTracker.kt` — In-memory rolling median/IQR clock error estimator (port from `h11_raw_spp`, modified)

### Modified files (in dependency order)
1. `util/StoragePaths.kt` — add `rawLogsDirectory()`
2. `ui/camera/CameraViewModel.kt` — remove rtkData references
3. `ui/camera/CameraScreen.kt` — remove RTK status fields from UI
4. `background/BackgroundSessionLogger.kt` — stub RTK listener
5. `storage/CaptureStorage.kt` — remove RTK location preference, keep phone GPS
6. `background/BackgroundRecordingController.kt` — replace RtkDataManager refs
7. `ui/settings/SettingsViewModel.kt` — replace RtkBluetoothManager + RtkDataManager with H11RawConnection
8. `ImuCamApplication.kt` — init new components
9. `AndroidManifest.xml` — remove unused permissions

### Deleted files (after all consumers are updated)
- `rtk/RtkBluetoothManager.kt`
- `rtk/NtripClient.kt`
- `rtk/RtkDataManager.kt`

---

### Task 1: Add `rawLogsDirectory()` to StoragePaths

**Files:**
- Modify: `util/StoragePaths.kt`

- [ ] **Step 1: Add `rawLogsDirectory()` method**

Add after `backgroundExportsDirectory()`:

```kotlin
fun rawLogsDirectory(context: Context): File {
    val dir = File(captureDirectory(context), "raw_logs")
    ensureWritable(dir)
    return dir
}
```

- [ ] **Step 2: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/util/StoragePaths.kt
git commit -m "feat: add rawLogsDirectory for NMEA + GPS time sync logs"
```

---

### Task 2: Create `PhoneGpsTracker.kt`

**Files:**
- Create: `rtk/PhoneGpsTracker.kt`

Port from `h11_raw_spp` (`/home/carl/src/android/h11_raw_spp/app/src/main/java/com/example/h11_raw_spp/PhoneGpsTracker.kt`).

- [ ] **Step 1: Create the file**

Package: `com.example.imu_cam.rtk`

```kotlin
package com.example.imu_cam.rtk

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tracks phone GPS fix timestamps and calculates clock error vs GPS UTC.
 * No location data is stored — only timestamps.
 *
 * Logs to: {logDir}/phone_gps_yyyyMMdd_HHmmss.csv
 * Format: wall_time_ms,gps_fix_time_ms,fix_age_ms,clock_error_ms,provider,accuracy_m
 *
 * phone_clock_error = wall_time_ms - gps_fix_time_ms - fix_age_ms
 */
class PhoneGpsTracker(
    private val appContext: Context,
    private val logDir: String,
    private val onNewFix: ((Long, Long, Long, Float) -> Unit)? = null,
) {
    private val TAG = "PhoneGpsTracker"
    private var fileWriter: BufferedWriter? = null
    private val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    private val locationListener = object : android.location.LocationListener {
        override fun onLocationChanged(location: Location) {
            logFix(location)
        }
        override fun onProviderDisabled(provider: String) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    fun start() {
        try {
            File(logDir).mkdirs()
            val fileName = "phone_gps_${fmt.format(Date())}.csv"
            fileWriter = File(File(logDir), fileName).bufferedWriter()
            fileWriter?.write("wall_time_ms,gps_fix_time_ms,fix_age_ms,clock_error_ms,provider,accuracy_m\n")
            Log.d(TAG, "Logging phone GPS to $fileName")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open phone GPS log: ${e.message}")
        }
        try {
            val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, locationListener)
        } catch (e: SecurityException) {
            Log.w(TAG, "Location permission not granted")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to request location updates: ${e.message}")
        }
    }

    fun stop() {
        try {
            val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.removeUpdates(locationListener)
        } catch (_: Exception) {}
        try {
            fileWriter?.close()
        } catch (_: Exception) {}
        fileWriter = null
    }

    private fun logFix(loc: Location) {
        val nowWall = System.currentTimeMillis()
        val nowBoot = SystemClock.elapsedRealtimeNanos()
        val fixBoot = loc.elapsedRealtimeNanos
        val fixAgeMs = (nowBoot - fixBoot) / 1_000_000L
        val clockErrorMs = nowWall - loc.time - fixAgeMs
        val acc = loc.accuracy
        val line = "$nowWall,${loc.time},$fixAgeMs,$clockErrorMs,gps,$acc"
        try {
            fileWriter?.let { w ->
                w.write(line)
                w.write("\n")
                w.flush()
            }
            Log.d(TAG, "PHONE_GPS|${loc.time}|now=${nowWall}|clock_error=${clockErrorMs}ms|acc=${acc}m")
            onNewFix?.invoke(nowWall, loc.time, fixAgeMs, acc)
        } catch (_: Exception) {}
    }
}
```

- [ ] **Step 2: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/rtk/PhoneGpsTracker.kt
git commit -m "feat: add PhoneGpsTracker for GPS time sync"
```

---

### Task 3: Create `TimeSyncTracker.kt`

**Files:**
- Create: `rtk/TimeSyncTracker.kt`

Port from `h11_raw_spp`, **modified** — in-memory only, no file output.

- [ ] **Step 1: Create the file**

```kotlin
package com.example.imu_cam.rtk

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.min

class TimeSyncTracker {
    private val TAG = "TimeSync"
    private val maxSamples = 200
    private val validMin = -5000L
    private val validMax = 5000L
    private val minForGood = 10

    private val samples = mutableListOf<Long>()

    private var currentMedian = 0L
    private var currentIqr = 0L
    private var currentQuality = Quality.STARTING
    private var lastQuality = Quality.STARTING
    private var lastFixTime = 0L

    private val _syncState = MutableStateFlow(SyncState(0, Quality.STARTING, 0, 0))
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    enum class Quality {
        STARTING,
        COLLECTING,
        GOOD,
        DEGRADED,
        BAD,
    }

    data class SyncState(
        val offsetMs: Long,
        val quality: Quality,
        val iqrMs: Long,
        val sampleCount: Int,
    )

    fun reset() {
        samples.clear()
        currentMedian = 0
        currentIqr = 0
        currentQuality = Quality.STARTING
        lastQuality = Quality.STARTING
        lastFixTime = 0
        emitState()
    }

    fun addFix(wallTimeMs: Long, gpsTimeMs: Long, fixAgeMs: Long, accuracyMeters: Float) {
        if (fixAgeMs > 200) return
        if (accuracyMeters > 50f) return
        val clockError = wallTimeMs - gpsTimeMs - fixAgeMs
        if (clockError !in validMin..validMax) return
        lastFixTime = wallTimeMs
        samples.add(clockError)
        if (samples.size > maxSamples) {
            samples.removeAt(0)
        }
        recompute()
    }

    fun heartbeat(nowMs: Long) {
        val sinceFix = nowMs - lastFixTime
        if (samples.isEmpty()) {
            Log.d(TAG, "HEARTBEAT|waiting for first GPS fix|since_start=${nowMs / 1000}s")
        } else {
            Log.d(TAG, "HEARTBEAT|offset=${currentMedian}ms|quality=${currentQuality}|samples=${samples.size}|since_last_fix=${sinceFix / 1000}s")
        }
    }

    fun state(): SyncState = SyncState(currentMedian, currentQuality, currentIqr, samples.size)
    fun currentOffsetMs(): Long = currentMedian
    fun isReady(): Boolean = currentQuality >= Quality.GOOD

    private fun recompute() {
        if (samples.isEmpty()) {
            currentMedian = 0
            currentIqr = 0
            currentQuality = Quality.STARTING
            return
        }
        val sorted = samples.sorted()
        val n = sorted.size
        currentMedian = sorted[n / 2]
        val q1 = sorted[n / 4]
        val q3 = sorted[min(3 * n / 4, n - 1)]
        currentIqr = q3 - q1
        currentQuality = when {
            n < 5 -> Quality.STARTING
            n < minForGood -> Quality.COLLECTING
            currentIqr < 20 -> Quality.GOOD
            currentIqr < 50 -> Quality.DEGRADED
            else -> Quality.BAD
        }
        emitState()
        if (currentQuality != lastQuality) {
            val msg = "${lastQuality}→${currentQuality}|median=${currentMedian}ms|iqr=${currentIqr}ms"
            Log.d(TAG, "QUALITY|$msg|samples=${n}")
            lastQuality = currentQuality
        }
    }

    private fun emitState() {
        _syncState.value = SyncState(currentMedian, currentQuality, currentIqr, samples.size)
    }
}
```

- [ ] **Step 2: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/rtk/TimeSyncTracker.kt
git commit -m "feat: add TimeSyncTracker for in-memory clock error estimation"
```

---

### Task 4: Create `H11RawConnection.kt`

**Files:**
- Create: `rtk/H11RawConnection.kt`

- [ ] **Step 1: Create the file**

```kotlin
package com.example.imu_cam.rtk

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.example.imu_cam.util.StoragePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class RawConnectionState(
    val isConnected: Boolean = false,
    val deviceName: String = "",
    val deviceAddress: String = "",
    val serialNumber: String = "",
    val nmeaLineCount: Int = 0,
    val connectionMessage: String = "未接続",
    val errorMessage: String? = null,
)

class H11RawConnection(
    private val context: Context,
) {
    companion object {
        private const val TAG = "H11RawConnection"
        private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val DEVICESN_COMMAND = "AT+DEVICESN=GET"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(RawConnectionState())
    val state: StateFlow<RawConnectionState> = _state.asStateFlow()

    private val _rawNmea = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val rawNmea: SharedFlow<String> = _rawNmea.asSharedFlow()

    private var socket: BluetoothSocket? = null
    private var readJob: Job? = null
    private var csvWriter: BufferedWriter? = null

    @SuppressLint("MissingPermission")
    fun refreshPairedDevices(): List<BluetoothDevice> {
        val adapter = bluetoothAdapter() ?: return emptyList()
        return adapter.bondedDevices?.toList().orEmpty()
    }

    @SuppressLint("MissingPermission")
    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        disconnect()
        scope.launch {
            runCatching {
                _state.update { it.copy(connectionMessage = "正在接続 ${device.name ?: device.address}...") }
                val adapter = bluetoothAdapter() ?: error("蓝牙不可用")
                if (!adapter.isEnabled) error("请先开启蓝牙")
                val sppSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                adapter.cancelDiscovery()
                sppSocket.connect()
                socket = sppSocket
                _state.update {
                    it.copy(
                        isConnected = true,
                        deviceName = device.name ?: "",
                        deviceAddress = device.address,
                        connectionMessage = "已接続 ${device.name ?: device.address}",
                        nmeaLineCount = 0,
                        errorMessage = null,
                    )
                }
                openCsvLog()
                sendInitialCommand(sppSocket)
                startReadLoop(sppSocket)
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        isConnected = false,
                        connectionMessage = "接続失敗: ${error.message}",
                        errorMessage = error.message,
                    )
                }
            }
        }
    }

    fun disconnect() {
        readJob?.cancel()
        readJob = null
        closeCsvLog()
        runCatching { socket?.close() }
        socket = null
        _state.update { RawConnectionState() }
    }

    private fun sendInitialCommand(socket: BluetoothSocket) {
        runCatching {
            val cmd = "$DEVICESN_COMMAND\r\n"
            socket.outputStream.write(cmd.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
        }
    }

    private fun startReadLoop(socket: BluetoothSocket) {
        readJob = scope.launch {
            try {
                val reader = BufferedReader(InputStreamReader(socket.inputStream))
                while (isActive) {
                    while (isActive && reader.ready().not()) {
                        kotlinx.coroutines.delay(50)
                    }
                    if (!isActive) break
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) continue
                    val wallTimeMs = System.currentTimeMillis()
                    writeCsvLine(wallTimeMs, line)
                    if (line.startsWith("$DEVICESN_COMMAND,")) {
                        val sn = line.removePrefix("$DEVICESN_COMMAND,").trim()
                        _state.update { it.copy(serialNumber = sn) }
                    }
                    if (line.startsWith("$")) {
                        _state.update { it.copy(nmeaLineCount = it.nmeaLineCount + 1) }
                    }
                    _rawNmea.tryEmit(line)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SecurityException) {
                _state.update { it.copy(errorMessage = "权限错误: ${e.message}") }
            } catch (e: Exception) {
                _state.update { it.copy(errorMessage = "读取错误: ${e.message}") }
            } finally {
                _state.update { it.copy(isConnected = false) }
            }
        }
    }

    private fun openCsvLog() {
        try {
            val dir = StoragePaths.rawLogsDirectory(context)
            dir.mkdirs()
            val fileName = "nmea_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.csv"
            csvWriter = File(File(dir), fileName).bufferedWriter()
            csvWriter?.write("wall_time_ms,nmea_sentence\n")
            Log.d(TAG, "Logging NMEA to $fileName")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open NMEA log: ${e.message}")
        }
    }

    private fun closeCsvLog() {
        try {
            csvWriter?.close()
        } catch (_: Exception) {}
        csvWriter = null
    }

    private fun writeCsvLine(wallTimeMs: Long, nmeaLine: String) {
        try {
            csvWriter?.let { w ->
                synchronized(w) {
                    w.write("$wallTimeMs,$nmeaLine")
                    w.write("\n")
                    w.flush()
                }
            }
        } catch (_: Exception) {}
    }

    private fun bluetoothAdapter(): BluetoothAdapter? {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }
}
```

- [ ] **Step 2: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/rtk/H11RawConnection.kt
git commit -m "feat: add H11RawConnection for raw Bluetooth NMEA logging"
```

---

### Task 5: Remove RTK references from `CameraViewModel`

**Files:**
- Modify: `ui/camera/CameraViewModel.kt`

- [ ] **Step 1: Remove `rtkData` import (line 19)**

Delete:
```kotlin
import com.example.imu_cam.rtk.RtkDataManager
```

- [ ] **Step 2: Remove `rtkData` field (line 66)**

Delete:
```kotlin
private val rtkData = RtkDataManager.getInstance()
```

- [ ] **Step 3: Remove `externalHeading` and `rtkState` from `CameraUiState` (lines 52-53)**

Delete:
```kotlin
val externalHeading: String? = null,
val rtkState: String? = null,
```

- [ ] **Step 4: Remove RTK reads from `startStatusUpdates()` (lines 333-340)**

Change from:
```kotlin
val external = if (rtkData.isRtkOrientationAvailable()) {
    rtkData.latestHeadingDeg()?.let { String.format("%.1f°", it) }
} else {
    null
}
val rtkState = if (rtkData.isBluetoothStarted && rtkData.latestHeadingState() != null) {
    mapRtkState(rtkData.latestHeadingState())
} else {
    null
}
_uiState.update {
    it.copy(
        pitchDeg = pitch,
        stability = stability,
        magneticField = magnetic,
        builtinHeading = builtin,
        externalHeading = external,
        rtkState = rtkState,
    )
}
```
to:
```kotlin
_uiState.update {
    it.copy(
        pitchDeg = pitch,
        stability = stability,
        magneticField = magnetic,
        builtinHeading = builtin,
    )
}
```

- [ ] **Step 5: Remove `mapRtkState()` method (lines 378-383)**

Delete:
```kotlin
private fun mapRtkState(state: String?): String = when (state) {
    "NARROW_INT" -> "固定解"
    "NARROW_FLOAT" -> "浮動点解"
    "NONE" -> "定向無効"
    else -> state ?: "--"
}
```

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/ui/camera/CameraViewModel.kt
git commit -m "refactor: remove RTK references from CameraViewModel"
```

---

### Task 6: Remove RTK status display from `CameraScreen`

**Files:**
- Modify: `ui/camera/CameraScreen.kt`

- [ ] **Step 1: Remove `externalHeading` from heading line (lines 228-235)**

Replace:
```kotlin
Text(
    text = buildString {
        append("内置方向: ${state.builtinHeading}")
        state.externalHeading?.let { append("  │ 外部方向: $it") }
    },
    color = Color.White,
    style = MaterialTheme.typography.bodySmall,
)
```
with:
```kotlin
Text(
    text = "内置方向: ${state.builtinHeading}",
    color = Color.White,
    style = MaterialTheme.typography.bodySmall,
)
```

- [ ] **Step 2: Remove `rtkState` block (lines 236-242)**

Delete:
```kotlin
state.rtkState?.let { rtkState ->
    Text(
        text = "数据状态: $rtkState",
        color = if (rtkState == "浮点解") Color.Yellow else Color.White,
        style = MaterialTheme.typography.bodySmall,
    )
}
```

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/ui/camera/CameraScreen.kt
git commit -m "refactor: remove RTK status from CameraScreen UI"
```

---

### Task 7: Stub RTK listener in `BackgroundSessionLogger`

**Files:**
- Modify: `background/BackgroundSessionLogger.kt`

- [ ] **Step 1: Remove RTK listener and `rtkData` field + references**

Delete the `rtkListener` field:
```kotlin
private val rtkListener: (RtkLogEvent) -> Unit = { event ->
    appendRtk(event)
}
```
and the `rtkData` field:
```kotlin
private val rtkData = RtkDataManager.getInstance()
```

Also replace all `rtkData.isBluetoothStarted` references with `false`:
- In `startSession()` (around line 69): `rtkConnected = rtkData.isBluetoothStarted` → `rtkConnected = false`
- In `stopSession()` (around lines 96-97): `rtkConnected = rtkData.isBluetoothStarted` → `rtkConnected = false`

In `startSession()`, remove:
```kotlin
rtkData.addRtkEventListener(rtkListener)
```

In `stopSession()`, remove:
```kotlin
rtkData.removeRtkEventListener(rtkListener)
```

- [ ] **Step 2: Remove `appendRtk()` method and `rtkLineCount`**

Delete the entire `appendRtk()` method (lines 135-160).

Delete the `rtkLineCount` field (line 35):
```kotlin
private val rtkLineCount = AtomicLong(0)
```

Update `lineCounts()` return (line 117-119) — change `Triple(imuLineCount.get(), gpsLineCount.get(), rtkLineCount.get())` to `Triple(imuLineCount.get(), gpsLineCount.get(), 0L)`.

- [ ] **Step 4: Remove orphaned imports and dead `rtkWriter` code**

Remove imports for `RtkDataManager` and `RtkLogEvent` from `com.example.imu_cam.rtk`.

Also remove the `rtkWriter` field:
```kotlin
private var rtkWriter: BufferedWriter? = null
```
and its setup in `startSession()`:
```kotlin
rtkWriter = openWriter(File(dir, "rtk.jsonl"))
```
and its teardown in `stopSession()`:
```kotlin
closeWriter(rtkWriter)
rtkWriter = null
```
This avoids creating empty `rtk.jsonl` files in new sessions.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/background/BackgroundSessionLogger.kt
git commit -m "refactor: stub RTK listener in BackgroundSessionLogger"
```

---

### Task 8: Remove RTK location preference from `CaptureStorage`

**Files:**
- Modify: `storage/CaptureStorage.kt`

- [ ] **Step 1: Remove `rtkData` field (line 25)**

Delete:
```kotlin
private val rtkData = RtkDataManager.getInstance()
```

- [ ] **Step 2: Simplify `buildMetadata()` (lines 80-107)**

Change to always use `RtkInfo(available = false)` and null external heading:

```kotlin
private fun buildMetadata(
    captureTimeMs: Long,
    imageFileName: String,
    imageWidth: Int,
    imageHeight: Int,
    zoomRatio: Float? = null,
    cameraInfo: CaptureCameraInfo? = null,
): CaptureMetadata {
    val snapshotValues = sensorData.buildSnapshot(captureTimeMs)
    return CaptureMetadata(
        captureTimeMs = captureTimeMs,
        imageFile = imageFileName,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        zoomRatio = cameraInfo?.zoom?.presetRatio ?: zoomRatio,
        camera = cameraInfo,
        location = resolveLocation(),
        imu = sensorData.buildImuExport(captureTimeMs),
        rtk = RtkInfo(available = false),
        snapshot = SnapshotInfo(
            builtinHeadingDeg = snapshotValues.builtinHeadingDeg,
            externalHeadingDeg = null,
            pitchDeg = snapshotValues.pitchDeg,
            stability = snapshotValues.stability,
            magneticField = snapshotValues.magneticField,
        ),
    )
}
```

- [ ] **Step 3: Simplify `resolveLocation()` (lines 110-119)**

Remove RTK preference (no longer parsed), keep phone GPS as the only source:

```kotlin
private fun resolveLocation(): LocationInfo? {
    val gps = sensorData.getLastLocation() ?: return null
    return LocationInfo(
        latitude = gps.latitude,
        longitude = gps.longitude,
        altitude = gps.altitude,
        source = "gps",
    )
}
```

- [ ] **Step 4: Remove unused import**

Remove:
```kotlin
import com.example.imu_cam.rtk.RtkDataManager
```

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/storage/CaptureStorage.kt
git commit -m "refactor: remove RTK location preference from CaptureStorage"
```

---

### Task 9: Replace RtkDataManager references in `BackgroundRecordingController`

**Files:**
- Modify: `background/BackgroundRecordingController.kt`

- [ ] **Step 1: Replace `rtkData` field**

Remove:
```kotlin
private val rtkData = RtkDataManager.getInstance()
```

`H11RawConnection` will be passed via `init()` or accessed from the Application. For now, replace `rtkData.isBluetoothStarted` with `false` (no connection state available at controller level). The `H11RawConnection` state is managed by `SettingsViewModel`.

Change all `rtkConnected = rtkData.isBluetoothStarted` to `rtkConnected = false`.

In `init()` (line 39):
```kotlin
_state.update {
    it.copy(
        enabled = enabled,
        sessionPath = BackgroundRecordingPreferences.getActiveSessionDir(appContext),
        rtkConnected = false,
    )
}
```

Similarly in `startRecording()` (line 62), `stopRecording()` (line 72), `onServiceStarted()` (line 86), `onServiceStopped()` (line 97), and `refreshStats()` (line 109).

- [ ] **Step 2: Remove unused import**

Remove:
```kotlin
import com.example.imu_cam.rtk.RtkDataManager
```

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/background/BackgroundRecordingController.kt
git commit -m "refactor: remove RtkDataManager dependency from BackgroundRecordingController"
```

---

### Task 10: Replace RtkBluetoothManager with H11RawConnection in `SettingsViewModel`

**Files:**
- Modify: `ui/settings/SettingsViewModel.kt`

- [ ] **Step 1: Replace imports**

Replace:
```kotlin
import com.example.imu_cam.rtk.RtkBluetoothManager
import com.example.imu_cam.rtk.RtkDataManager
```
with:
```kotlin
import com.example.imu_cam.rtk.H11RawConnection
```

Note: `RawConnectionState` is inferred through `h11Connection.state` and does not need a separate import.

- [ ] **Step 2: Replace fields (lines 36-37)**

Replace:
```kotlin
private val rtkData = RtkDataManager.getInstance()
private val bluetoothManager = RtkBluetoothManager(application)
```
with:
```kotlin
private val h11Connection = H11RawConnection(application)
```

- [ ] **Step 3: Update initial state (lines 39-44)**

Replace:
```kotlin
rtkStatus = rtkData.connectionMessage,
```
with:
```kotlin
rtkStatus = h11Connection.state.value.connectionMessage,
```

- [ ] **Step 4: Update `init` block — collect from `h11Connection.state` instead**

Replace the RTK state collection block (lines 50-58):
```kotlin
viewModelScope.launch {
    bluetoothManager.isConnected.collect { connected ->
        _uiState.update {
            it.copy(
                isConnected = connected,
                rtkStatus = rtkData.connectionMessage,
            )
        }
    }
}
viewModelScope.launch {
    bluetoothManager.pairedDevices.collect { devices ->
        _uiState.update { it.copy(pairedDevices = devices) }
    }
}
```
with:
```kotlin
viewModelScope.launch {
    h11Connection.state.collect { s ->
        _uiState.update {
            it.copy(
                isConnected = s.isConnected,
                rtkStatus = s.connectionMessage,
            )
        }
    }
}
```

Note: `pairedDevices` is no longer a `StateFlow` — it's returned from `refreshPairedDevices()`. Remove the second `launch` block. The device list will be updated directly in `refreshDevices()`.

- [ ] **Step 5: Update `refreshDevices()` (lines 80-85)**

Replace:
```kotlin
fun refreshDevices() {
    viewModelScope.launch {
        val devices = bluetoothManager.refreshPairedDevices()
        _uiState.update { it.copy(pairedDevices = devices) }
    }
}
```
with:
```kotlin
fun refreshDevices() {
    val devices = h11Connection.refreshPairedDevices()
    _uiState.update { it.copy(pairedDevices = devices) }
}
```

- [ ] **Step 6: Update `connect()` (line 87)**

Replace:
```kotlin
bluetoothManager.connect(device)
```
with:
```kotlin
h11Connection.connect(device)
```

- [ ] **Step 7: Update `disconnect()` (lines 91-93)**

Replace:
```kotlin
bluetoothManager.disconnect()
_uiState.update { it.copy(rtkStatus = rtkData.connectionMessage, isConnected = false) }
```
with:
```kotlin
h11Connection.disconnect()
_uiState.update { it.copy(rtkStatus = "未接続", isConnected = false) }
```

- [ ] **Step 8: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/ui/settings/SettingsViewModel.kt
git commit -m "refactor: replace RtkBluetoothManager with H11RawConnection in SettingsViewModel"
```

---

### Task 11: Update `ImuCamApplication` to init new components

**Files:**
- Modify: `ImuCamApplication.kt`

- [ ] **Step 1: Update imports and `onCreate()`**

From:
```kotlin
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
```
to:
```kotlin
package com.example.imu_cam

import android.app.Application
import com.example.imu_cam.background.BackgroundRecordingController
import com.example.imu_cam.rtk.PhoneGpsTracker
import com.example.imu_cam.rtk.TimeSyncTracker
import com.example.imu_cam.sensor.SensorDataManager
import com.example.imu_cam.util.StoragePaths

class ImuCamApplication : Application() {
    lateinit var phoneGpsTracker: PhoneGpsTracker
        private set
    val timeSyncTracker: TimeSyncTracker = TimeSyncTracker()
        private set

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
```

- [ ] **Step 2: Commit**

```bash
git add app/src/main/java/com/example/imu_cam/ImuCamApplication.kt
git commit -m "feat: init PhoneGpsTracker and TimeSyncTracker in Application"
```

---

### Task 12: Remove unused permissions from `AndroidManifest.xml`

**Files:**
- Modify: `src/main/AndroidManifest.xml`

- [ ] **Step 1: Remove NTRIP-related permissions**

Delete lines 17-18:
```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
```

- [ ] **Step 2: Remove legacy Bluetooth admin permission**

Delete line 20:
```xml
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30" />
```

- [ ] **Step 3: Commit**

```bash
git add app/src/main/AndroidManifest.xml
git commit -m "chore: remove unused permissions (INTERNET, ACCESS_NETWORK_STATE, BLUETOOTH_ADMIN)"
```

---

### Task 13: Delete old RTK files

**Files:**
- Delete: `rtk/RtkBluetoothManager.kt`
- Delete: `rtk/NtripClient.kt`
- Delete: `rtk/RtkDataManager.kt`

- [ ] **Step 1: Verify no remaining references outside files-to-delete**

Before deleting, grep for any remaining references to `RtkBluetoothManager`, `RtkDataManager`, or `NtripClient` outside the files about to be removed:

```bash
grep -r "RtkBluetoothManager\|RtkDataManager\|NtripClient" app/src/ --include="*.kt" \
  | grep -v "rtk/RtkBluetoothManager.kt\|rtk/RtkDataManager.kt\|rtk/NtripClient.kt"
```

Expected output: no matches (all consumers were updated in previous tasks).

- [ ] **Step 2: Delete the files**

```bash
git rm app/src/main/java/com/example/imu_cam/rtk/RtkBluetoothManager.kt
git rm app/src/main/java/com/example/imu_cam/rtk/NtripClient.kt
git rm app/src/main/java/com/example/imu_cam/rtk/RtkDataManager.kt
```

- [ ] **Step 3: Commit**

```bash
git commit -m "refactor: delete old RTK files (RtkBluetoothManager, NtripClient, RtkDataManager)"
```

---

### Task 14: Build and verify

- [ ] **Step 1: Run assembleDebug**

```bash
cd /home/carl/src/android/IMU_Cam/.claude/worktrees/change_sdk
JAVA_HOME=/home/carl/programs/jdk-21.0.7+6 ./gradlew assembleDebug 2>&1 | tail -30
```

Expected result: `BUILD SUCCESSFUL` with no errors.

- [ ] **Step 2: Check APK exists**

```bash
ls -la app/build/outputs/apk/debug/app-debug.apk
```

Expected: file exists and is non-zero size.

- [ ] **Step 3: Verify deleted files are gone**

```bash
ls app/src/main/java/com/example/imu_cam/rtk/
```

Expected: only `H11RawConnection.kt`, `PhoneGpsTracker.kt`, `TimeSyncTracker.kt` remain.
