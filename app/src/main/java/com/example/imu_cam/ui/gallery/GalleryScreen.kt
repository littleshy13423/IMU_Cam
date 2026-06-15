package com.example.imu_cam.ui.gallery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.imu_cam.model.CaptureItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GalleryScreen(
    modifier: Modifier = Modifier,
    viewModel: GalleryViewModel = viewModel(),
) {
    val captures by viewModel.captures.collectAsState()
    var selectedBaseName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedItem = selectedBaseName?.let { name -> captures.find { it.baseName == name } }

    if (selectedItem != null) {
        CaptureDetailScreen(
            modifier = modifier,
            item = selectedItem,
            onBack = { selectedBaseName = null },
            onDelete = {
                viewModel.delete(selectedItem)
                selectedBaseName = null
            },
        )
    } else {
        GalleryListScreen(
            modifier = modifier,
            captures = captures,
            onSelect = { selectedBaseName = it.baseName },
            onRefresh = viewModel::refresh,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryListScreen(
    captures: List<CaptureItem>,
    onSelect: (CaptureItem) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(title = { Text("图库") })
        },
    ) { padding ->
        if (captures.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text("暂无拍摄记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(captures, key = { it.baseName }) { item ->
                    AsyncImage(
                        model = item.imageFile,
                        contentDescription = item.baseName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clickable {
                                onRefresh()
                                onSelect(item)
                            },
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptureDetailScreen(
    item: CaptureItem,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val metadata = item.metadata
    val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(item.baseName) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "删除")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AsyncImage(
                model = item.imageFile,
                contentDescription = item.baseName,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f),
                contentScale = ContentScale.Fit,
            )
            Text(
                text = formatter.format(Date(item.modifiedMs)),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            metadata?.zoomRatio?.let { zoom ->
                DetailLine("变焦倍率", String.format("%.0fx", zoom))
            }
            metadata?.camera?.let { camera ->
                DetailLine("镜头", camera.lensFacing)
                camera.cameraId?.let { DetailLine("相机 ID", it) }
                if (camera.physicalCameraIds.isNotEmpty()) {
                    DetailLine("物理镜头", camera.physicalCameraIds.joinToString(", "))
                }
                val zoom = camera.zoom
                zoom.actualRatio?.let { actual ->
                    if (actual != zoom.presetRatio) {
                        DetailLine("实际变焦", String.format("%.2fx", actual))
                    }
                }
            }
            metadata?.location?.let { location ->
                DetailLine("坐标", "${location.latitude}, ${location.longitude} (${location.source})")
            }
            metadata?.snapshot?.let { snapshot ->
                snapshot.builtinHeadingDeg?.let {
                    DetailLine("内置方向", String.format("%.1f°", it))
                }
                snapshot.externalHeadingDeg?.let {
                    DetailLine("外部方向", String.format("%.1f°", it))
                }
                snapshot.pitchDeg?.let {
                    DetailLine("俯仰角", String.format("%.1f°", it))
                }
                snapshot.stability?.let { DetailLine("稳定度", it) }
            }
            metadata?.rtk?.let { rtk ->
                DetailLine("RTK", if (rtk.available) "可用 (${rtk.state ?: "未知"})" else "不可用")
            }
            DetailLine("JSON", item.jsonFile.name)
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
}
