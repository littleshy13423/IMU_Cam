package com.example.imu_cam.ui.camera

import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.view.PreviewView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.imu_cam.camera.CameraZoomLevels

@Composable
fun CameraScreen(
    permissionsGranted: Boolean,
    modifier: Modifier = Modifier,
    viewModel: CameraViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(uiState.message) {
        uiState.message?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.consumeMessage()
        }
    }

    LaunchedEffect(permissionsGranted) {
        if (permissionsGranted) {
            viewModel.startSensorsWhenReady()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (permissionsGranted) {
            val previewView = remember {
                PreviewView(context).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
            }
            LaunchedEffect(previewView) {
                viewModel.bindCamera(lifecycleOwner, previewView) { error ->
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(previewView) {
                        detectTapGestures { offset ->
                            viewModel.onPreviewTap(offset.x, offset.y)
                        }
                    },
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            FocusFrameOverlay(
                indicator = uiState.focusIndicator,
                focusState = uiState.focusState,
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "需要相机与定位权限才能拍照",
                    color = Color.White,
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ZoomSelector(
                selectedRatio = uiState.selectedZoomRatio,
                onSelect = viewModel::selectZoomRatio,
            )
            StatusPanel(uiState)
            ShutterButton(
                enabled = permissionsGranted && !uiState.isCapturing,
                isCapturing = uiState.isCapturing,
                onClick = viewModel::takePhoto,
            )
        }
    }
}

@Composable
private fun FocusFrameOverlay(
    indicator: FocusIndicator?,
    focusState: FocusState,
) {
    if (indicator == null || focusState == FocusState.Idle) return

    val frameColor = when (focusState) {
        FocusState.Focusing -> Color.Yellow
        FocusState.Focused -> Color(0xFF4CAF50)
        FocusState.Failed -> Color(0xFFF44336)
        FocusState.Idle -> Color.Transparent
    }
    val alpha = if (focusState == FocusState.Focusing) {
        val transition = rememberInfiniteTransition(label = "focusPulse")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(500),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "focusAlpha",
        ).value
    } else {
        1f
    }
    val frameSize = 72.dp
    val halfSize = frameSize / 2

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val left = maxWidth * indicator.normalizedX - halfSize
        val top = maxHeight * indicator.normalizedY - halfSize
        Box(
            modifier = Modifier
                .offset(left, top)
                .size(frameSize)
                .border(
                    width = 2.dp,
                    color = frameColor.copy(alpha = alpha),
                    shape = RoundedCornerShape(4.dp),
                ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ZoomSelector(
    selectedRatio: Float,
    onSelect: (Float) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CameraZoomLevels.ratios.forEach { ratio ->
            FilterChip(
                selected = selectedRatio == ratio,
                onClick = { onSelect(ratio) },
                label = { Text(CameraZoomLevels.label(ratio)) },
            )
        }
    }
}

@Composable
private fun StatusPanel(state: CameraUiState) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.Black.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "对焦: ${mapFocusStateLabel(state.focusState)}  │ 提示: 点击画面对焦远景主体",
                color = focusStateColor(state.focusState),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "俯仰角: ${state.pitchDeg}  │ 稳定度: ${state.stability}  │ 磁场: ${state.magneticField}",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = buildString {
                    append("内置方向: ${state.builtinHeading}")
                    state.externalHeading?.let { append("  │ 外部方向: $it") }
                },
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
            )
            state.rtkState?.let { rtkState ->
                Text(
                    text = "数据状态: $rtkState",
                    color = if (rtkState == "浮点解") Color.Yellow else Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun mapFocusStateLabel(state: FocusState): String = when (state) {
    FocusState.Focusing -> "对焦中"
    FocusState.Focused -> "已合焦"
    FocusState.Failed -> "未合焦"
    FocusState.Idle -> "待对焦"
}

private fun focusStateColor(state: FocusState): Color = when (state) {
    FocusState.Focusing -> Color.Yellow
    FocusState.Focused -> Color(0xFF4CAF50)
    FocusState.Failed -> Color(0xFFF44336)
    FocusState.Idle -> Color.White
}

@Composable
private fun ShutterButton(
    enabled: Boolean,
    isCapturing: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (isCapturing) {
            CircularProgressIndicator(
                modifier = Modifier.size(72.dp),
                color = Color.White,
            )
        } else {
            Surface(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                color = if (enabled) Color.White else Color.Gray,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                        .background(Color.Red, CircleShape),
                )
            }
        }
    }
}
