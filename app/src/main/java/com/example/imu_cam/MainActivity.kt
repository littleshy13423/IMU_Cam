package com.example.imu_cam

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.imu_cam.ui.camera.CameraScreen
import com.example.imu_cam.ui.gallery.GalleryScreen
import com.example.imu_cam.ui.gallery.GalleryViewModel
import com.example.imu_cam.ui.settings.SettingsScreen
import com.example.imu_cam.ui.theme.IMU_CamTheme
import com.example.imu_cam.util.PermissionUtils

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IMU_CamTheme {
                ImuCamMainApp()
            }
        }
    }
}

@Composable
private fun ImuCamMainApp() {
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var permissionsGranted by rememberSaveable {
        mutableStateOf(PermissionUtils.hasAllPermissions(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        permissionsGranted = result.values.all { it }
    }

    LaunchedEffect(Unit) {
        val missing = PermissionUtils.missingPermissions(context)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            permissionsGranted = true
        }
    }

    val tabs = remember {
        listOf(
            TabSpec("拍照", Icons.Default.CameraAlt),
            TabSpec("图库", Icons.Default.PhotoLibrary),
            TabSpec("设置", Icons.Default.Settings),
        )
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        val galleryViewModel: GalleryViewModel = viewModel()
        LaunchedEffect(selectedTab) {
            if (selectedTab == 1) {
                galleryViewModel.refresh()
            }
        }
        when (selectedTab) {
            0 -> CameraScreen(
                permissionsGranted = permissionsGranted,
                modifier = Modifier.padding(padding),
            )
            1 -> GalleryScreen(
                modifier = Modifier.padding(padding),
                viewModel = galleryViewModel,
            )
            2 -> SettingsScreen(modifier = Modifier.padding(padding))
        }
    }
}

private data class TabSpec(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)
