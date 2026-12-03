package com.sekai.videosaver

import org.json.JSONObject

data class MediaItem(
    val url: String,
    val kind: String,
    val contentType: String,
    val size: Long,
    val pageUrl: String,
    val poster: String? = null,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val played: Boolean = false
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

    /** 清晰度：按短边像素归档，宽度大于高度时取高的一边。 */
    val qualityText: String
        get() {
            val edge = if (width > height) height else width
            return when {
                edge <= 0 -> ""
                edge >= 2160 -> "4K"
                edge >= 1440 -> "2K"
                edge >= 1080 -> "1080P"
                edge >= 720 -> "720P"
                edge >= 480 -> "480P"
                edge >= 360 -> "360P"
                else -> edge.toString() + "P"
            }
        }

    val durationText: String
        get() {
            if (durationMs <= 0) return ""
            val total = durationMs / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) {
                String.format("%d:%02d:%02d", h, m, s)
            } else {
                String.format("%02d:%02d", m, s)
            }
        }

    /** 列表第二行的展示文本：清晰度 · 时长 · 大小 */
    val metaLine: String
        get() {
            val parts = ArrayList<String>(3)
            val quality = qualityText
            parts.add(if (quality.isNotEmpty()) quality else label)
            val d = durationText
            if (d.isNotEmpty()) parts.add(d)
            parts.add(sizeText)
            return parts.joinToString("  ·  ")
        }

    val canDownloadDirectly: Boolean
        get() = kind == "mp4" || kind == "audio" || kind == "hls"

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
                    poster = o.optString("poster", "").takeIf { it.startsWith("http") },
                    durationMs = o.optLong("duration", 0L),
                    width = o.optInt("width", 0),
                    height = o.optInt("height", 0),
                    played = o.optInt("played", 0) == 1
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
