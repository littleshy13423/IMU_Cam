package com.example.imu_cam.util

import android.content.Context
import android.os.Environment
import java.io.File

object StoragePaths {
    private const val FOLDER_NAME = "IMU_Cam"

    fun captureDirectory(context: Context): File {
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            FOLDER_NAME,
        )
        if (ensureWritable(publicDir)) {
            return publicDir
        }
        val fallback = File(context.getExternalFilesDir(null), FOLDER_NAME)
        ensureWritable(fallback)
        return fallback
    }

    fun displayPath(context: Context): String = captureDirectory(context).absolutePath

    fun backgroundSessionsDirectory(context: Context): File {
        val dir = File(captureDirectory(context), "background/sessions")
        ensureWritable(dir)
        return dir
    }

    fun backgroundExportsDirectory(context: Context): File {
        val dir = File(captureDirectory(context), "background/exports")
        ensureWritable(dir)
        return dir
    }

    fun rawLogsDirectory(context: Context): File {
        val dir = File(captureDirectory(context), "raw_logs")
        ensureWritable(dir)
        return dir
    }

    private fun ensureWritable(dir: File): Boolean {
        return try {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            dir.isDirectory && dir.canWrite()
        } catch (_: Exception) {
            false
        }
    }
}
