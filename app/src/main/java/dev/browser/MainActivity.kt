package dev.browser

import android.app.*
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*

object Core {
    init { System.loadLibrary("browsercore") }
    @JvmStatic external fun resolve(input: String): String
    @JvmStatic external fun isVideo(url: String): Boolean
    @JvmStatic external fun isBlocked(url: String, page: String, allow: String, trackers: Boolean): Boolean
    @JvmStatic external fun record(path: String, url: String, title: String)
    @JvmStatic external fun remove(path: String, url: String)
}

private const val UI = "file:///android_asset/ui.html"
private const val HOME = "$UI#home"

class MainActivity : Activity() {
    private val bookmarks get() = java.io.File(filesDir, "bookmarks.tsv")
    private val history get() = java.io.File(filesDir, "history.tsv")
    private val tabs = mutableListOf<WebView>()
    private var current = 0
    private lateinit var pages: FrameLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var tabButton: Button
    private lateinit var overview: LinearLayout
    private lateinit var screen: FrameLayout
    private var settingsView: WebView? = null
    @Volatile private var adblock = true
    @Volatile private var trackers = true
    @Volatile private var allow = ""
    private var sniff = true
    private var theme = "system"

    private fun loadSettings() {
        val j = org.json.JSONObject(getPreferences(MODE_PRIVATE).getString("set", "{}")!!)
        adblock = j.optBoolean("ad", true)
        trackers = j.optBoolean("track", true)
        allow = j.optString("allow", "")
        sniff = j.optBoolean("sniff", true)
        theme = j.optString("theme", "system")
    }
    private lateinit var cards: LinearLayout
    private lateinit var backButton: Button
    private lateinit var forwardButton: Button
    private lateinit var countLabel: TextView
    private val thumbs = mutableMapOf<WebView, Bitmap>()
    private lateinit var videoPopup: TextView
    private val videos = mutableMapOf<WebView, LinkedHashSet<String>>()
    private var surface = 0
    private var field = 0
    private var ink = 0
    private var accent = 0
    private val web get() = tabs[current]

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        loadSettings()
        val dark = theme == "dark" || theme == "system" && resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        surface = if (dark) 0xFF1C1C1E.toInt() else 0xFFE9E9EB.toInt()
        field = if (dark) 0xFF3A3A3C.toInt() else 0xFFFFFFFF.toInt()
        ink = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        accent = if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()

