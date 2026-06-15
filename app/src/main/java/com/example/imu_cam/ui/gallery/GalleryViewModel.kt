package com.example.imu_cam.ui.gallery

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.imu_cam.model.CaptureItem
import com.example.imu_cam.storage.CaptureRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class GalleryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CaptureRepository(application)

    private val _captures = MutableStateFlow<List<CaptureItem>>(emptyList())
    val captures: StateFlow<List<CaptureItem>> = _captures.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _captures.value = repository.listCaptures()
        }
    }

    fun delete(item: CaptureItem) {
        viewModelScope.launch {
            repository.deleteCapture(item)
            refresh()
        }
    }
}
