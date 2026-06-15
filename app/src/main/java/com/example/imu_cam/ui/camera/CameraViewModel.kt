package com.example.imu_cam.ui.camera

import android.app.Application
import android.graphics.BitmapFactory
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.imu_cam.camera.CameraZoomLevels
import com.example.imu_cam.camera.CaptureCameraInfoFactory
import com.example.imu_cam.rtk.RtkDataManager
import com.example.imu_cam.sensor.SensorDataManager
import com.example.imu_cam.storage.CaptureStorage
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

enum class FocusState {
    Idle,
    Focusing,
    Focused,
    Failed,
}

data class FocusIndicator(
    val normalizedX: Float,
    val normalizedY: Float,
)

data class CameraUiState(
    val pitchDeg: String = "--",
    val stability: String = "--",
    val magneticField: String = "--",
    val builtinHeading: String = "--",
    val externalHeading: String? = null,
    val rtkState: String? = null,
    val zoomOptions: List<String> = CameraZoomLevels.labels(),
    val selectedZoomRatio: Float = CameraZoomLevels.ratios.first(),
    val selectedZoomLabel: String = CameraZoomLevels.label(CameraZoomLevels.ratios.first()),
    val focusState: FocusState = FocusState.Idle,
    val focusIndicator: FocusIndicator? = null,
    val isCapturing: Boolean = false,
    val message: String? = null,
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val sensorData = SensorDataManager.getInstance()
    private val rtkData = RtkDataManager.getInstance()
    private val captureStorage = CaptureStorage(application)
    private val mainExecutor: Executor = ContextCompat.getMainExecutor(application)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private var imageCapture: ImageCapture? = null
    private var boundCamera: Camera? = null
    private var previewView: PreviewView? = null
    private var selectedZoomRatio: Float = CameraZoomLevels.ratios.first()
    private var lastFocusPoint: FocusIndicator = FocusIndicator(0.5f, 0.5f)

    init {
        startStatusUpdates()
    }

    fun startSensorsWhenReady() {
        sensorData.start()
    }

    fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        onError: (String) -> Unit,
    ) {
        this.previewView = previewView
        val context = getApplication<Application>()
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            runCatching {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                imageCapture = capture
                cameraProvider.unbindAll()
                boundCamera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture,
                )
                applyZoomRatio(selectedZoomRatio, showMessage = false)
                previewView.post { requestInitialFocus() }
            }.onFailure { error ->
                onError(error.message ?: "相机初始化失败")
            }
        }, mainExecutor)
    }

    fun onPreviewTap(x: Float, y: Float) {
        val preview = previewView ?: return
        val width = preview.width
        val height = preview.height
        if (width <= 0 || height <= 0) return
        val indicator = FocusIndicator(
            normalizedX = (x / width).coerceIn(0f, 1f),
            normalizedY = (y / height).coerceIn(0f, 1f),
        )
        lastFocusPoint = indicator
        viewModelScope.launch {
            runFocusAt(indicator, lockFocus = false, showFailureMessage = true)
        }
    }

    fun selectZoomRatio(ratio: Float) {
        applyZoomRatio(ratio, showMessage = true)
    }

    fun takePhoto() {
        viewModelScope.launch {
            val capture = imageCapture ?: run {
                _uiState.update { it.copy(message = "相机尚未就绪") }
                return@launch
            }
            if (_uiState.value.isCapturing) return@launch
            _uiState.update { it.copy(isCapturing = true, message = null) }

            val focusConfirmed = runFocusAt(
                indicator = lastFocusPoint,
                lockFocus = true,
                showFailureMessage = false,
            )
            val settleMs = if (selectedZoomRatio >= HIGH_ZOOM_THRESHOLD) {
                HIGH_ZOOM_SETTLE_MS
            } else {
                NORMAL_SETTLE_MS
            }
            delay(settleMs)

            val captureTimeMs = System.currentTimeMillis()
            val zoomRatio = selectedZoomRatio
            val cameraInfo = boundCamera?.let { CaptureCameraInfoFactory.from(it, zoomRatio) }
            val tempFile = File.createTempFile("imu_cam_capture_", ".jpg", getApplication<Application>().cacheDir)
            val outputOptions = ImageCapture.OutputFileOptions.Builder(tempFile).build()
            val focusSuffix = if (focusConfirmed) "" else "（对焦未确认）"

            capture.takePicture(
                outputOptions,
                mainExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        viewModelScope.launch {
                            runCatching {
                                val bytes = tempFile.readBytes()
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                val metadata = captureStorage.saveCapture(
                                    jpegBytes = bytes,
                                    captureTimeMs = captureTimeMs,
                                    imageWidth = bounds.outWidth,
                                    imageHeight = bounds.outHeight,
                                    zoomRatio = zoomRatio,
                                    cameraInfo = cameraInfo,
                                ).getOrThrow()
                                _uiState.update {
                                    it.copy(
                                        isCapturing = false,
                                        message = "已保存 ${metadata.imageFile}$focusSuffix",
                                    )
                                }
                            }.onFailure { error ->
                                _uiState.update {
                                    it.copy(
                                        isCapturing = false,
                                        message = "保存失败: ${error.message}",
                                    )
                                }
                            }
                            tempFile.delete()
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        tempFile.delete()
                        _uiState.update {
                            it.copy(
                                isCapturing = false,
                                message = "拍照失败: ${exception.message}",
                            )
                        }
                    }
                },
            )
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun requestInitialFocus() {
        viewModelScope.launch {
            runFocusAt(lastFocusPoint, lockFocus = false, showFailureMessage = false)
        }
    }

    private suspend fun runFocusAt(
        indicator: FocusIndicator,
        lockFocus: Boolean,
        showFailureMessage: Boolean,
    ): Boolean {
        val camera = boundCamera ?: return false
        val preview = previewView ?: return false
        val width = preview.width
        val height = preview.height
        if (width <= 0 || height <= 0) return false

        _uiState.update {
            it.copy(
                focusState = FocusState.Focusing,
                focusIndicator = indicator,
            )
        }

        val factory = preview.meteringPointFactory
        val point = factory.createPoint(
            indicator.normalizedX * width,
            indicator.normalizedY * height,
        )
        val actionBuilder = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        )
        if (lockFocus) {
            actionBuilder.disableAutoCancel()
        } else {
            actionBuilder.setAutoCancelDuration(FOCUS_AUTO_CANCEL_SEC, TimeUnit.SECONDS)
        }
        val action = actionBuilder.build()

        if (!camera.cameraInfo.isFocusMeteringSupported(action)) {
            _uiState.update { it.copy(focusState = FocusState.Failed) }
            if (showFailureMessage) {
                _uiState.update { it.copy(message = "当前设备不支持对该区域对焦") }
            }
            return false
        }

        val success = awaitFocusMetering(camera, action)
        _uiState.update {
            it.copy(focusState = if (success) FocusState.Focused else FocusState.Failed)
        }
        if (!success && showFailureMessage) {
            _uiState.update { it.copy(message = "对焦失败，请点击主体后重试") }
        }
        return success
    }

    private suspend fun awaitFocusMetering(
        camera: Camera,
        action: FocusMeteringAction,
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val future: ListenableFuture<androidx.camera.core.FocusMeteringResult> =
            camera.cameraControl.startFocusAndMetering(action)
        future.addListener({
            if (!continuation.isActive) return@addListener
            val success = runCatching { future.get().isFocusSuccessful }.getOrDefault(false)
            continuation.resume(success)
        }, mainExecutor)
        continuation.invokeOnCancellation {
            future.cancel(true)
        }
    }

    private fun applyZoomRatio(ratio: Float, showMessage: Boolean) {
        val camera = boundCamera
        if (camera == null) {
            selectedZoomRatio = ratio
            _uiState.update {
                it.copy(
                    selectedZoomRatio = ratio,
                    selectedZoomLabel = CameraZoomLevels.label(ratio),
                )
            }
            return
        }
        val zoomState = camera.cameraInfo.zoomState.value
        val minZoom = zoomState?.minZoomRatio ?: ratio
        val maxZoom = zoomState?.maxZoomRatio ?: ratio
        val clamped = ratio.coerceIn(minZoom, maxZoom)
        camera.cameraControl.setZoomRatio(clamped)
        selectedZoomRatio = clamped
        _uiState.update {
            it.copy(
                selectedZoomRatio = clamped,
                selectedZoomLabel = CameraZoomLevels.label(clamped),
                message = if (showMessage && clamped != ratio && zoomState != null) {
                    "设备最大支持 ${String.format("%.1fx", zoomState.maxZoomRatio)}，已自动调整"
                } else {
                    it.message
                },
            )
        }
    }

    private fun startStatusUpdates() {
        viewModelScope.launch {
            while (true) {
                val pitch = sensorData.latestPitchDeg?.let { String.format("%.1f°", it) } ?: "--"
                val stability = mapStability(sensorData.latestStability)
                val magnetic = mapMagnetic(sensorData.latestMagneticField)
                val builtin = sensorData.latestBuiltinHeadingDeg?.let { String.format("%.1f°", it) } ?: "--"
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
                delay(200)
            }
        }
    }

    override fun onCleared() {
        sensorData.stop()
        previewView = null
        super.onCleared()
    }

    private fun mapStability(value: String): String = when (value) {
        "good" -> "良"
        "fair" -> "中"
        "poor" -> "差"
        else -> "--"
    }

    private fun mapMagnetic(value: String): String = when (value) {
        "normal" -> "正常"
        "weak" -> "偏弱"
        "strong" -> "偏强"
        else -> "--"
    }

    private fun mapRtkState(state: String?): String = when (state) {
        "NARROW_INT" -> "固定解"
        "NARROW_FLOAT" -> "浮点解"
        "NONE" -> "定向无效"
        else -> state ?: "--"
    }

    companion object {
        private const val HIGH_ZOOM_THRESHOLD = 5f
        private const val HIGH_ZOOM_SETTLE_MS = 400L
        private const val NORMAL_SETTLE_MS = 150L
        private const val FOCUS_AUTO_CANCEL_SEC = 5L
    }
}