        pages = FrameLayout(this)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.progressTintList = android.content.res.ColorStateList.valueOf(accent)
        address = EditText(this).apply {
            hint = "Cari atau ketik alamat"
            setSingleLine()
            setSelectAllOnFocus(true)
            setTextColor(ink)
            textSize = 16f
            gravity = Gravity.CENTER
            background = null
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
            setOnFocusChangeListener { _, focused ->
                setText(if (focused) web.url?.takeUnless { it.startsWith("file:") } ?: "" else host(web.url))
                if (focused) post { selectAll() }
            }
            setOnEditorActionListener { _, _, _ ->
                web.loadUrl(Core.resolve(text.toString()))
                getSystemService(InputMethodManager::class.java)
                    .hideSoftInputFromWindow(windowToken, 0)
                clearFocus()
                true
            }
        }
        val pill = LinearLayout(this).apply {
            background = rounded(field, 14)
            elevation = dp(2).toFloat()
            addView(address, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(button("↻") { web.reload() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        backButton = button("‹") { if (web.canGoBack()) web.goBack() }
        forwardButton = button("›") { if (web.canGoForward()) web.goForward() }
        tabButton = button("❐") { showTabs() }
        val toolbar = row(backButton, forwardButton, button("⇪") { share() }, button("☰") { showMenu() }, tabButton)
        videoPopup = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            background = rounded(accent, 24)
            elevation = dp(6).toFloat()
            gravity = Gravity.CENTER
            setPadding(dp(20), 0, dp(20), 0)
            visibility = View.GONE
            setOnClickListener { showVideos() }
        }
        val stage = FrameLayout(this).apply {
            addView(pages)
            addView(videoPopup, FrameLayout.LayoutParams(-2, dp(48), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(16), dp(16))
            })
        }
        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
            addView(pill, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), 0) })
            addView(toolbar)
        }
        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        overview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                if (dark) intArrayOf(0xFF1B1B22.toInt(), 0xFF241C26.toInt(), 0xFF1C1B2C.toInt(), 0xFF16202E.toInt())
                else intArrayOf(0xFFE4DCE8.toInt(), 0xFFFBE3E6.toInt(), 0xFFE3DDF6.toInt(), 0xFFDDEBFF.toInt())
            )
            visibility = View.GONE
            isClickable = true
            addView(ScrollView(context).apply { addView(cards) }, LinearLayout.LayoutParams(-1, 0, 1f))
            countLabel = TextView(context).apply {
                gravity = Gravity.CENTER
                setTextColor(ink)
                textSize = 15f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = rounded(field, 14)
                elevation = dp(3).toFloat()
            }
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(surface)
                addView(button("＋") {
                    if (tabs.size < 10) { newTab(); overview.visibility = View.GONE }
                    else toast("Maksimal 10 tab")
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
                addView(countLabel, LinearLayout.LayoutParams(0, dp(40), 2f))
                addView(button("Selesai") { overview.visibility = View.GONE }, LinearLayout.LayoutParams(0, dp(48), 1f))
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(surface)
            addView(main)
            addView(overview)
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                insets
            }
        }
        screen = root
        setContentView(root)
        val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (dark) 0 else bars, bars)
        val prefs = getPreferences(MODE_PRIVATE)
        val saved = prefs.getString("tabs", "")!!.lines().filter { it.isNotBlank() }
        val active = prefs.getInt("active", 0)
        if (saved.isEmpty()) newTab() else {
            saved.forEach { newTab(it) }
            select(active.coerceIn(0, tabs.lastIndex))
        }
    }

    private fun newTab(url: String = HOME) {
        val view = WebView(this)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.builtInZoomControls = true
        view.settings.displayZoomControls = false
        val pageHost = java.util.concurrent.atomic.AtomicReference("")
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) {
                videos.remove(v)
                if (v === web) showPopup()
                showUrl(v, url)
            }
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (request.isForMainFrame) pageHost.set(request.url.host.orEmpty())
                else if (adblock && Core.isBlocked(url, pageHost.get(), allow, trackers))
                    return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                if (!request.isForMainFrame && URLUtil.isNetworkUrl(url) && Core.isVideo(url)) v.post {
                    if (v in tabs) {
                        val found = videos.getOrPut(v) { LinkedHashSet() }
                        if (found.size < 20) found.add(url)
                        if (v === web) showPopup()
                    }
                }
                return null
            }
            override fun onPageFinished(v: WebView, url: String) {
                if (URLUtil.isNetworkUrl(url)) Core.record(history.path, url, v.title ?: url)
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                restore(v)
                return true
            }
            override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) =
                showUrl(v, url)
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) {
                if (v === web) showProgress(p)
            }
        }
        view.setDownloadListener { url, agent, disposition, mime, _ -> download(url, agent, disposition, mime) }
        tabs.add(view)
        pages.addView(view)
        select(tabs.lastIndex)
        view.loadUrl(url)
    }

    // Ganti tab yang prosesnya dimatikan sistem agar aplikasi tidak ikut tertutup.
    private fun restore(dead: WebView) {
        val i = tabs.indexOf(dead)
        if (i < 0) return
        val url = dead.url ?: HOME
        val keep = current
        tabs.removeAt(i)
        videos.remove(dead)
        pages.removeView(dead)
        dead.destroy()
        newTab(url)
        tabs.add(i, tabs.removeAt(tabs.lastIndex))
        select(keep)
    }

    private fun showUrl(v: WebView, url: String) {
        if (v === web) updateNav()
        if (v === web && !address.hasFocus()) address.setText(host(url))
    }

    private fun showProgress(p: Int) {
        progress.progress = p
        progress.visibility = if (p < 100) View.VISIBLE else View.INVISIBLE
    }

    private fun select(index: Int) {
        tabs.getOrNull(current)?.let { if (it.visibility == View.VISIBLE) capture(it) }
        current = index
        tabs.forEachIndexed { i, v ->
            v.visibility = if (i == index) View.VISIBLE else View.GONE
            if (i == index) v.onResume() else v.onPause()
        }
        address.clearFocus()
        address.setText(host(web.url))
        showPopup()
        showProgress(web.progress)
        tabButton.text = "❐ ${tabs.size}"
        updateNav()
    }

    private fun rounded(color: Int, radius: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun button(label: String, action: () -> Unit) =
        Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = label
            textSize = 20f
            isAllCaps = false
            setTextColor(accent)
            setOnClickListener { action() }
        }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, dp(48), 1f)) }
    }

    private fun host(url: String?) = url?.takeUnless { it.startsWith("file:") }?.let { Uri.parse(it).host?.removePrefix("www.") ?: it } ?: ""

    private fun openSettings() {
        if (settingsView != null) return
        val view = WebView(this)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                if (request.url.toString() == "app://close") closeSettings()
                return true
            }
        }
        screen.addView(view)
        view.loadUrl("$UI#settings")
        settingsView = view
    }

    private fun closeSettings() {
        val view = settingsView ?: return
        settingsView = null
        view.evaluateJavascript("localStorage.getItem('set')") { raw ->
            val json = org.json.JSONTokener(raw).nextValue() as? String
            screen.removeView(view)
            view.post { view.destroy() }
            val old = theme
            if (json != null) {
                getPreferences(MODE_PRIVATE).edit().putString("set", json).apply()
                loadSettings()
            }
            if (old != theme) recreate() else {
                tabs.filter { it.url == HOME }.forEach { it.reload() }
                showPopup()
            }
        }
    }

    private fun share() {
        val url = web.url ?: return
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, url)
        startActivity(android.content.Intent.createChooser(send, "Bagikan"))
    }

    private fun capture(v: WebView) {
        if (v.width == 0 || v.height == 0) return
        try {
            val h = minOf(v.height, (v.width * 1.45f).toInt())
            val bmp = Bitmap.createBitmap(v.width / 2, h / 2, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            canvas.scale(0.5f, 0.5f)
            v.draw(canvas)
            thumbs[v] = bmp
        } catch (e: Throwable) { }
    }

    private fun updateNav() {
        backButton.alpha = if (web.canGoBack()) 1f else 0.3f
        forwardButton.alpha = if (web.canGoForward()) 1f else 0.3f
    }

    private fun showTabs() {
        capture(web)
        countLabel.text = "${tabs.size} Tab"
        cards.removeAllViews()
        cards.setPadding(dp(12), dp(40), dp(12), dp(12))
        tabs.indices.chunked(2).forEach { pair ->
            val line = LinearLayout(this)
            pair.forEach { i ->
                val frame = FrameLayout(this).apply {
                    background = rounded(field, 16)
                    clipToOutline = true
                    thumbs[tabs[i]]?.let {
                        addView(ImageView(context).apply {
                            setImageBitmap(it)
                            scaleType = ImageView.ScaleType.CENTER_CROP
                        })
                    }
                    addView(TextView(context).apply {
                        text = "✕"
                        gravity = Gravity.CENTER
                        setTextColor(0xFFFFFFFF.toInt())
                        background = rounded(0x99888888.toInt(), 14)
                        setOnClickListener { current = i; closeTab(); showTabs() }
                    }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) })
                    setOnClickListener { select(i); overview.visibility = View.GONE }
                }
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(frame, LinearLayout.LayoutParams(-1, dp(240)))
                    addView(TextView(context).apply {
                        text = tabs[i].title?.ifBlank { null } ?: host(tabs[i].url).ifBlank { "Halaman Awal" }
                        setTextColor(ink)
                        textSize = 13f
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        maxLines = 1
                        setPadding(0, dp(8), 0, dp(8))
                    })
                }
                line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            }
            if (pair.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
            cards.addView(line)
        }
        overview.visibility = View.VISIBLE
    }

    private fun closeTab() {
        val old = tabs.removeAt(current)
        videos.remove(old)
        thumbs.remove(old)
        pages.removeView(old)
        old.destroy()
        if (tabs.isEmpty()) newTab() else select(minOf(current, tabs.lastIndex))
    }

    private fun showPopup() {
        val count = if (sniff) videos[web]?.size ?: 0 else 0
        videoPopup.text = "⬇ Media ($count)"
        videoPopup.visibility = if (count > 0) View.VISIBLE else View.GONE
    }

    private fun showVideos() {
        val page = web
        val list = videos[page]?.toList() ?: return
        val names = list.map { Uri.parse(it).lastPathSegment ?: it }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Media di halaman ini")
            .setItems(names) { _, i ->
                val url = list[i]
                val path = Uri.parse(url).path.orEmpty().lowercase()
                if (path.endsWith(".m3u8") || path.endsWith(".mpd")) {
                    getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("video", url))
                    toast("Video streaming: link disalin")
                } else {
                    download(url, page.settings.userAgentString, null, null, page.url)
                }
            }.show()
    }

    override fun onStop() {
        super.onStop()
        getPreferences(MODE_PRIVATE).edit()
            .putString("tabs", tabs.joinToString("\n") { it.url ?: HOME })
            .putInt("active", current)
            .apply()
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun showMenu() {
        val items = arrayOf("Simpan bookmark", "Bookmark", "Riwayat", "Hapus semua riwayat", "Pengaturan")
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> web.url?.let {
                    Core.record(bookmarks.path, it, web.title ?: it)
                    toast("Bookmark disimpan")
                }
                1 -> showList("Bookmark", bookmarks)
                2 -> showList("Riwayat", history)
                4 -> openSettings()
                3 -> AlertDialog.Builder(this)
                    .setMessage("Hapus semua riwayat?")
                    .setPositiveButton("Hapus") { _, _ -> history.delete(); toast("Riwayat dihapus") }
                    .setNegativeButton("Batal", null)
                    .show()
            }
        }.show()
    }

    private fun showList(title: String, file: java.io.File) {
        val rows = if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList()
        if (rows.isEmpty()) {
            toast("$title masih kosong")
            return
        }
        val names = rows.map { it.substringAfter('\t').ifBlank { it.substringBefore('\t') } }
        val dialog = AlertDialog.Builder(this)
            .setTitle("$title (tahan untuk hapus)")
            .setItems(names.toTypedArray()) { _, i -> web.loadUrl(rows[i].substringBefore('\t')) }
            .show()
        dialog.listView.setOnItemLongClickListener { _, _, i, _ ->
            Core.remove(file.path, rows[i].substringBefore('\t'))
            dialog.dismiss()
            showList(title, file)
            true
        }
    }

    private fun download(url: String, agent: String, disposition: String?, mime: String?, referer: String? = null) {
        if (!URLUtil.isNetworkUrl(url)) {
            Toast.makeText(this, "Jenis unduhan ini belum didukung", Toast.LENGTH_SHORT).show()
            return
        }
        val name = URLUtil.guessFileName(url, disposition, mime)
        val request = DownloadManager.Request(Uri.parse(url))
            .addRequestHeader("User-Agent", agent)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        referer?.let { request.addRequestHeader("Referer", it) }
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
        getSystemService(DownloadManager::class.java).enqueue(request)
        Toast.makeText(this, "Mengunduh $name", Toast.LENGTH_SHORT).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (settingsView != null) closeSettings()
        else if (overview.visibility == View.VISIBLE) overview.visibility = View.GONE
        else if (web.canGoBack()) web.goBack()
        else if (tabs.size > 1) closeTab()
        else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
