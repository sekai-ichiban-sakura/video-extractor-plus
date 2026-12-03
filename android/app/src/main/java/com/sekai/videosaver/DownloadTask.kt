package com.sekai.videosaver

import android.net.Uri

data class DownloadTask(
    val id: Long,
    val url: String,
    var fileName: String,
    val referer: String,
    val cookie: String?,
    var mimeType: String,
    val kind: String = "mp4"
) {
    enum class Status { QUEUED, RUNNING, DONE, FAILED, CANCELED }

    @Volatile var totalBytes: Long = -1L
    @Volatile var downloadedBytes: Long = 0L
    @Volatile var status: Status = Status.QUEUED
    @Volatile var message: String? = null
    @Volatile var savedUri: Uri? = null
    @Volatile var cancelFlag: java.util.concurrent.atomic.AtomicBoolean? = null

    val progress: Int
        get() = when {
            status == Status.DONE -> 100
            totalBytes > 0 -> ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
            else -> 0
        }

    val isActive: Boolean
        get() = status == Status.QUEUED || status == Status.RUNNING

    /** 第二行文案：进行中显示 已下/总量，结束时显示结果 */
    val detailText: String
        get() = when (status) {
            Status.QUEUED -> "排队中"
            Status.RUNNING -> {
                if (totalBytes > 0) {
                    human(downloadedBytes) + " / " + human(totalBytes) + "  ·  " + progress + "%"
                } else {
                    human(downloadedBytes) + "  ·  下载中"
                }
            }
            Status.DONE -> human(downloadedBytes) + "  ·  已保存到相册"
            Status.CANCELED -> "已取消"
            Status.FAILED -> "失败：" + (message ?: "未知错误")
        }

    companion object {
        fun human(bytes: Long): String = when {
            bytes <= 0 -> "0 B"
            bytes < 1024 -> bytes.toString() + " B"
            bytes < 1024 * 1024 -> (bytes / 1024).toString() + " KB"
            bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / 1048576.0)
            else -> String.format("%.2f GB", bytes / 1073741824.0)
        }
    }
}
