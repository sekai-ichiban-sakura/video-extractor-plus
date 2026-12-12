package com.sekai.videosaver

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.LinkedHashMap

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var urlEdit: EditText
    private lateinit var backBtn: ImageButton
    private lateinit var lockIcon: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var fab: TextView
    private lateinit var sheet: LinearLayout
    private lateinit var sheetTitle: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var stripText: TextView
    private lateinit var stripPct: TextView
    private lateinit var stripBar: ProgressBar
    private lateinit var dlSheet: LinearLayout
    private lateinit var dlTitle: TextView
    private lateinit var dlList: LinearLayout
    private lateinit var histSheet: LinearLayout
    private lateinit var histTitle: TextView
    private lateinit var histList: LinearLayout
    private lateinit var histScroll: ScrollView
    private lateinit var snack: LinearLayout
    private lateinit var snackText: TextView
    private var snackHide: Runnable? = null
    private lateinit var dlScroll: ScrollView
    private lateinit var mediaScroll: ScrollView

    private val items = LinkedHashMap<String, MediaItem>()
    private val metaViews = HashMap<String, TextView>()
    private var pendingDownload: MediaItem? = null
    private var sheetOpen = false
    private var dlOpen = false
    private var histOpen = false
    private var pageTitle: String = ""
    private var showAll = false
    private var pagePoster: String? = null
    private var currentUrl: String = ""
    private val scrollMap = HashMap<String, Int>()
    private var pendingScroll: Int? = null
    private val probeQueue = java.util.concurrent.Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = COLOR_BG
        window.navigationBarColor = COLOR_BG
        var flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (Build.VERSION.SDK_INT >= 26) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags

        val root = FrameLayout(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            setBackgroundColor(COLOR_BG)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        }

        backBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back)
            imageTintList = ColorStateList.valueOf(COLOR_ICON)
            background = getDrawable(R.drawable.ripple_circle)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { goBack() }
        }

        val omnibox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(COLOR_SURFACE, 20)
            setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(4)
            }
        }

        lockIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_lock)
            imageTintList = ColorStateList.valueOf(COLOR_SUB)
            layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply {
                marginEnd = dp(9)
            }
        }

        urlEdit = EditText(this).apply {
            background = null
            setSingleLine()
            textSize = 14f
            setTextColor(COLOR_TEXT)
            setHintTextColor(COLOR_SUB)
            hint = "搜索或输入网址"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    loadInput()
                    true
                } else {
                    false
                }
            }
        }

        val menuBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_more_vert)
            imageTintList = ColorStateList.valueOf(COLOR_ICON)
            background = getDrawable(R.drawable.ripple_circle)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { showMenu(this) }
        }

        omnibox.addView(lockIcon)
        omnibox.addView(urlEdit)
        header.addView(backBtn)
        header.addView(omnibox)
        header.addView(menuBtn)

        val divider = View(this).apply {
            setBackgroundColor(COLOR_DIVIDER)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(COLOR_ACCENT)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
            visibility = View.GONE
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                // 去掉 UA 里的 "; wv"，让站点按普通 Chrome 对待，减少"请下载 App"的拦截页
                userAgentString = UA_CHROME
                allowFileAccess = true
            }
            addJavascriptInterface(Bridge(), "VS")
            setOnScrollChangeListener { _, _, scrollY, _, _ ->
                if (currentUrl.isNotEmpty()) scrollMap[currentUrl] = scrollY
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(
                    view: WebView?,
                    url: String?,
                    favicon: android.graphics.Bitmap?
                ) {
                    super.onPageStarted(view, url, favicon)
                    currentUrl = url ?: currentUrl
                    pageTitle = ""
                    items.clear()
                    pagePoster = null
                    showAll = false
                    refreshFab()
                    if (sheetOpen) renderRows()
                    this@MainActivity.progress.visibility = View.VISIBLE
                    this@MainActivity.progress.progress = 0
                    view?.evaluateJavascript(SnifferScript.JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    currentUrl = url ?: currentUrl
                    if (url != null && url.startsWith("http")) {
                        HistoryStore.add(this@MainActivity, url, pageTitle)
                    }
                    this@MainActivity.progress.visibility = View.GONE
                    urlEdit.setText(url ?: "")
                    lockIcon.visibility =
                        if (url != null && url.startsWith("https://")) View.VISIBLE else View.INVISIBLE

                    // 返回上一页时把滚动位置还原，不然会跳回页面顶部
                    val target = pendingScroll
                    if (target != null && url != null && target > 0) {
                        pendingScroll = null
                        view?.postDelayed({
                            view.scrollTo(0, target)
                        }, 180)
                    }
                    updateBackState()
                    view?.evaluateJavascript(SnifferScript.JS, null)
                    applyPagePoster(view)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val u = request?.url?.toString() ?: return false
                    if (!u.startsWith("http://") && !u.startsWith("https://")) {
                        return true
                    }
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val url = request?.url?.toString()
                    if (url != null && !looksLikeSegment(url)) {
                        val kind = quickKind(url)
                        if (kind != null) {
                            runOnUiThread {
                                addItem(MediaItem(url, kind, "", 0L, url, null))
                            }
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    pageTitle = title ?: ""
                }

                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress < 100) {
                        this@MainActivity.progress.visibility = View.VISIBLE
                        this@MainActivity.progress.progress = newProgress
                    } else {
                        this@MainActivity.progress.visibility = View.GONE
                    }
                }
            }
        }

        content.addView(header)
        content.addView(divider)
        content.addView(progress)
        content.addView(webView)
        root.addView(content)

        fab = TextView(this).apply {
            background = oval(COLOR_ACCENT)
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            elevation = dp(6).toFloat()
            visibility = View.GONE
            setOnClickListener { showSheet() }
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(16)
                bottomMargin = dp(24)
            }
        }
        root.addView(fab)

        sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundTop(COLOR_BG, 16)
            elevation = dp(16).toFloat()
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val handle = View(this).apply {
            background = round(COLOR_SURFACE, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        }

        val sheetHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(8), dp(4))
        }

        sheetTitle = TextView(this).apply {
            textSize = 15f
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val closeBtn = TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(COLOR_SUB)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { hideSheet() }
        }

        sheetHeader.addView(sheetTitle)
        sheetHeader.addView(closeBtn)

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(12))
        }

        mediaScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300))
            addView(listBox)
        }

        sheet.addView(handle)
        sheet.addView(sheetHeader)
        sheet.addView(mediaScroll)
        root.addView(sheet)

        // ---- 底部下载条（Chrome 式的下载中提示） ----
        strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundTop(COLOR_BG, 12)
            elevation = dp(8).toFloat()
            visibility = View.GONE
            setOnClickListener { showDownloads() }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val stripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(6))
        }

        stripText = TextView(this).apply {
            textSize = 13f
            setTextColor(COLOR_TEXT)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        stripPct = TextView(this).apply {
            textSize = 13f
            setTextColor(COLOR_ACCENT)
            setPadding(dp(12), 0, 0, 0)
        }

        stripRow.addView(stripText)
        stripRow.addView(stripPct)

        stripBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(COLOR_ACCENT)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2)
            )
        }

        strip.addView(stripRow)
        strip.addView(stripBar)
        root.addView(strip)

        // ---- 下载任务面板 ----
        dlSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundTop(COLOR_BG, 16)
            elevation = dp(16).toFloat()
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val dlHandle = View(this).apply {
            background = round(COLOR_SURFACE, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        }

        val dlHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(8), dp(4))
        }

        dlTitle = TextView(this).apply {
            textSize = 15f
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val dlClose = TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(COLOR_SUB)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { hideDownloads() }
        }

        dlHeader.addView(dlTitle)
        dlHeader.addView(dlClose)

        dlList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(12))
        }

        dlScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(320)
            )
            addView(dlList)
        }

        dlSheet.addView(dlHandle)
        dlSheet.addView(dlHeader)
        dlSheet.addView(dlScroll)
        root.addView(dlSheet)

        // ---- 历史记录面板 ----
        histSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundTop(COLOR_BG, 16)
            elevation = dp(16).toFloat()
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val histHandle = View(this).apply {
            background = round(COLOR_SURFACE, 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        }

        val histHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(8), dp(4))
        }

        histTitle = TextView(this).apply {
            textSize = 15f
            setTextColor(COLOR_TEXT)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val histClose = TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(COLOR_SUB)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { hideHistory() }
        }

        histHeader.addView(histTitle)
        histHeader.addView(histClose)

        histList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(12))
        }

        histScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(360)
            )
            addView(histList)
        }

        histSheet.addView(histHandle)
        histSheet.addView(histHeader)
        histSheet.addView(histScroll)
        root.addView(histSheet)

        // ---- 下载提示条（Chrome 的 snackbar 形态） ----
        snack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0xFF323232.toInt(), 8)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            visibility = View.GONE
            alpha = 0f
            setOnClickListener {
                hideSnack()
                showDownloads()
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply {
                leftMargin = dp(16)
                rightMargin = dp(16)
                bottomMargin = dp(76)
            }
        }

        snackText = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }

        snack.addView(snackText)
        root.addView(snack)

        setContentView(root)

        DownloadEngine.init(this)
        DownloadEngine.setListener { renderDownloads() }
        renderDownloads()

        val incoming = extractIncomingUrl(intent)
        if (incoming != null) {
            urlEdit.setText(incoming)
            webView.loadUrl(incoming)
        } else {
            loadInput()
        }
    }

    /** 支持三种入口：点链接（VIEW）、分享文本（SEND）、命令行传 URL */
    private fun extractIncomingUrl(intent: android.content.Intent?): String? {
        if (intent == null) return null
        intent.dataString?.let { if (it.startsWith("http")) return it }
        if (intent.action == android.content.Intent.ACTION_SEND) {
            val text = intent.getStringExtra(android.content.Intent.EXTRA_TEXT)
                ?: intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT)
            if (text != null) {
                Regex("https?://[^\\s\"'<>\\u4e00-\\u9fa5]+").find(text)?.let { return it.value }
            }
        }
        return null
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = extractIncomingUrl(intent)
        if (incoming != null) {
            urlEdit.setText(incoming)
            webView.loadUrl(incoming)
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onMedia(json: String) {
            // 这里跑在 JavaBridge 线程，绝对不能碰任何 WebView 方法
            // （webView.url 会抛 "WebView method was called on thread 'JavaBridge'"）
            val page = currentUrl
            runOnUiThread {
                val item = MediaItem.fromJson(json, page) ?: return@runOnUiThread
                addItem(item)
            }
        }
    }

    private fun addItem(item: MediaItem) {
        if (looksLikeSegment(item.url)) return
        val existing = items[item.url]
        if (existing != null) {
            if (item.played && !existing.played) {
                items[item.url] = existing.copy(
                    played = true,
                    durationMs = if (item.durationMs > 0) item.durationMs else existing.durationMs,
                    width = if (item.width > 0) item.width else existing.width,
                    height = if (item.height > 0) item.height else existing.height,
                    poster = item.poster ?: existing.poster
                )
                refreshFab()
                if (sheetOpen) renderRows()
            }
            return
        }
        if (items.size >= 40) return
        val fixed = if (item.poster.isNullOrBlank() && pagePoster != null) {
            item.copy(poster = pagePoster)
        } else {
            item
        }

        // 同一路视频的不同清晰度/镜像会以不同 URL 出现，按「同片名 / 同时长同域」折叠，
        // 只保留清晰度最高（再比体积）的那条。
        if (fixed.played) {
            val twin = items.values.firstOrNull {
                it.played && it.url != fixed.url && isSameVideo(it, fixed)
            }
            if (twin != null) {
                items.remove(twin.url)
                val better = if (fixed.height > twin.height ||
                    (fixed.height == twin.height && fixed.size > twin.size)
                ) {
                    fixed
                } else {
                    twin
                }
                items[better.url] = better
                refreshFab()
                if (sheetOpen) renderRows()
                return
            }
        }

        items[fixed.url] = fixed
        refreshFab()
        if (sheetOpen) renderRows()
        if (items.size <= 12) probeMeta(fixed)
    }

    /**
     * HLS：拉一次播放列表。
     *  - master playlist → 拆成多档清晰度，每档一个可下载条目
     *  - media playlist  → 用 EXTINF 之和补时长
     */
    private fun expandHls(item: MediaItem) {
        var text: String? = null
        try {
            val conn = java.net.URL(item.url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA_CHROME)
            conn.setRequestProperty("Accept", "*/*")
            if (item.pageUrl.startsWith("http")) {
                conn.setRequestProperty("Referer", item.pageUrl)
                val origin = originOf(item.pageUrl)
                if (origin.isNotEmpty()) conn.setRequestProperty("Origin", origin)
            }
            CookieManager.getInstance().getCookie(item.url)?.let {
                conn.setRequestProperty("Cookie", it)
            }
            if (conn.responseCode in 200..299) {
                text = conn.inputStream.bufferedReader().use { it.readText() }
            }
            conn.disconnect()
        } catch (e: Exception) {
        }

        val body = text ?: return
        val playlist = try {
            M3u8.parse(body, item.url)
        } catch (e: Exception) {
            return
        }

        if (playlist.isMaster && playlist.variants.isNotEmpty()) {
            // 同一分辨率可能有多个码率/音轨组合，只留码率最高的那条
            val variants = playlist.variants
                .groupBy { it.width to it.height }
                .mapNotNull { entry -> entry.value.maxByOrNull { it.bandwidth } }
                .sortedByDescending { it.height * 10000L + it.bandwidth / 1000 }
            runOnUiThread {
                items.remove(item.url)
                variants.forEach { variant ->
                    val vi = MediaItem(
                        url = variant.url,
                        kind = "hls",
                        contentType = "application/vnd.apple.mpegurl",
                        size = 0L,
                        pageUrl = item.pageUrl,
                        poster = item.poster,
                        durationMs = 0L,
                        width = variant.width,
                        height = variant.height,
                        played = item.played
                    )
                    items[vi.url] = vi
                }
                refreshFab()
                if (sheetOpen) renderRows()
            }
            variants.forEach { v ->
                probeQueue.execute { fillHlsDuration(item.copy(url = v.url), v.url) }
            }
        } else if (playlist.durationMs > 0) {
            runOnUiThread {
                val cur = items[item.url] ?: return@runOnUiThread
                val updated = cur.copy(durationMs = playlist.durationMs)
                items[item.url] = updated
                metaViews[item.url]?.text = updated.metaLine
                if (sheetOpen) renderRows()
            }
        }
    }

    private fun fillHlsDuration(template: MediaItem, url: String) {
        try {
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", UA_CHROME)
            if (template.pageUrl.startsWith("http")) {
                conn.setRequestProperty("Referer", template.pageUrl)
            }
            if (conn.responseCode !in 200..299) return
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val pl = M3u8.parse(body, url)
            if (pl.durationMs <= 0) return
            runOnUiThread {
                val cur = items[url] ?: return@runOnUiThread
                val updated = cur.copy(durationMs = pl.durationMs)
                items[url] = updated
                metaViews[url]?.text = updated.metaLine
            }
        } catch (e: Exception) {
        }
    }

    /**
     * 补全元信息：文件大小、时长、分辨率。
     * 大小靠 Range 请求；时长和分辨率交给 MediaMetadataRetriever 读视频头。
     * 串行执行，避免十几个条目同时抢带宽。
     */
    private fun probeMeta(item: MediaItem) {
        if (item.kind == "hls" && item.url.startsWith("http")) {
            probeQueue.execute { expandHls(item) }
            return
        }
        probeQueue.execute {
            var size = item.size
            var duration = item.durationMs
            var width = item.width
            var height = item.height

            try {
                val conn = java.net.URL(item.url).openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("Range", "bytes=0-1")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", UA_CHROME)
                conn.setRequestProperty("Accept", "*/*")
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                if (item.pageUrl.startsWith("http")) {
                    conn.setRequestProperty("Referer", item.pageUrl)
                    val origin = originOf(item.pageUrl)
                    if (origin.isNotEmpty()) conn.setRequestProperty("Origin", origin)
                }
                CookieManager.getInstance().getCookie(item.url)?.let {
                    conn.setRequestProperty("Cookie", it)
                }
                var len = conn.contentLengthLong
                val contentRange = conn.getHeaderField("Content-Range")
                if (contentRange != null && contentRange.contains("/")) {
                    val total = contentRange.substringAfterLast("/").trim().toLongOrNull()
                    if (total != null && total > 0) len = total
                }
                conn.disconnect()
                if (len > 1024) size = len
            } catch (e: Exception) {
            }

            if ((item.kind == "mp4" || item.kind == "audio") && item.url.startsWith("http")) {                var retriever: android.media.MediaMetadataRetriever? = null
                try {
                    val headers = HashMap<String, String>()
                    headers["User-Agent"] = UA_CHROME
                    if (item.pageUrl.startsWith("http")) headers["Referer"] = item.pageUrl
                    CookieManager.getInstance().getCookie(item.url)?.let { headers["Cookie"] = it }

                    retriever = android.media.MediaMetadataRetriever()
                    retriever.setDataSource(item.url, headers)
                    duration = retriever
                        .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: duration
                    width = retriever
                        .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: width
                    height = retriever
                        .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: height
                } catch (e: Exception) {
                } finally {
                    try {
                        retriever?.release()
                    } catch (e: Exception) {
                    }
                }
            }

            runOnUiThread {
                val cur = items[item.url] ?: return@runOnUiThread
                val updated = cur.copy(
                    size = if (size > cur.size) size else cur.size,
                    durationMs = if (duration > 0) duration else cur.durationMs,
                    width = if (width > 0) width else cur.width,
                    height = if (height > 0) height else cur.height
                )
                // 几百 KB 又读不出时长 → 基本是流分片，直接从列表里拿掉
                if (updated.durationMs <= 0 && updated.size in 1..300_000) {
                    items.remove(item.url)
                    metaViews.remove(item.url)
                    refreshFab()
                    if (sheetOpen) renderRows()
                    return@runOnUiThread
                }
                items[item.url] = updated
                metaViews[item.url]?.text = updated.metaLine
            }
        }
    }

    /** 页面加载完后取一次 og:image，给没有封面的条目兜底。 */
    private fun applyPagePoster(view: WebView?) {
        val js = "(function(){var s=document.querySelector('meta[property=\"og:image\"]')" +
            "||document.querySelector('meta[name=\"twitter:image\"]')" +
            "||document.querySelector('meta[itemprop=\"image\"]')" +
            "||document.querySelector('link[rel=\"image_src\"]');" +
            "if(!s)return '';return s.content||s.href||'';})()"
        view?.evaluateJavascript(js) { raw ->
            var u = raw?.trim() ?: ""
            if (u.length >= 2 && u.startsWith("\"") && u.endsWith("\"")) {
                u = u.substring(1, u.length - 1)
            }
            u = u.replace("\\/", "/")
            if (!u.startsWith("http")) return@evaluateJavascript
            pagePoster = u
            var changed = false
            items.keys.toList().forEach { key ->
                val v = items[key] ?: return@forEach
                if (v.poster.isNullOrBlank()) {
                    items[key] = v.copy(poster = u)
                    changed = true
                }
            }
            if (changed && sheetOpen) renderRows()
        }
    }

    private fun refreshFab() {
        if (items.isEmpty()) {
            fab.visibility = View.GONE
            if (sheetOpen) hideSheet()
            return
        }
        val playedCount = items.values.count { it.played }
        fab.text = if (playedCount > 0) playedCount.toString() else items.size.toString()
        fab.visibility = if (sheetOpen) View.GONE else View.VISIBLE
    }

    private fun showSheet() {
        if (items.isEmpty()) return
        if (dlOpen) {
            dlOpen = false
            dlSheet.visibility = View.GONE
        }
        if (histOpen) {
            histOpen = false
            histSheet.visibility = View.GONE
        }
        renderRows()
        sheetOpen = true
        fab.visibility = View.GONE
        sheet.visibility = View.VISIBLE
        sheet.translationY = dp(400).toFloat()
        sheet.animate().translationY(0f).setDuration(180).start()
    }

    private fun hideSheet() {
        if (!sheetOpen) return
        sheetOpen = false
        sheet.animate().translationY(sheet.height.toFloat()).setDuration(160)
            .withEndAction {
                sheet.visibility = View.GONE
                if (items.isNotEmpty()) fab.visibility = View.VISIBLE
                renderDownloads()
            }
            .start()
    }

    private fun renderRows() {
        listBox.removeAllViews()
        metaViews.clear()

        val played = items.values.filter { it.played }
        val others = items.values.filter { !it.played }
        if (showAll) {
            sheetTitle.text = "全部 " + items.size + " 个媒体"
        } else {
            sheetTitle.text = "已播放 " + played.size + " 个视频"
        }

        val visible = (if (showAll) played + others else played).sortedWith(
            compareByDescending<MediaItem> { it.played }
                .thenByDescending { it.height }
                .thenByDescending { it.size }
        )

        mediaScroll.layoutParams = (mediaScroll.layoutParams as LinearLayout.LayoutParams).apply {
            height = minOf(dp(300), dp(56) + visible.size * dp(70))
        }

        visible.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }

            val thumb = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(54))
                background = round(COLOR_SURFACE, 6)
                clipToOutline = true
            }

            if (item.poster.isNullOrBlank()) {
                thumb.scaleType = ImageView.ScaleType.CENTER
                thumb.setImageResource(android.R.drawable.ic_media_play)
            } else {
                // 先摆占位，加载成功再换成封面；失败就一直留着占位
                thumb.scaleType = ImageView.ScaleType.CENTER
                thumb.setImageResource(android.R.drawable.ic_media_play)
                ThumbLoader.load(item.poster, item.pageUrl, thumb)
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            info.addView(TextView(this).apply {
                text = item.downloadName
                textSize = 14f
                setTextColor(COLOR_TEXT)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })

            val meta = TextView(this).apply {
                text = item.metaLine
                textSize = 12f
                setTextColor(COLOR_SUB)
                setPadding(0, dp(3), 0, 0)
            }
            metaViews[item.url] = meta
            info.addView(meta)

            val action = TextView(this).apply {
                text = if (item.canDownloadDirectly) "下载" else "待支持"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(if (item.canDownloadDirectly) COLOR_ACCENT else COLOR_SUB)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { download(item) }
            }

            row.addView(thumb)
            row.addView(info)
            row.addView(action)
            listBox.addView(row)
        }

        if (!showAll && played.isEmpty() && others.isNotEmpty()) {
            listBox.addView(
                hintRow("点开视频开始播放，这里才会出现") {}
            )
            listBox.addView(
                hintRow("查看全部 " + others.size + " 个疑似媒体  ›") {
                    showAll = true
                    renderRows()
                }
            )
        } else if (!showAll && others.isNotEmpty()) {
            listBox.addView(
                hintRow("另有 " + others.size + " 个未播放的  ›") {
                    showAll = true
                    renderRows()
                }
            )
        } else if (showAll && played.isNotEmpty()) {
            listBox.addView(
                hintRow("只看播放过的  ›") {
                    showAll = false
                    renderRows()
                }
            )
        }
    }

    private fun hintRow(text: String, action: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(COLOR_SUB)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { action() }
        }

    private fun download(item: MediaItem) {
        if (!item.canDownloadDirectly) {
            Toast.makeText(this, "HLS / DASH 需要合并，下一步支持", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = item
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            // 不给通知权限也能后台下载，只是看不到进度通知，所以不阻断
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_NOTIFY)
        }
        enqueue(item)
    }

    private fun enqueue(item: MediaItem) {
        DownloadEngine.enqueue(this, item)
        hideSheet()
        renderDownloads()
        val n = DownloadEngine.activeCount()
        showSnack("正在下载 " + n + " 个任务 · " + item.downloadName + "   点击查看")
    }

    /** 底部提示条：4 秒后自动消失，点击进下载列表 */
    private fun showSnack(text: String) {
        if (!this::snack.isInitialized) return
        snackHide?.let { snack.removeCallbacks(it) }
        snackText.text = text
        snack.visibility = View.VISIBLE
        snack.animate().alpha(1f).setDuration(160).start()
        val hide = Runnable {
            snack.animate().alpha(0f).setDuration(200)
                .withEndAction { snack.visibility = View.GONE }
                .start()
        }
        snackHide = hide
        snack.postDelayed(hide, 4000)
    }

    private fun hideSnack() {
        snackHide?.let { snack.removeCallbacks(it) }
        snack.animate().alpha(0f).setDuration(140)
            .withEndAction { snack.visibility = View.GONE }
            .start()
    }

    private fun showDownloads() {
        sheetOpen = false
        histOpen = false
        histSheet.visibility = View.GONE
        dlOpen = true
        sheet.visibility = View.GONE
        fab.visibility = View.GONE
        renderDownloads()
        dlSheet.visibility = View.VISIBLE
        dlSheet.translationY = dp(420).toFloat()
        dlSheet.animate().translationY(0f).setDuration(180).start()
    }

    private fun hideDownloads() {
        if (!dlOpen) return
        dlOpen = false
        dlSheet.animate().translationY(dlSheet.height.toFloat()).setDuration(160)
            .withEndAction {
                dlSheet.visibility = View.GONE
                renderDownloads()
            }
            .start()
    }

    /** 刷新底部下载条与下载列表面板 */
    private fun renderDownloads() {
        val tasks = DownloadEngine.snapshot()
        val active = tasks.filter { it.isActive }

        if (active.isEmpty() || dlOpen) {
            strip.visibility = View.GONE
        } else {
            val running = active.firstOrNull { it.status == DownloadTask.Status.RUNNING } ?: active.first()
            strip.visibility = View.VISIBLE
            stripText.text = running.fileName
            stripPct.text = if (running.totalBytes > 0) running.progress.toString() + "%" else "…"
            stripBar.progress = running.progress
        }

        if (items.isNotEmpty() && !dlOpen) {
            fab.visibility = if (sheetOpen) View.GONE else View.VISIBLE
        } else {
            fab.visibility = View.GONE
        }

        val params = fab.layoutParams as FrameLayout.LayoutParams
        params.bottomMargin = if (strip.visibility == View.VISIBLE) dp(76) else dp(24)
        fab.layoutParams = params

        if (!dlOpen) return

        dlList.removeAllViews()
        dlTitle.text = if (tasks.isEmpty()) "下载任务" else "下载任务 " + tasks.size
        dlScroll.layoutParams = (dlScroll.layoutParams as LinearLayout.LayoutParams).apply {
            height = minOf(dp(320), dp(56) + tasks.size * dp(76))
        }
        if (tasks.isEmpty()) {
            dlList.addView(TextView(this).apply {
                text = "还没有下载任务"
                textSize = 13f
                setTextColor(COLOR_SUB)
                setPadding(dp(16), dp(20), dp(16), dp(24))
            })
            return
        }

        tasks.forEach { task ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            info.addView(TextView(this).apply {
                text = task.fileName
                textSize = 14f
                setTextColor(COLOR_TEXT)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })

            info.addView(TextView(this).apply {
                text = task.detailText
                textSize = 12f
                setTextColor(
                    when (task.status) {
                        DownloadTask.Status.FAILED -> 0xFFD93025.toInt()
                        DownloadTask.Status.DONE -> 0xFF188038.toInt()
                        else -> COLOR_SUB
                    }
                )
                setPadding(0, dp(3), 0, 0)
            })

            val action = TextView(this).apply {
                text = when (task.status) {
                    DownloadTask.Status.RUNNING, DownloadTask.Status.QUEUED -> "取消"
                    DownloadTask.Status.FAILED, DownloadTask.Status.CANCELED -> "重试"
                    else -> ""
                }
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(COLOR_ACCENT)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    when (task.status) {
                        DownloadTask.Status.RUNNING, DownloadTask.Status.QUEUED ->
                            DownloadEngine.cancel(task)
                        DownloadTask.Status.FAILED, DownloadTask.Status.CANCELED ->
                            DownloadEngine.retry(this@MainActivity, task)
                        else -> Unit
                    }
                    renderDownloads()
                }
            }

            top.addView(info)
            top.addView(action)
            row.addView(top)

            if (task.isActive) {
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = task.progress
                    progressTintList = ColorStateList.valueOf(COLOR_ACCENT)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(3)
                    ).apply { topMargin = dp(8) }
                }
                row.addView(bar)
            }

            dlList.addView(row)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE) {
            val item = pendingDownload
            pendingDownload = null
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED &&
                item != null
            ) {
                enqueue(item)
            } else {
                Toast.makeText(this, "没有存储权限，无法保存到相册", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showHistory() {
        sheetOpen = false
        dlOpen = false
        histOpen = true
        sheet.visibility = View.GONE
        dlSheet.visibility = View.GONE
        fab.visibility = View.GONE
        strip.visibility = View.GONE
        renderHistory()
        histSheet.visibility = View.VISIBLE
        histSheet.translationY = dp(460).toFloat()
        histSheet.animate().translationY(0f).setDuration(180).start()
    }

    private fun hideHistory() {
        if (!histOpen) return
        histOpen = false
        histSheet.animate().translationY(histSheet.height.toFloat()).setDuration(160)
            .withEndAction {
                histSheet.visibility = View.GONE
                renderDownloads()
            }
            .start()
    }

    private fun renderHistory() {
        histList.removeAllViews()
        val entries = HistoryStore.all(this)
        histTitle.text = if (entries.isEmpty()) "历史记录" else "历史记录 " + entries.size
        histScroll.layoutParams = (histScroll.layoutParams as LinearLayout.LayoutParams).apply {
            height = minOf(dp(380), dp(20) + entries.size * dp(56))
        }

        if (entries.isEmpty()) {
            histList.addView(TextView(this).apply {
                text = "还没有浏览记录"
                textSize = 13f
                setTextColor(COLOR_SUB)
                setPadding(dp(16), dp(20), dp(16), dp(24))
            })
            return
        }

        entries.forEach { entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener {
                    hideHistory()
                    urlEdit.setText(entry.url)
                    webView.loadUrl(entry.url)
                }
            }

            row.addView(TextView(this).apply {
                text = entry.title
                textSize = 14f
                setTextColor(COLOR_TEXT)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })

            row.addView(TextView(this).apply {
                text = entry.url + "  ·  " + timeText(entry.at)
                textSize = 11f
                setTextColor(COLOR_SUB)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding(0, dp(3), 0, 0)
            })

            histList.addView(row)
        }

        histList.addView(TextView(this).apply {
            text = "清空历史记录"
            textSize = 13f
            setTextColor(0xFFD93025.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(8))
            setOnClickListener {
                HistoryStore.clear(this@MainActivity)
                renderHistory()
            }
        })
    }

    private fun timeText(at: Long): String {
        val diff = System.currentTimeMillis() - at
        if (diff < 60_000L) return "刚刚"
        if (diff < 3_600_000L) return (diff / 60_000L).toString() + " 分钟前"
        val today = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = at }
        val sameDay = cal.get(java.util.Calendar.DAY_OF_YEAR) == today
        val fmt = java.text.SimpleDateFormat(
            if (sameDay) "'今天' HH:mm" else "MM-dd HH:mm",
            java.util.Locale.getDefault()
        )
        return fmt.format(java.util.Date(at))
    }

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add("下载任务 (" + DownloadEngine.snapshot().size + ")")
        popup.menu.add("历史记录 (" + HistoryStore.all(this).size + ")")
        popup.menu.add("刷新")
        popup.menu.add("复制当前链接")
        popup.menu.add("清空媒体列表")
        popup.menu.add("内置测试页")
        popup.menu.add("电池优化白名单")
        popup.menu.add("关于 · v" + versionName())
        popup.setOnMenuItemClickListener { menuItem ->
            val title = menuItem.title.toString()
            when {
                title.startsWith("历史记录") -> showHistory()
                title.startsWith("下载任务") -> showDownloads()
                title.startsWith("关于") -> Toast.makeText(
                    this,
                    "视频下载器 v" + versionName() + "  ·  内核 Chromium",
                    Toast.LENGTH_SHORT
                ).show()

                title == "电池优化白名单" -> requestBatteryWhitelist()
                title == "刷新" -> webView.reload()
                title == "内置测试页" -> webView.loadUrl("file:///android_asset/selftest.html")
                title == "复制当前链接" -> {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("url", webView.url ?: ""))
                    Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
                }
                title == "清空媒体列表" -> {
                    items.clear()
                    refreshFab()
                    Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        popup.show()
    }

    /** 申请加入电池优化白名单，避免后台下载被系统冻结 */
    private fun requestBatteryWhitelist() {
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(this, "当前系统无需设置", Toast.LENGTH_SHORT).show()
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "已在白名单中，后台不会被限制", Toast.LENGTH_SHORT).show()
            return
        }
        val direct = android.content.Intent(
            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:" + packageName)
        )
        try {
            startActivity(direct)
        } catch (e: Exception) {
            try {
                startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                    )
                )
            } catch (e2: Exception) {
                Toast.makeText(this, "系统不支持该设置项", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    /**
     * 判断两条媒体系不是同一个视频。
     * 同页多源的典型形态：同一片名挂在不同 CDN 主机上，或片名只差清晰度后缀
     * （xxx-720.mp4 / xxx-1080.mp4）。所以先比"片名签名"，再看时长+同域。
     */
    private fun isSameVideo(a: MediaItem, b: MediaItem): Boolean {
        val sa = signature(a.url)
        val sb = signature(b.url)
        if (sa.isNotEmpty() && sa == sb) return true

        val bothTimed = a.durationMs > 0 && b.durationMs > 0 &&
            kotlin.math.abs(a.durationMs - b.durationMs) <= 1500
        if (!bothTimed) return false

        // 时长相同但片名不同：只有同域才敢认为是同一路的不同码率
        return hostOf(a.url) == hostOf(b.url)
    }

    /** 从 URL 里提取"片名签名"：去掉清晰度、扩展名、CDN 主机差异 */
    private fun signature(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        var name = path.substringAfterLast('/')
        if (name.isEmpty()) return ""
        name = name.substringBeforeLast('.', name)
        name = Regex("(^|[-_.])(\\d{3,4}p|hd|sd|fhd|uhd|4k|2k|hires|high|low|mid)([-_.]|$)")
            .replace(name, "_")
        name = Regex("[-_.]{2,}").replace(name, "_").trim('-', '_', '.')
        if (name.length < 5) return ""
        if (name in setOf("video", "index", "play", "media", "master", "stream", "download", "file")) {
            return ""
        }
        return name
    }

    private fun hostOf(url: String): String = try {        android.net.Uri.parse(url).host ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun originOf(url: String): String = try {
        val u = android.net.Uri.parse(url)
        val scheme = u.scheme ?: "https"
        val host = u.host ?: return ""
        if (u.port > 0) scheme + "://" + host + ":" + u.port else scheme + "://" + host
    } catch (e: Exception) {
        ""
    }

    /**
     * 判断是不是流媒体分片。
     * HLS/DASH 的分片常被命名成 seg-1.mp4 / chunk_003.mp4 / 00012.mp4，
     * 它们体积只有几百 KB、没有时长，当成视频列出来就是一堆垃圾。
     */
    private fun looksLikeSegment(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.contains(".m4s")) return true
        if (lower.contains("bytestart=") || lower.contains("byteend=") || lower.contains("range=")) return true
        val name = lower.substringBefore('?').substringAfterLast('/')
        if (name.isEmpty()) return false
        if (Regex("^\\d{1,9}\\.(mp4|m4s|aac|ts)$").containsMatchIn(name)) return true
        if (Regex("(seg|segment|chunk|frag|fragment|part|init|header|slice|piece)[-_.]?\\d*\\.").containsMatchIn(name)) return true
        return false
    }

    private fun quickKind(url: String): String? {        val u = url.lowercase()
        if (u.contains(".m3u8")) return "hls"
        if (u.contains(".mpd")) return "dash"
        if (u.contains(".mp4") || u.contains(".m4v")) return "mp4"
        if (u.contains(".m4a") || u.contains(".mp3")) return "audio"
        return null
    }

    private fun loadInput() {
        var input = urlEdit.text.toString().trim()
        if (input.isEmpty()) input = "https://www.bing.com"
        if (!input.startsWith("http://") && !input.startsWith("https://")) {
            input = "https://$input"
        }
        urlEdit.setText(input)
        webView.loadUrl(input)
        urlEdit.clearFocus()
    }

    private fun goBack() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            finish()
        }
    }

    private fun updateBackState() {
        backBtn.alpha = if (webView.canGoBack()) 1f else 0.35f
    }

    override fun onBackPressed() {
        if (histOpen) {
            hideHistory()
            return
        }
        if (dlOpen) {
            hideDownloads()
            return
        }
        if (sheetOpen) {
            hideSheet()
            return
        }
        if (this::webView.isInitialized && webView.canGoBack()) {
            pendingScroll = scrollMap[currentUrl]
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        // 回到前台时同步一次下载状态与进度条
        if (this::strip.isInitialized) renderDownloads()
    }

    override fun onDestroy() {
        DownloadEngine.setListener(null)
        if (this::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun round(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun oval(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    private fun roundTop(color: Int, radiusDp: Int): GradientDrawable {
        val r = dp(radiusDp).toFloat()
        return GradientDrawable().apply {
            setColor(color)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_STORAGE = 1001
        private const val REQ_NOTIFY = 1002

        private const val UA_CHROME =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        private val COLOR_BG = 0xFFFFFFFF.toInt()
        private val COLOR_SURFACE = 0xFFF1F3F4.toInt()
        private val COLOR_TEXT = 0xFF202124.toInt()
        private val COLOR_SUB = 0xFF5F6368.toInt()
        private val COLOR_ICON = 0xFF5F6368.toInt()
        private val COLOR_DIVIDER = 0xFFE8EAED.toInt()
        private val COLOR_ACCENT = 0xFF1A73E8.toInt()
    }
}
