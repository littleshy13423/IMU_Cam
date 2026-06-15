package com.example.imu_cam.background

import android.content.Context

object BackgroundRecordingPreferences {
    private const val PREFS = "background_recording"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_SESSION_DIR = "session_dir"

    fun isEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun getActiveSessionDir(context: Context): String? {
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SESSION_DIR, null)
    }

    fun setActiveSessionDir(context: Context, path: String?) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SESSION_DIR, path)
            .apply()
    }
}
