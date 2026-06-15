package com.example.imu_cam.camera

/**
 * 固定数码变焦倍率（单一数据源）。
 * 修改此列表后，Cursor 钩子会同步更新 [项目功能.md] 中的对应说明。
 */
object CameraZoomLevels {
    val ratios: List<Float> = listOf(1f, 2f, 3f, 5f, 6f, 7f)

    fun label(ratio: Float): String {
        return if (ratio == ratio.toLong().toFloat()) {
            "${ratio.toLong()}x"
        } else {
            "${ratio}x"
        }
    }

    fun labels(): List<String> = ratios.map(::label)

    /** 供文档同步脚本解析 */
    const val DOC_SYNC_MARKER: String = "DOC_SYNC:ZOOM_LEVELS=1,2,3,5,6,7"
}
