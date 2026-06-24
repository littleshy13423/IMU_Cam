package com.example.imu_cam.rtk

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.example.imu_cam.util.StoragePaths
import kotlin.jvm.Volatile
import kotlinx.coroutines.cancel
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
    val connectionMessage: String = "未连接",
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

    @Volatile private var socket: BluetoothSocket? = null
    private var readJob: Job? = null
    @Volatile private var csvWriter: BufferedWriter? = null

    @SuppressLint("MissingPermission")
    fun refreshPairedDevices(): List<BluetoothDevice> {
        val adapter = bluetoothAdapter() ?: return emptyList()
        return adapter.bondedDevices?.toList().orEmpty()
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        disconnect()
        scope.launch {
            runCatching {
                _state.update { it.copy(connectionMessage = "正在连接 ${device.name ?: device.address}...") }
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
                        connectionMessage = "已连接 ${device.name ?: device.address}",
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
                        connectionMessage = "连接失败: ${error.message}",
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

    fun cancel() {
        disconnect()
        scope.cancel()
    }

    private fun sendInitialCommand(socket: BluetoothSocket) {
        runCatching {
            val cmd = "$DEVICESN_COMMAND\r\n"
            socket.outputStream.write(cmd.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
        }.onFailure { Log.w(TAG, "Failed to send DEVICESN command: ${it.message}") }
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
            csvWriter = File(dir, fileName).bufferedWriter()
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
