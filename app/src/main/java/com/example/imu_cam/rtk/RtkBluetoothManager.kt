package com.example.imu_cam.rtk

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID

class RtkBluetoothManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rtkData = RtkDataManager.getInstance()

    private var readJob: Job? = null
    private var socket: BluetoothSocket? = null
    private var ntripClient: NtripClient? = null

    private val _pairedDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    val pairedDevices: StateFlow<List<BluetoothDevice>> = _pairedDevices.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    @SuppressLint("MissingPermission")
    fun refreshPairedDevices(): List<BluetoothDevice> {
        val adapter = bluetoothAdapter() ?: return emptyList()
        val devices = adapter.bondedDevices?.toList().orEmpty()
        _pairedDevices.value = devices
        return devices
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        disconnect()
        scope.launch {
            runCatching {
                rtkData.updateConnectionMessage("正在连接 ${device.name ?: device.address}...")
                val adapter = bluetoothAdapter() ?: error("蓝牙不可用")
                if (!adapter.isEnabled) error("请先开启蓝牙")
                val sppSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                adapter.cancelDiscovery()
                sppSocket.connect()
                socket = sppSocket
                rtkData.clear()
                rtkData.onBluetoothStarted("已连接 ${device.name ?: device.address}")
                _isConnected.value = true
                startReading(sppSocket)
                startNtrip(sppSocket)
            }.onFailure { error ->
                rtkData.onBluetoothStopped("连接失败: ${error.message}")
                _isConnected.value = false
            }
        }
    }

    fun disconnect() {
        readJob?.cancel()
        readJob = null
        ntripClient?.stop()
        ntripClient = null
        runCatching { socket?.close() }
        socket = null
        _isConnected.value = false
        rtkData.onBluetoothStopped()
    }

    @SuppressLint("MissingPermission")
    private fun startReading(sppSocket: BluetoothSocket) {
        readJob = scope.launch {
            val reader = BufferedReader(InputStreamReader(sppSocket.inputStream))
            while (isActive) {
                val line = reader.readLine() ?: break
                rtkData.ingestNmeaLine(line)
            }
            disconnect()
        }
    }

    private fun startNtrip(sppSocket: BluetoothSocket) {
        ntripClient = NtripClient(
            host = DEFAULT_NTRIP_HOST,
            port = DEFAULT_NTRIP_PORT,
            mountPoint = DEFAULT_MOUNT_POINT,
            onRtcm = { data ->
                runCatching { sppSocket.outputStream.write(data) }
            },
            ggaProvider = { rtkData.latestGgaString },
        )
        ntripClient?.start(scope)
    }

    private fun bluetoothAdapter(): BluetoothAdapter? {
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    companion object {
        private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val DEFAULT_NTRIP_HOST = "rtk.ntrip.qxwz.com"
        const val DEFAULT_NTRIP_PORT = 8002
        const val DEFAULT_MOUNT_POINT = "AUTO"
    }
}
