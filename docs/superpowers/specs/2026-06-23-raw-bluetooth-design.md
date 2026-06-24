---
title: "Raw Bluetooth Implementation — Switch from SDK to raw NMEA logging"
date: 2026-06-23
status: draft
---

# Raw Bluetooth Implementation

## Motivation

Replace the current SDK-based RTK pipeline (Bluetooth SPP → NMEA parsing → NTRIP → data manager) with a raw Bluetooth reader that logs full NMEA sentences and phone GPS time sync data for offline analysis. No on-device NMEA parsing. No NTRIP corrections. No heading extraction.

This aligns with the `h11_raw_spp` approach — log enough to deduce time sync and device behavior offline.

## Scope

### In scope
- Raw Bluetooth SPP connection to H11 RTK device (connect, read, disconnect)
- Full NMEA sentence logging to CSV
- Phone GPS time sync tracking (`PhoneGpsTracker` + `TimeSyncTracker`)
- `Documents/IMU_Cam/raw_logs/` directory for log files
- Minimal connection state exposed for Settings UI compatibility
- Stubbed RTK listener in background recording (placeholder for future parsing)

### Out of scope
- NMEA parsing on device (GGA, HDT, HEADINGA, etc.)
- NTRIP client and RTCM correction relay
- RTT probing and pipeline latency measurement
- Camera/capture feature modifications beyond stripping RTK fields
- Any testing infrastructure

## Architecture

### Before

```
Bluetooth SPP → RtkBluetoothManager → RtkDataManager (parse GGA/HDT/HEADINGA)
                                     → NtripClient (RTCM corrections)
                                     → BackgroundSessionLogger (JSONL)
                      
LocationManager → SensorDataManager.onLocationChanged → locationTrackList
```

### After

```
Bluetooth SPP → H11RawConnection → nmea_*.csv (wall-timestamped raw NMEA)
                                  → SharedFlow<String> (raw NMEA stream)
                                  → StateFlow<RawConnectionState> (UI state)

Phone GPS     → PhoneGpsTracker → phone_gps_*.csv
                                 → TimeSyncTracker (in-memory, clock error + quality)
```

## Files to Modify/Create/Delete

### New files

| File | Description |
|------|-------------|
| `rtk/H11RawConnection.kt` | Bluetooth SPP connect/read/disconnect + CSV NMEA logging |
| `rtk/PhoneGpsTracker.kt` | Phone GPS listener for time sync only (port from `h11_raw_spp`) |
| `rtk/TimeSyncTracker.kt` | In-memory rolling median/IQR clock error estimator (port from `h11_raw_spp`) |

### Deleted files

| File | Reason |
|------|--------|
| `rtk/RtkBluetoothManager.kt` | Replaced by `H11RawConnection` |
| `rtk/NtripClient.kt` | No NTRIP needed |
| `rtk/RtkDataManager.kt` | No on-device NMEA parsing needed |

### Modified files

| File | Changes |
|------|---------|
| `ui/camera/CameraViewModel.kt` | Remove `rtkData.*` references, remove `externalHeading`/`rtkState` from `CameraUiState` |
| `ui/camera/CameraScreen.kt` | Remove external heading and RTK state rows from status panel |
| `ui/settings/SettingsViewModel.kt` | Replace `RtkBluetoothManager` + `RtkDataManager` with `H11RawConnection` |
| `background/BackgroundSessionLogger.kt` | Stub/null the RTK event listener — no-op placeholder |
| `background/BackgroundRecordingController.kt` | Replace `RtkDataManager.getInstance().isBluetoothStarted` with `H11RawConnection.state.value.isConnected` |
| `sensor/SensorDataManager.kt` | No changes. Phone GPS location tracking kept as-is — `onLocationChanged` remains for locationTrack data. `PhoneGpsTracker` adds separate time-sync-only GPS tracking alongside it. |
| `storage/CaptureStorage.kt` | Remove RTK location preference in `resolveLocation()` |
| `storage/CaptureMetadata.kt` | Remove `RtkInfo` from capture metadata |
| `util/StoragePaths.kt` | Add `rawLogsDirectory()` → `Documents/IMU_Cam/raw_logs/` |
| `ImuCamApplication.kt` | Init `H11RawConnection`, `PhoneGpsTracker`, `TimeSyncTracker` instead of `RtkBluetoothManager` |
| `AndroidManifest.xml` | Remove `BLUETOOTH_ADMIN` (legacy), remove `INTERNET` and `ACCESS_NETWORK_STATE` (NTRIP removed). Keep `BLUETOOTH`, `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`, `ACCESS_FINE_LOCATION` (needed for Bluetooth + phone GPS) |

## Component Design

### H11RawConnection

```kotlin
class H11RawConnection(
    private val context: Context,
) {
    val state: StateFlow<RawConnectionState>
    val rawNmea: SharedFlow<String>

    // suspend — connects, sends AT+DEVICESN=GET, starts read loop, opens CSV log
    fun connect(device: BluetoothDevice)

    // cancels read loop, closes socket, closes CSV log, resets state
    fun disconnect()

    // returns bonded H11/BM+SR devices
    fun refreshPairedDevices(): List<BluetoothDevice>
}

data class RawConnectionState(
    val isConnected: Boolean = false,
    val deviceName: String = "",
    val deviceAddress: String = "",
    val serialNumber: String = "",
    val nmeaLineCount: Int = 0,
    val connectionMessage: String = "未接続",
    val errorMessage: String? = null,
)
```

