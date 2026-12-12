package com.sekai.videosaver

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内下载引擎。
 *
 * 用它替换 DownloadManager 的原因：
 *  1. 能拿到字节级进度（DownloadManager 只有系统通知栏，界面上看不到）
 *  2. 能带完整请求头（UA / Referer / Cookie），DownloadManager 也支持但不易调
 *  3. 走 App 自己的网络栈，和网页、探测共用同一套代理设置
 *  4. 为后面 HLS 分片下载打底
 *
 * 落盘策略：
 *  - Android 10 及以上：写入 MediaStore 的 Movies 目录，带 IS_PENDING 标记，
 *    写完再置 0，这样相册立即可见，且不需要任何存储权限。
 *  - Android 9 及以下：直接写公共 Movies 目录，需要 WRITE_EXTERNAL_STORAGE。
 */
object DownloadEngine {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val pool = Executors.newFixedThreadPool(2)
    private val segmentPool = Executors.newFixedThreadPool(6)

    /** 自适应并发：默认 6，遇到 429/503 减半，连续成功再慢慢加回来 */
    private val concurrencyLimit = java.util.concurrent.atomic.AtomicInteger(6)
    private val successStreak = java.util.concurrent.atomic.AtomicInteger(0)
    private val main = Handler(Looper.getMainLooper())
    private val tasks = CopyOnWriteArrayList<DownloadTask>()
    private var listener: (() -> Unit)? = null
    private var loaded = false
    private var appContext: Context? = null

    private const val PREFS = "downloads_v1"

