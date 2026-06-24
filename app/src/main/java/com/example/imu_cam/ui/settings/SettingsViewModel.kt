package com.example.imu_cam.ui.settings

import android.app.Application
import android.bluetooth.BluetoothDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.imu_cam.BuildConfig
import com.example.imu_cam.background.BackgroundRecordingController
import com.example.imu_cam.rtk.H11RawConnection
import com.example.imu_cam.storage.CaptureRepository
import com.example.imu_cam.util.StoragePaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val storagePath: String = "",
    val rtkStatus: String = "未连接",
    val pairedDevices: List<BluetoothDevice> = emptyList(),
    val isConnected: Boolean = false,
    val backgroundRecordingEnabled: Boolean = false,
    val backgroundSessionPath: String? = null,
    val backgroundImuLines: Long = 0,
    val backgroundGpsLines: Long = 0,
    val backgroundRtkLines: Long = 0,
    val backgroundExportsPath: String = "",
    val message: String? = null,
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CaptureRepository(application)
    private val h11Connection = H11RawConnection(application)

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            storagePath = repository.storagePath(),
            rtkStatus = h11Connection.state.value.connectionMessage,
            backgroundExportsPath = StoragePaths.backgroundExportsDirectory(application).absolutePath,
        ),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        refreshDevices()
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
        viewModelScope.launch {
            BackgroundRecordingController.state.collect { bgState ->
                _uiState.update {
                    it.copy(
                        backgroundRecordingEnabled = bgState.enabled,
                        backgroundSessionPath = bgState.sessionPath,
                        backgroundImuLines = bgState.imuLines,
                        backgroundGpsLines = bgState.gpsLines,
                        backgroundRtkLines = bgState.rtkLines,
                    )
                }
            }
        }
    }

    fun refreshDevices() {
        val devices = h11Connection.refreshPairedDevices()
        _uiState.update { it.copy(pairedDevices = devices) }
    }

    fun connect(device: BluetoothDevice) {
        h11Connection.connect(device)
    }

    fun disconnect() {
        h11Connection.disconnect()
        _uiState.update { it.copy(rtkStatus = "未连接", isConnected = false) }
    }

    fun setBackgroundRecordingEnabled(enabled: Boolean) {
        if (enabled) {
            BackgroundRecordingController.startRecording()
            _uiState.update { it.copy(message = "后台记录已开启，可切换至原厂相机拍摄") }
        } else {
            BackgroundRecordingController.stopRecording()
            _uiState.update { it.copy(message = "后台记录已停止") }
        }
    }

    fun exportBackgroundQuery(captureTimeMs: Long) {
        viewModelScope.launch {
            BackgroundRecordingController.exportQuery(captureTimeMs)
                .onSuccess { file ->
                    _uiState.update { it.copy(message = "已导出 ${file.name}") }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(message = "导出失败: ${error.message}") }
                }
        }
    }

    fun exportBackgroundQueryNow() {
        exportBackgroundQuery(System.currentTimeMillis())
    }

    fun clearAllCaptures(onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val count = repository.clearAll()
            onDone(count)
            _uiState.update { it.copy(message = "已删除 $count 个文件") }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun versionName(): String = BuildConfig.VERSION_NAME

    override fun onCleared() {
        super.onCleared()
        h11Connection.cancel()
    }
}
