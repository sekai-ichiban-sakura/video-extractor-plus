package com.sekai.videosaver

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.LinkedHashMap

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var status: TextView
    private lateinit var panel: LinearLayout
    private lateinit var panelTitle: TextView
    private lateinit var listBox: LinearLayout

    private val items = LinkedHashMap<String, MediaItem>()
    private var pendingDownload: MediaItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }

        urlBar = EditText(this).apply {
            hint = "输入网址"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val go = Button(this).apply {
            text = "打开"
            setOnClickListener { loadInput() }
        }

        bar.addView(urlBar)
        bar.addView(go)

        status = TextView(this).apply {
            text = "就绪"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(dp(12), 0, dp(12), dp(4))
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            addJavascriptInterface(Bridge(), "VS")
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(
                    view: WebView?,
                    url: String?,
                    favicon: android.graphics.Bitmap?
                ) {
                    super.onPageStarted(view, url, favicon)
                    items.clear()
                    renderPanel()
                    view?.evaluateJavascript(SnifferScript.JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    status.text = "已加载：" + (view?.title ?: url)
                    urlBar.setText(url ?: "")
                    view?.evaluateJavascript(SnifferScript.JS, null)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val u = request?.url?.toString() ?: return false
                    if (!u.startsWith("http://") && !u.startsWith("https://")) {
                        // 站点想跳自己的 App（bilibili://、snssdk1128:// 等），拦掉，
                        // 否则当前页面会被抢走，停在半截。
                        return true
                    }
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val url = request?.url?.toString()
                    if (url != null) {
                        val kind = quickKind(url)
                        if (kind != null) {
                            runOnUiThread {
                                addItem(MediaItem(url, kind, "", 0L, url))
                            }
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress < 100) status.text = "加载中 $newProgress%"
                }
            }
        }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#F2F2F2"))
        }

        panelTitle = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.BLACK)
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(8))
        }

        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(200))
            addView(listBox)
        }

        panel.addView(panelTitle)
        panel.addView(listScroll)

        root.addView(bar)
        root.addView(status)
        root.addView(webView)
        root.addView(panel)
        setContentView(root)

        val incoming = intent?.dataString
        if (incoming != null && incoming.startsWith("http")) {
            urlBar.setText(incoming)
            webView.loadUrl(incoming)
        } else {
            loadInput()
        }
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = intent?.dataString
        if (incoming != null && incoming.startsWith("http")) {
            urlBar.setText(incoming)
            webView.loadUrl(incoming)
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onMedia(json: String) {
            val item = MediaItem.fromJson(json, webView.url ?: "") ?: return
            runOnUiThread { addItem(item) }
        }
    }

    private fun addItem(item: MediaItem) {
        if (items.containsKey(item.url)) return
        if (items.size >= 30) return
        items[item.url] = item
        renderPanel()
    }

    private fun renderPanel() {
        listBox.removeAllViews()
        if (items.isEmpty()) {
            panel.visibility = View.GONE
            return
        }
        panel.visibility = View.VISIBLE
        panelTitle.text = "发现 " + items.size + " 个媒体"

        items.values.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(6))
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            info.addView(TextView(this).apply {
                text = item.label + " · " + item.sizeText
                textSize = 13f
                setTextColor(Color.BLACK)
            })

            info.addView(TextView(this).apply {
                text = item.downloadName
                textSize = 11f
                setTextColor(Color.GRAY)
                maxLines = 1
            })

            val action = Button(this).apply {
                text = if (item.canDownloadDirectly) "下载" else "待支持"
                textSize = 12f
                isEnabled = item.canDownloadDirectly
                setOnClickListener { download(item) }
            }

            row.addView(info)
            row.addView(action)
            listBox.addView(row)
        }
    }

    private fun download(item: MediaItem) {
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = item
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        enqueue(item)
    }

    private fun enqueue(item: MediaItem) {
        try {
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val request = DownloadManager.Request(Uri.parse(item.url)).apply {
                setTitle(item.downloadName)
                setDescription("来自 " + (Uri.parse(item.pageUrl).host ?: "网页"))
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setMimeType(if (item.kind == "audio") "audio/mpeg" else "video/mp4")
                setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, item.downloadName)
                addRequestHeader("User-Agent", webView.settings.userAgentString)
                if (item.pageUrl.startsWith("http")) {
                    addRequestHeader("Referer", item.pageUrl)
                }
                CookieManager.getInstance().getCookie(item.url)?.let {
                    addRequestHeader("Cookie", it)
                }
            }
            dm.enqueue(request)
            Toast.makeText(this, "开始下载：" + item.downloadName, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "下载失败：" + e.message, Toast.LENGTH_LONG).show()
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

    private fun quickKind(url: String): String? {
        val u = url.lowercase()
        if (u.contains(".m3u8")) return "hls"
        if (u.contains(".mpd")) return "dash"
        if (u.contains(".mp4") || u.contains(".m4v")) return "mp4"
        if (u.contains(".m4a") || u.contains(".mp3")) return "audio"
        return null
    }

    private fun loadInput() {
        var input = urlBar.text.toString().trim()
        if (input.isEmpty()) input = "https://www.bing.com"
        if (!input.startsWith("http://") && !input.startsWith("https://")) {
            input = "https://$input"
        }
        urlBar.setText(input)
        webView.loadUrl(input)
    }

    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        if (this::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val REQ_STORAGE = 1001
    }
}
