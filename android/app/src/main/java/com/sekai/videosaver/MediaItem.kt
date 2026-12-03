package com.sekai.videosaver

import org.json.JSONObject

data class MediaItem(
    val url: String,
    val kind: String,
    val contentType: String,
    val size: Long,
    val pageUrl: String,
    val poster: String? = null
) {
    val label: String
        get() = when (kind) {
            "hls" -> "HLS 流"
            "dash" -> "DASH 流"
            "audio" -> "音频"
            else -> "视频"
        }

    val downloadName: String
        get() {
            var name = url.substringBefore('?').substringAfterLast('/', "media")
            if (!name.contains('.')) {
                name += when (kind) {
                    "hls" -> ".m3u8"
                    "dash" -> ".mpd"
                    "audio" -> ".m4a"
                    else -> ".mp4"
                }
            }
            return name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        }

    val sizeText: String
        get() = when {
            size < 1024L -> "大小未知"
            size < 1024 * 1024 -> "${size / 1024} KB"
            else -> String.format("%.1f MB", size / 1048576.0)
        }

    val canDownloadDirectly: Boolean
        get() = kind == "mp4" || kind == "audio"

    companion object {
        fun fromJson(json: String, pageUrl: String): MediaItem? = try {
            val o = JSONObject(json)
            val u = o.optString("url")
            if (u.isBlank() || u.startsWith("blob:") || u.startsWith("data:")) {
                null
            } else {
                MediaItem(
                    url = u,
                    kind = o.optString("kind", "mp4"),
                    contentType = o.optString("ct", ""),
                    size = o.optLong("size", 0L),
                    pageUrl = pageUrl,
                    poster = o.optString("poster", "").takeIf { it.startsWith("http") }
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