**Read loop behavior:**
- Uses `BufferedReader` on socket `InputStream`
- Polling `reader.ready()` with `delay(50)` for cooperative cancellation
- Each line read → timestamp with `System.currentTimeMillis()` → write to CSV → increment NMEA count
- Reconnects not supported — user must call `disconnect()` + `connect()` again
- No AT command probing, no RTT calculation

**CSV format (`nmea_yyyyMMdd_HHmmss.csv`):**
```
wall_time_ms,nmea_sentence
1719123456000,$GNGGA,094523.00,....
1719123456050,$GPGSA,A,3,...
```

**Log file path:** `Documents/IMU_Cam/raw_logs/nmea_*.csv`

### PhoneGpsTracker

Port from `h11_raw_spp` with no changes:

```kotlin
class PhoneGpsTracker(
    private val appContext: Context,
    private val logDir: String,
    private val onNewFix: ((Long, Long, Long, Float) -> Unit)? = null,  // feeds TimeSyncTracker
)
```

- Registers `GPS_PROVIDER` with `minTime=0, minDistance=0`
- Calculates `clockErrorMs = wallTimeMs - gpsTimeMs - fixAgeMs`
- Writes to `phone_gps_*.csv`
- Feeds each fix to `TimeSyncTracker.addFix()` via callback
- No location data stored — only timestamp values

**CSV format (`phone_gps_yyyyMMdd_HHmmss.csv`):**
```
wall_time_ms,gps_fix_time_ms,fix_age_ms,clock_error_ms,provider,accuracy_m
1719123456000,1719123455420,10,570,gps,3.0
```

### TimeSyncTracker

Port from `h11_raw_spp`, modified to skip file output (in-memory only):

```kotlin
class TimeSyncTracker {
    val syncState: StateFlow<SyncState>

    fun addFix(wallTimeMs: Long, gpsTimeMs: Long, fixAgeMs: Long, accuracyMeters: Float)
    fun heartbeat(nowMs: Long)
    fun state(): SyncState           // current offset, quality, iqr, sample count
    fun currentOffsetMs(): Long      // convenience: latest median clock error
    fun isReady(): Boolean           // quality >= GOOD

    enum class Quality { STARTING, COLLECTING, GOOD, DEGRADED, BAD }

    data class SyncState(
        val offsetMs: Long,
        val quality: Quality,
        val iqrMs: Long,
        val sampleCount: Int,
    )
}
```

- Rolling median with window of 200 samples
- IQR-based quality: GOOD < 20ms, DEGRADED < 50ms, BAD >= 50ms
- No CSV output — query state in-memory from UI or other components

## Data Flow

### Startup (ImuCamApplication.onCreate)
1. `PhoneGpsTracker.start()` → registers GPS listener → begins logging clock error
2. `TimeSyncTracker.start()` → clears state, begins accepting fixes

### Bluetooth connect (SettingsViewModel → H11RawConnection)
1. User taps device in Settings
2. `H11RawConnection.connect(device)` → opens SPP socket → sends `AT+DEVICESN=GET` → starts read loop
3. Read loop: `readLine()` → `System.currentTimeMillis()` → write to `nmea_*.csv` → emit to `rawNmea` SharedFlow
4. On disconnect or error: close socket, close CSV file, reset state

### Photo capture (CameraViewModel — de-prioritized but kept)
1. Camera UI no longer reads `rtkData` for external heading or RTK state
2. Status bar shows only IMU-derived data (pitch, stability, magnetic, builtin heading)
3. Capture metadata no longer includes RTK location preference — GPS location from `SensorDataManager` used instead

### Background recording
1. `BackgroundSessionLogger.rtkListener` is stubbed — `appendRtk()` is a no-op (writes nothing), and `lineCounts().third` always returns `0`
2. When NMEA parsing is implemented later, the listener is replaced with a real consumer
3. `BackgroundRecordingController` replaces `RtkDataManager.getInstance().isBluetoothStarted` with `H11RawConnection.state.value.isConnected` for the `rtkConnected` field

## UI Changes

### CameraScreen
Remove from status panel:
- External heading (previously from RTK device)
- RTK state (NARROW_INT/NARROW_FLOAT/NONE)

Remaining metrics (all IMU-derived):
- Pitch angle
- Device stability (良/中/差)
- Magnetic field (正常/偏弱/偏強)
- Built-in heading (from phone sensor fusion)

### SettingsScreen
No UI changes. All existing RTK section fields remain:
- Connection status text
- Device list (paired devices)
- Connect/disconnect buttons

Only the ViewModel's data source changes from `RtkBluetoothManager` + `RtkDataManager` to `H11RawConnection`.

## Log Directory Structure

```
Documents/IMU_Cam/
├── raw_logs/
│   ├── nmea_20260623_143000.csv
│   ├── nmea_20260623_153000.csv
│   └── phone_gps_20260623_143000.csv
├── captures/          (existing — de-prioritized)
└── background/        (existing — unchanged)
```

## Dependencies

No new dependencies. All components use Android SDK + Kotlin coroutines (`StateFlow`, `SharedFlow`), which are already in the project.

## Open Questions / Future Work

- When NMEA parsing is re-added, `BackgroundSessionLogger.rtkListener` is the integration point
- If pipeline latency measurement becomes needed, RTT probing and/or `wallTimeMs` arrival timestamps in the NMEA log can be added
- `PhoneGpsTracker` / `TimeSyncTracker` could be promoted to first-class app state shown in status bar
