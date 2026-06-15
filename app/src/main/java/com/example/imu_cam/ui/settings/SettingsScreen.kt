package com.example.imu_cam.ui.settings

import android.bluetooth.BluetoothDevice
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.message) {
        uiState.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.consumeMessage()
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空存储目录") },
            text = { Text("将删除 IMU_Cam 目录下的全部 JPG 与 JSON 文件，此操作不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        viewModel.clearAllCaptures { count ->
                            Toast.makeText(context, "已删除 $count 个文件", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text("设置") }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SectionTitle("存储")
                Text(
                    text = uiState.storagePath,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "每张照片自动保存为同名 JPG + JSON，无需手动导出。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { showClearDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Text("清空存储目录")
                }
            }

            item { HorizontalDivider() }

            item {
                SectionTitle("后台驻留记录")
                Text(
                    text = "开启后持续在后台写入 GPS / IMU / RTK（并行，不自动切换），" +
                        "配合原厂相机按时间戳对齐。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RowWithSwitch(
                    label = if (uiState.backgroundRecordingEnabled) "记录中" else "已停止",
                    checked = uiState.backgroundRecordingEnabled,
                    onCheckedChange = viewModel::setBackgroundRecordingEnabled,
                )
                if (uiState.backgroundRecordingEnabled) {
                    Text(
                        text = buildString {
                            append("会话: ${uiState.backgroundSessionPath ?: "--"}\n")
                            append(
                                "IMU ${uiState.backgroundImuLines} 条 | " +
                                    "GPS ${uiState.backgroundGpsLines} 条 | " +
                                    "RTK ${uiState.backgroundRtkLines} 条",
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    text = "导出目录: ${uiState.backgroundExportsPath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = viewModel::exportBackgroundQueryNow,
                    enabled = uiState.backgroundSessionPath != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Text("导出当前时刻对齐 JSON（测试）")
                }
            }

            item { HorizontalDivider() }

            item {
                SectionTitle("RTK 连接")
                Text(
                    text = "状态: ${uiState.rtkStatus}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (uiState.isConnected) {
                    Button(
                        onClick = viewModel::disconnect,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("断开 RTK")
                    }
                } else {
                    OutlinedButton(
                        onClick = viewModel::refreshDevices,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("刷新已配对设备")
                    }
                }
            }

            if (!uiState.isConnected) {
                items(uiState.pairedDevices, key = { it.address }) { device ->
                    DeviceRow(device = device, onClick = { viewModel.connect(device) })
                }
                if (uiState.pairedDevices.isEmpty()) {
                    item {
                        Text(
                            text = "未找到已配对的蓝牙设备，请先在系统设置中配对 RTK 设备。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item { HorizontalDivider() }

            item {
                SectionTitle("关于")
                Text(
                    text = "IMU_Cam v${viewModel.versionName()}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun RowWithSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun DeviceRow(
    device: BluetoothDevice,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(text = device.name ?: "未知设备", style = MaterialTheme.typography.bodyLarge)
        Text(
            text = device.address,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
