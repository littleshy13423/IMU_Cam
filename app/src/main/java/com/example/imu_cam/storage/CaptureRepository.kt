package com.example.imu_cam.storage

import android.content.Context
import com.example.imu_cam.model.CaptureItem
import com.example.imu_cam.util.StoragePaths
import java.io.File

class CaptureRepository(context: Context) {

    private val appContext = context.applicationContext
    private val captureStorage = CaptureStorage(appContext)

    fun listCaptures(): List<CaptureItem> {
        val dir = StoragePaths.captureDirectory(appContext)
        if (!dir.exists()) return emptyList()
        return dir.listFiles { file -> file.isFile && file.extension.equals("jpg", ignoreCase = true) }
            ?.mapNotNull { imageFile -> toCaptureItem(imageFile) }
            ?.sortedByDescending { it.modifiedMs }
            .orEmpty()
    }

    fun deleteCapture(item: CaptureItem): Boolean {
        val imageDeleted = !item.imageFile.exists() || item.imageFile.delete()
        val jsonDeleted = !item.jsonFile.exists() || item.jsonFile.delete()
        return imageDeleted && jsonDeleted
    }

    fun clearAll(): Int {
        val dir = StoragePaths.captureDirectory(appContext)
        if (!dir.exists()) return 0
        var count = 0
        dir.listFiles()?.forEach { file ->
            if (file.delete()) count++
        }
        return count
    }

    fun storagePath(): String = StoragePaths.displayPath(appContext)

    private fun toCaptureItem(imageFile: File): CaptureItem? {
        val baseName = imageFile.nameWithoutExtension
        val jsonFile = File(imageFile.parentFile, "$baseName.json")
        val metadata = captureStorage.readMetadata(jsonFile)
        return CaptureItem(
            baseName = baseName,
            imageFile = imageFile,
            jsonFile = jsonFile,
            metadata = metadata,
            modifiedMs = imageFile.lastModified(),
        )
    }
}
