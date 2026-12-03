package com.sekai.videosaver

import java.net.URL

/**
 * m3u8 解析。只处理下载需要的标签：
 *  - EXT-X-STREAM-INF  多清晰度（master playlist）
 *  - EXTINF            分片时长
 *  - EXT-X-MAP         分片初始化段（fMP4 必须有）
 *  - EXT-X-KEY         AES-128 加密
 *  - EXT-X-BYTERANGE   单文件多分片
 *  - EXT-X-MEDIA-SEQUENCE   IV 缺省时要用它推导
 */
object M3u8 {

    data class Variant(val url: String, val bandwidth: Long, val width: Int, val height: Int)

    data class Segment(
        val url: String,
        val rangeLength: Long,
        val rangeOffset: Long,
        val keyUri: String?,
        val iv: ByteArray?,
        val sequence: Long
    )

    data class Playlist(
        val isMaster: Boolean = false,
        val variants: List<Variant> = emptyList(),
        val segments: List<Segment> = emptyList(),
        val mapUri: String? = null,
        val mapKeyUri: String? = null,
        val durationMs: Long = 0L
    ) {
        val looksFmp4: Boolean
            get() = mapUri != null || segments.any { it.url.contains(".m4s") || it.url.contains(".mp4") }
    }

    fun resolve(base: String, ref: String): String = try {
        if (ref.startsWith("http://") || ref.startsWith("https://")) ref
        else URL(URL(base), ref).toString()
    } catch (e: Exception) {
        ref
    }

    fun parse(text: String, baseUrl: String): Playlist {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val variants = ArrayList<Variant>()
        val segments = ArrayList<Segment>()
        var isMaster = false
        var mapUri: String? = null
        var pendingKey: String? = null
        var pendingIv: ByteArray? = null
        var pendingBandwidth = 0L
        var pendingW = 0
        var pendingH = 0
        var durationMs = 0L
        var sequence = 0L
        var rangeLength = 0L
        var rangeOffset = -1L
        var nextRangeOffset = 0L
        var lastDuration = 0.0

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    isMaster = true
                    val a = attrs(line.substringAfter(':'))
                    pendingBandwidth = a["BANDWIDTH"]?.toLongOrNull() ?: 0L
                    val res = a["RESOLUTION"]
                    if (res != null && res.contains('x')) {
                        pendingW = res.substringBefore('x').toIntOrNull() ?: 0
                        pendingH = res.substringAfter('x').toIntOrNull() ?: 0
                    }
                }

                line.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(line.substringAfter(':'))
                    if (a["METHOD"] == "AES-128") {
                        pendingKey = a["URI"]?.let { resolve(baseUrl, it) }
                        pendingIv = a["IV"]?.removePrefix("0x")?.let { hex(it) }
                    } else if (a["METHOD"] == "NONE") {
                        pendingKey = null
                        pendingIv = null
                    }
                }

                line.startsWith("#EXT-X-MAP:") -> {
                    val a = attrs(line.substringAfter(':'))
                    a["URI"]?.let { mapUri = resolve(baseUrl, it) }
                }

                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ->
                    sequence = line.substringAfter(':').toLongOrNull() ?: 0L

                line.startsWith("#EXTINF:") ->
                    lastDuration = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0

                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    val v = line.substringAfter(':')
                    rangeLength = v.substringBefore('@').toLongOrNull() ?: 0L
                    // 不写 @offset 时，按规范从上一段的结尾继续
                    rangeOffset = if (v.contains('@')) {
                        v.substringAfter('@').toLongOrNull() ?: 0L
                    } else {
                        nextRangeOffset
                    }
                }

                line.startsWith("#") -> Unit

                else -> {
                    if (isMaster) {
                        variants.add(
                            Variant(resolve(baseUrl, line), pendingBandwidth, pendingW, pendingH)
                        )
                    } else {
                        segments.add(
                            Segment(
                                url = resolve(baseUrl, line),
                                rangeLength = rangeLength,
                                rangeOffset = rangeOffset,
                                keyUri = pendingKey,
                                iv = pendingIv,
                                sequence = sequence
                            )
                        )
                        durationMs += (lastDuration * 1000).toLong()
                        sequence++
                        if (rangeLength > 0) {
                            nextRangeOffset = (if (rangeOffset >= 0) rangeOffset else 0L) + rangeLength
                        }
                        rangeLength = 0
                        rangeOffset = -1
                    }
                }
            }
        }

        return Playlist(isMaster, variants, segments, mapUri, pendingKey, durationMs)
    }

    /** 解析 KEY=VALUE 列表，值可能是带逗号的引号串（URI="a,b"） */
    private fun attrs(input: String): Map<String, String> {
        val map = HashMap<String, String>()
        val sb = StringBuilder()
        var inQuotes = false
        val items = ArrayList<String>()
        for (c in input) {
            when {
                c == '"' -> {
                    inQuotes = !inQuotes
                    sb.append(c)
                }
                c == ',' && !inQuotes -> {
                    items.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
        }
        if (sb.isNotEmpty()) items.add(sb.toString())
        for (item in items) {
            val idx = item.indexOf('=')
            if (idx <= 0) continue
            val k = item.substring(0, idx).trim()
            val v = item.substring(idx + 1).trim().trim('"')
            map[k] = v
        }
        return map
    }

    private fun hex(s: String): ByteArray? = try {
        val clean = s.trim()
        ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    } catch (e: Exception) {
        null
    }
}