    /** 首次进入时恢复历史任务；上次没跑完的标记为中断 */
    fun init(context: Context) {
        appContext = context.applicationContext
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("tasks", null) ?: return
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val task = DownloadTask(
                    id = o.optLong("id"),
                    url = o.optString("url"),
                    fileName = o.optString("fileName"),
                    referer = o.optString("referer"),
                    cookie = null,
                    mimeType = o.optString("mimeType", "video/mp4")
                )
                task.downloadedBytes = o.optLong("downloaded")
                task.totalBytes = o.optLong("total", -1L)
                val saved = o.optString("status", "DONE")
                task.status = when (saved) {
                    "DONE" -> DownloadTask.Status.DONE
                    "CANCELED" -> DownloadTask.Status.CANCELED
                    "FAILED" -> {
                        task.message = o.optString("message", "失败")
                        DownloadTask.Status.FAILED
                    }
                    else -> {
                        // 上次退出时还在下 → 中断
                        task.message = "下载被中断"
                        DownloadTask.Status.FAILED
                    }
                }
                tasks.add(task)
            }
        } catch (e: Exception) {
        }
    }

    private fun persist() {
        val ctx = appContext ?: return
        try {
            val arr = org.json.JSONArray()
            tasks.take(50).forEach { t ->
                arr.put(
                    org.json.JSONObject().apply {
                        put("id", t.id)
                        put("url", t.url)
                        put("fileName", t.fileName)
                        put("referer", t.referer)
                        put("mimeType", t.mimeType)
                        put("downloaded", t.downloadedBytes)
                        put("total", t.totalBytes)
                        put("status", t.status.name)
                        put("message", t.message ?: "")
                    }
                )
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("tasks", arr.toString()).apply()
        } catch (e: Exception) {
        }
    }

    fun setListener(l: (() -> Unit)?) {
        listener = l
        notifyChanged()
    }

    fun snapshot(): List<DownloadTask> = tasks.toList()

    fun activeCount(): Int = tasks.count { it.isActive }

    fun clearFinished() {
        tasks.removeAll { !it.isActive }
        persist()
        notifyChanged()
    }

    fun enqueue(context: Context, item: MediaItem) {
        val app = context.applicationContext
        val cookie = try {
            CookieManager.getInstance().getCookie(item.url)
        } catch (e: Exception) {
            null
        }
        val task = DownloadTask(
            id = System.currentTimeMillis(),
            url = item.url,
            fileName = item.downloadName,
            referer = item.pageUrl,
            cookie = cookie,
            mimeType = if (item.kind == "audio") "audio/mpeg" else "video/mp4",
            kind = item.kind
        )
        val flag = AtomicBoolean(false)
        task.cancelFlag = flag
        tasks.add(0, task)
        notifyChanged()
        persist()
        DownloadService.start(app)
        pool.execute { run(app, task, flag) }
    }

    fun cancel(task: DownloadTask) {
        task.cancelFlag?.set(true)
    }

    fun retry(context: Context, task: DownloadTask) {
        tasks.remove(task)
        val app = context.applicationContext
        val flag = AtomicBoolean(false)
        task.cancelFlag = flag
        task.status = DownloadTask.Status.QUEUED
        task.downloadedBytes = 0
        task.totalBytes = -1
        task.message = null
        tasks.add(0, task)
        notifyChanged()
        persist()
        DownloadService.start(app)
        pool.execute { run(app, task, flag) }
    }

    private fun notifyChanged() {
        main.post { listener?.invoke() }
    }

    private fun run(app: Context, task: DownloadTask, cancel: AtomicBoolean) {
        if (task.kind == "hls" || task.url.contains(".m3u8")) {
            runHls(app, task, cancel)
        } else {
            runDirect(app, task, cancel)
        }
    }

    /**
     * 直链下载：先探一下服务器是否支持 Range。
     * 支持且文件够大就走 4 连接分段下载，否则回退单连接。
     */
    private fun runDirect(app: Context, task: DownloadTask, cancel: AtomicBoolean) {
        var total = -1L
        var supportsRange = false
        try {
            val probe = newConnection(task.url, task)
            probe.setRequestProperty("Range", "bytes=0-1")
            val code = probe.responseCode
            if (code == 206) {
                supportsRange = true
                val contentRange = probe.getHeaderField("Content-Range")
                total = contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
            }
            try {
                probe.disconnect()
            } catch (e: Exception) {
            }
        } catch (e: Exception) {
        }

        if (supportsRange && total > 4L * 1024 * 1024) {
            runParallel(app, task, cancel, total)
        } else {
            runSingle(app, task, cancel)
        }
    }

    private fun runSingle(app: Context, task: DownloadTask, cancel: AtomicBoolean) {
        var conn: HttpURLConnection? = null
        var pendingUri: Uri? = null
        try {
            task.status = DownloadTask.Status.RUNNING
            notifyChanged()

            conn = newConnection(task.url, task)

            val code = conn.responseCode
            if (code !in 200..299) throw httpError(code)
            task.totalBytes = conn.contentLengthLong

            val target = openTarget(app, task)
            pendingUri = target.uri

            conn.inputStream.use { input ->
                target.stream.use { output ->
                    val buf = ByteArray(128 * 1024)
                    var lastNotify = 0L
                    while (true) {
                        if (cancel.get()) throw CanceledException()
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        task.downloadedBytes += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotify > 250) {
                            lastNotify = now
                            notifyChanged()
                        }
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= 29 && pendingUri != null) {
                publish(app, pendingUri)
            }
            task.savedUri = pendingUri
            task.status = DownloadTask.Status.DONE
            persist()
            notifyChanged()
        } catch (e: CanceledException) {
            discard(app, pendingUri, task)
            task.status = DownloadTask.Status.CANCELED
            persist()
            notifyChanged()
        } catch (e: Exception) {
            discard(app, pendingUri, task)
            task.status = DownloadTask.Status.FAILED
            task.message = friendlyMessage(e)
            persist()
            notifyChanged()
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
            }
        }
    }

    /** 4 连接分段下载到临时文件，完成后整份拷进媒体库 */
    private fun runParallel(app: Context, task: DownloadTask, cancel: AtomicBoolean, total: Long) {
        var pendingUri: Uri? = null
        var temp: File? = null
        try {
            task.status = DownloadTask.Status.RUNNING
            task.totalBytes = total
            notifyChanged()

            val tmp = File(app.cacheDir, "dl_" + task.id + ".part")
            temp = tmp
            java.io.RandomAccessFile(tmp, "rw").use { it.setLength(total) }

            val parts = 4
            val chunk = total / parts
            val counter = java.util.concurrent.atomic.AtomicLong(0)
            val failure = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
            val latch = java.util.concurrent.CountDownLatch(parts)

            for (p in 0 until parts) {
                val start = p * chunk
                val end = if (p == parts - 1) total - 1 else start + chunk - 1
                if (end < start) {
                    latch.countDown()
                    continue
                }
                segmentPool.execute {
                    try {
                        downloadRange(task, cancel, start, end, tmp, counter)
                    } catch (e: Exception) {
                        failure.compareAndSet(null, e)
                    } finally {
                        latch.countDown()
                    }
                }
            }

            while (!latch.await(400, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (cancel.get()) throw CanceledException()
                task.downloadedBytes = counter.get()
                notifyChanged()
            }
            failure.get()?.let { throw it }
            if (cancel.get()) throw CanceledException()
            task.downloadedBytes = counter.get()
            notifyChanged()

            val target = openTarget(app, task)
            pendingUri = target.uri
            target.stream.use { out ->
                tmp.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            tmp.delete()

            if (Build.VERSION.SDK_INT >= 29 && pendingUri != null) publish(app, pendingUri)
            task.savedUri = pendingUri
            task.status = DownloadTask.Status.DONE
            persist()
            notifyChanged()
        } catch (e: CanceledException) {
            discard(app, pendingUri, task)
            task.status = DownloadTask.Status.CANCELED
            persist()
            notifyChanged()
        } catch (e: Exception) {
            discard(app, pendingUri, task)
            task.status = DownloadTask.Status.FAILED
            task.message = friendlyMessage(e)
            persist()
            notifyChanged()
        } finally {
            try {
                temp?.delete()
            } catch (e: Exception) {
            }
        }
    }

    /** 下载 [start, end] 区间写入临时文件；断线从断点续，最多 4 次 */
    private fun downloadRange(
        task: DownloadTask,
        cancel: AtomicBoolean,
        start: Long,
        end: Long,
        file: File,
        counter: java.util.concurrent.atomic.AtomicLong
    ) {
        var pos = start
        var attempt = 0
        while (pos <= end) {
            if (cancel.get()) throw CanceledException()
            attempt++
            var conn: HttpURLConnection? = null
            try {
                conn = newConnection(task.url, task)
                conn.setRequestProperty("Range", "bytes=" + pos + "-" + end)
                val code = conn.responseCode
                if (code !in 200..299) throw httpError(code)
                java.io.RandomAccessFile(file, "rw").use { raf ->
                    raf.seek(pos)
                    conn.inputStream.use { input ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            if (cancel.get()) throw CanceledException()
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            pos += n
                            counter.addAndGet(n.toLong())
                        }
                    }
                }
                if (pos > end) return
                throw IOException("连接提前结束")
            } catch (e: CanceledException) {
                throw e
            } catch (e: Exception) {
                val code = httpCodeOf(e)
                if (code in 400..499 && code != 408 && code != 429) throw e
                if (isFatal(e)) throw e
                if (code == 429 || code == 503) dropConcurrency()
                if (attempt >= 5) throw e
                sleepBackoff(attempt, retryAfterOf(e))
            } finally {
                try {
                    conn?.disconnect()
                } catch (e: Exception) {
                }
            }
        }
    }

    private fun runHls(app: Context, task: DownloadTask, cancel: AtomicBoolean) {
        var pendingUri: Uri? = null
        try {
            task.status = DownloadTask.Status.RUNNING
            notifyChanged()

            var playlistUrl = task.url
            var text = fetchText(playlistUrl, task)
            var playlist = M3u8.parse(text, playlistUrl)

            // 多清晰度的 master：先挑最高的一档
            if (playlist.isMaster) {
                val best = playlist.variants.maxByOrNull {
                    it.height.toLong() * 100000L + it.bandwidth
                } ?: throw IOException("播放列表里没有清晰度")
                playlistUrl = best.url
                text = fetchText(playlistUrl, task)
                playlist = M3u8.parse(text, playlistUrl)
            }

            if (playlist.segments.isEmpty()) throw IOException("播放列表里没有分片")

            val fmp4 = playlist.looksFmp4
            task.fileName = task.fileName
                .replace(Regex("\\.m3u8.*$"), "")
                .replace(Regex("\\.mp4$|\\.ts$"), "") +
                (if (fmp4) ".mp4" else ".ts")
            task.mimeType = if (fmp4) "video/mp4" else "video/mp2t"

            val target = openTarget(app, task)
            pendingUri = target.uri

            val totalSteps = playlist.segments.size + if (playlist.mapUri != null) 1 else 0
            var steps = 0

            // 密钥先一次性取齐，避免多个下载线程同时去拉
            val keys = HashMap<String, ByteArray>()
            playlist.segments.mapNotNull { it.keyUri }.distinct().forEach { keyUri ->
                keys[keyUri] = fetchBytes(keyUri, task, cancel, 0, -1)
            }

            target.stream.use { out ->
                if (playlist.mapUri != null) {
                    if (cancel.get()) throw CanceledException()
                    streamTo(playlist.mapUri, task, cancel, 0, -1, out) {
                        task.downloadedBytes += it
                    }
                    steps++
                    notifyChanged()
                }

                // 连续流水线：写第 N 片时，后面 6 片已经在下载。
                // 原来固定 4 片一批，必须等最慢的一片才写，快的线程白等。
                val segments = playlist.segments
                val window = 6
                val results = java.util.concurrent.ConcurrentHashMap<Int, ByteArray>()
                val failure = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
                val lock = java.lang.Object()
                var submitted = 0
                var written = 0

                while (written < segments.size) {
                    if (cancel.get()) throw CanceledException()

                    while (submitted < segments.size &&
                        submitted - written < minOf(window, concurrencyLimit.get())
                    ) {
                        val index = submitted
                        val segment = segments[index]
                        segmentPool.execute {
                            try {
                                if (cancel.get()) throw CanceledException()
                                var bytes = fetchBytesRetry(
                                    segment.url, task, cancel,
                                    segment.rangeLength, segment.rangeOffset
                                )
                                val keyUri = segment.keyUri
                                if (keyUri != null) {
                                    val key = keys[keyUri]
                                    if (key != null) {
                                        bytes = decrypt(bytes, key, segment.iv ?: ivFromSequence(segment.sequence))
                                    }
                                }
                                results[index] = bytes
                            } catch (e: Exception) {
                                failure.compareAndSet(null, e)
                            } finally {
                                synchronized(lock) { lock.notifyAll() }
                            }
                        }
                        submitted++
                    }

                    var data = results.remove(written)
                    while (data == null) {
                        failure.get()?.let { throw it }
                        if (cancel.get()) throw CanceledException()
                        synchronized(lock) { lock.wait(200) }
                        data = results.remove(written)
                    }

                    out.write(data)
                    task.downloadedBytes += data.size
                    steps++
                    if (steps > 0) {
                        task.totalBytes = (task.downloadedBytes.toDouble() / steps * totalSteps).toLong()
                    }
                    notifyChanged()
                    written++
                }
            }

            if (Build.VERSION.SDK_INT >= 29 && pendingUri != null) publish(app, pendingUri)
            task.savedUri = pendingUri
            task.status = DownloadTask.Status.DONE
            persist()
            notifyChanged()
        } catch (e: CanceledException) {
            discard(app, pendingUri, task)
            task.status = DownloadTask.Status.CANCELED
            persist()
            notifyChanged()
        } catch (e: Exception) {
            discard(app, pendingUri, task)
            task.status = DownloadTask.Status.FAILED
            task.message = friendlyMessage(e)
            persist()
            notifyChanged()
        }
    }

    /** 把底层异常翻成人能看懂的说明 */
    private fun friendlyMessage(e: Exception): String {
        val m = (e.message ?: "").lowercase()
        return when {
            m.contains("connection closed") ||
                m.contains("unexpected end of stream") ||
                m.contains("eof") ->
                "连接被服务器中断（可重试）"

            m.contains("timeout") || m.contains("timed out") ->
                "网络超时（可重试）"

            m.contains("connection reset") || m.contains("broken pipe") ->
                "连接被重置（可重试）"

            m.contains("unable to resolve host") || m.contains("unknownhost") ->
                "域名解析失败，检查代理是否在线"

            m.contains("certificate") || m.contains("ssl") || m.contains("trust anchor") ->
                "HTTPS 证书校验失败（代理拦截或证书过期）"

            m.contains("too many") || m.contains("429") ->
                "请求过于频繁，被服务器限流"

            else -> e.message ?: e.javaClass.simpleName
        }
    }

    private fun originOf(url: String): String = try {
        val u = java.net.URI(url)
        if (u.port > 0) u.scheme + "://" + u.host + ":" + u.port else u.scheme + "://" + u.host
    } catch (e: Exception) {
        ""
    }

    private fun httpError(code: Int): IOException = when (code) {
        403 -> IOException("HTTP 403 · 链接已过期或需要登录")
        404 -> IOException("HTTP 404 · 资源不存在")
        410 -> IOException("HTTP 410 · 链接已失效")
        else -> IOException("HTTP " + code)
    }

    private fun newConnection(url: String, task: DownloadTask): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 40000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            if (task.referer.startsWith("http")) {
                setRequestProperty("Referer", task.referer)
                val origin = originOf(task.referer)
                if (origin.isNotEmpty()) setRequestProperty("Origin", origin)
            }
            task.cookie?.let { setRequestProperty("Cookie", it) }
        }

    private fun fetchText(url: String, task: DownloadTask): String {
        var last: Exception? = null
        for (attempt in 1..3) {
            val conn = newConnection(url, task)
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw httpError(code)
                return conn.inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                last = e
                if (attempt < 3) {
                    try {
                        Thread.sleep(500L * attempt)
                    } catch (ie: InterruptedException) {
                    }
                }
            } finally {
                try {
                    conn.disconnect()
                } catch (e: Exception) {
                }
            }
        }
        throw last ?: IOException("播放列表获取失败")
    }

    /** 带重试的分片拉取：分类重试 + 指数退避 + 抖动；429/503 时降低并发 */
    private fun fetchBytesRetry(
        url: String,
        task: DownloadTask,
        cancel: AtomicBoolean,
        rangeLength: Long,
        rangeOffset: Long,
        attempts: Int = 5
    ): ByteArray {
        var last: Exception? = null
        for (a in 1..attempts) {
            if (cancel.get()) throw CanceledException()
            try {
                val bytes = fetchBytes(url, task, cancel, rangeLength, rangeOffset)
                bumpConcurrency()
                return bytes
            } catch (e: CanceledException) {
                throw e
            } catch (e: Exception) {
                last = e
                // 4xx（除 408/429）重试也没用，直接失败，避免放大请求
                val code = httpCodeOf(e)
                if (code in 400..499 && code != 408 && code != 429) throw e
                if (isFatal(e)) throw e

                if (code == 429 || code == 503) {
                    dropConcurrency()
                }
                if (a < attempts) sleepBackoff(a, retryAfterOf(e))
            }
        }
        throw last ?: IOException("下载失败")
    }

    private fun httpCodeOf(e: Exception): Int {
        val msg = e.message ?: return -1
        Regex("HTTP (\\d{3})").find(msg)?.let { return it.groupValues[1].toIntOrNull() ?: -1 }
        return -1
    }

    private fun isFatal(e: Exception): Boolean {
        val m = (e.message ?: "").lowercase()
        return m.contains("certificate") || m.contains("trust anchor") ||
            m.contains("no space left") || m.contains("read-only")
    }

    private fun retryAfterOf(e: Exception): Long {
        val m = (e.message ?: "").lowercase()
        Regex("retry-after[^0-9]{0,4}(\\d{1,4})").find(m)?.let {
            return (it.groupValues[1].toLongOrNull() ?: 0L) * 1000
        }
        return 0L
    }

    /** base 1s、指数翻倍、上限 20s，叠加 0.5~1.5 抖动，避免同步重试风暴 */
    private fun sleepBackoff(attempt: Int, retryAfterMs: Long) {
        val wait = if (retryAfterMs > 0) {
            minOf(retryAfterMs, 60_000L)
        } else {
            val base = minOf(20_000L, 1000L * (1L shl (attempt - 1)))
            (base * (0.5 + Math.random())).toLong()
        }
        try {
            Thread.sleep(wait)
        } catch (e: InterruptedException) {
        }
    }

    private fun bumpConcurrency() {
        if (successStreak.incrementAndGet() % 10 == 0) {
            concurrencyLimit.updateAndGet { minOf(6, it + 1) }
        }
    }

    private fun dropConcurrency() {
        successStreak.set(0)
        concurrencyLimit.updateAndGet { maxOf(2, it / 2) }
    }

    private fun fetchBytes(
        url: String,
        task: DownloadTask,
        cancel: AtomicBoolean,
        rangeLength: Long,
        rangeOffset: Long
    ): ByteArray {
        val conn = newConnection(url, task)
        try {
            if (rangeLength > 0) {
                val start = if (rangeOffset >= 0) rangeOffset else 0L
                conn.setRequestProperty("Range", "bytes=" + start + "-" + (start + rangeLength - 1))
            }
            val code = conn.responseCode
            if (code !in 200..299) throw httpError(code)
            val expected = conn.contentLengthLong
            val buffer = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val chunk = ByteArray(128 * 1024)
                while (true) {
                    if (cancel.get()) throw CanceledException()
                    val read = input.read(chunk)
                    if (read < 0) break
                    buffer.write(chunk, 0, read)
                }
            }
            // 连接被对端提前关掉时，流会正常返回 EOF 但字节数不足，
            // 不校验就会写进一个截断的分片，产物直接坏掉。
            if (expected > 0 && buffer.size().toLong() != expected) {
                throw IOException(
                    "数据不完整（" + buffer.size() + "/" + expected + " 字节），连接被中断"
                )
            }
            return buffer.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    /** 直接把字节写进输出流，不经过内存缓冲——单文件分片的流有几百 MB，缓冲会 OOM */
    private fun streamTo(
        url: String,
        task: DownloadTask,
        cancel: AtomicBoolean,
        rangeLength: Long,
        rangeOffset: Long,
        out: java.io.OutputStream,
        onChunk: (Int) -> Unit
    ) {
        val conn = newConnection(url, task)
        try {
            if (rangeLength > 0) {
                val start = if (rangeOffset >= 0) rangeOffset else 0L
                conn.setRequestProperty("Range", "bytes=" + start + "-" + (start + rangeLength - 1))
            }
            val code = conn.responseCode
            if (code !in 200..299) throw httpError(code)

            // 服务器忽略 Range 返回整文件时，自己跳过前缀并截断
            var skip = if (code == 200 && rangeOffset > 0) rangeOffset else 0L
            var remain = if (rangeLength > 0 && code == 200) rangeLength else -1L

            conn.inputStream.use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    if (cancel.get()) throw CanceledException()
                    val read = input.read(buffer)
                    if (read < 0) break
                    var offset = 0
                    var length = read
                    if (skip > 0) {
                        val cut = minOf(skip, length.toLong()).toInt()
                        skip -= cut
                        offset += cut
                        length -= cut
                        if (length == 0) continue
                    }
                    if (remain >= 0) {
                        if (remain == 0L) break
                        if (length > remain) length = remain.toInt()
                        remain -= length
                    }
                    out.write(buffer, offset, length)
                    onChunk(length)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun decrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray = try {
        if (data.size < 32 || data.size % 16 != 0) {
            data
        } else {
            val spec = javax.crypto.spec.SecretKeySpec(key, "AES")
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, spec, javax.crypto.spec.IvParameterSpec(iv))
            cipher.doFinal(data)
        }
    } catch (e: Exception) {
        data
    }

    /** EXT-X-KEY 没写 IV 时，按规范用分片序号（大端 128 位）当 IV */
    private fun ivFromSequence(sequence: Long): ByteArray {
        val iv = ByteArray(16)
        for (i in 0 until 8) {
            iv[15 - i] = ((sequence ushr (8 * i)) and 0xFF).toByte()
        }
        return iv
    }

    private class Target(val stream: java.io.OutputStream, val uri: Uri?)

    private fun openTarget(app: Context, task: DownloadTask): Target {
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = if (task.mimeType.startsWith("audio")) {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, task.fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, task.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(collection, values)
                ?: throw IOException("无法创建媒体条目")
            val stream = app.contentResolver.openOutputStream(uri)
                ?: throw IOException("无法写入媒体文件")
            return Target(stream, uri)
        }

        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        if (!dir.exists()) dir.mkdirs()
        var file = File(dir, task.fileName)
        if (file.exists()) {
            val base = task.fileName.substringBeforeLast('.')
            val ext = task.fileName.substringAfterLast('.', "")
            var index = 1
            while (file.exists()) {
                val name = if (ext.isEmpty()) base + " (" + index + ")" else base + " (" + index + ")." + ext
                file = File(dir, name)
                index++
            }
        }
        return Target(file.outputStream(), Uri.fromFile(file))
    }

    private fun publish(app: Context, uri: Uri) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            app.contentResolver.update(uri, values, null, null)
        } catch (e: Exception) {
        }
    }

    private fun discard(app: Context, uri: Uri?, task: DownloadTask) {
        if (uri == null) return
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                app.contentResolver.delete(uri, null, null)
            } else {
                uri.path?.let { File(it).delete() }
            }
        } catch (e: Exception) {
        }
    }

    private class CanceledException : IOException("canceled")
}
