package com.sekai.videosaver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 极简缩略图加载：线程池 + 内存缓存，不引第三方库。
 */
object ThumbLoader {

    private val cache = LruCache<String, Bitmap>(60)
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String?, referer: String?, target: ImageView) {
        if (url.isNullOrBlank()) return
        val cached = cache.get(url)
        if (cached != null) {
            target.tag = null
            target.scaleType = ImageView.ScaleType.CENTER_CROP
            target.setImageBitmap(cached)
            return
        }
        target.tag = url
        pool.execute {
            val bmp = fetch(url, referer)
            if (bmp != null) {
                cache.put(url, bmp)
                main.post {
                    if (target.tag == url) {
                        target.scaleType = ImageView.ScaleType.CENTER_CROP
                        target.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun fetch(url: String, referer: String?): Bitmap? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        )
        if (!referer.isNullOrBlank()) {
            conn.setRequestProperty("Referer", referer)
        }
        conn.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (e: Exception) {
        null
    }
}
