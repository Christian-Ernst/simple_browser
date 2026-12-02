package no.ernst.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    inner class Tab(val webView: WebView) {
        /** 0 = WebView default, 1 = desktop UA, 2 = forced mobile UA (adds "Mobile", which tablets omit). */
        var uaMode = 0
        val blocked = AtomicInteger(0)
        /** Recent JS errors/warnings, blocked requests and blocked pop-ups, for "Page log". */
        val log = java.util.concurrent.ConcurrentLinkedDeque<String>()
        fun addLog(line: String) {
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
            log.addLast("$ts  $line"); while (log.size > 300) log.pollFirst()
        }
        val title: String get() = webView.title?.takeIf { it.isNotBlank() } ?: displayUrl(webView.url) .ifEmpty { "Start page" }
    }

    private val tabs = mutableListOf<Tab>()
    private var current = -1
    private val tab: Tab get() = tabs[current]

    private lateinit var store: Store
    private lateinit var adBlocker: AdBlocker
    private lateinit var container: FrameLayout
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var tabCount: TextView
    private lateinit var btnStar: ImageButton
    private lateinit var urlIcon: android.widget.ImageView
    private var tabStrip: LinearLayout? = null
    private var tabScroll: android.widget.HorizontalScrollView? = null
    private var wide: Boolean? = null
    private lateinit var findBar: LinearLayout
    private lateinit var findText: EditText
    private lateinit var findCount: TextView

    private var mobileUserAgent = ""
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        adBlocker = AdBlocker(this)
        bindViews()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    findBar.visibility == View.VISIBLE -> closeFind()
                    tab.webView.canGoBack() -> tab.webView.goBack()
                    tabs.size > 1 -> closeTab(current)
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })

        val (urls, cur) = store.session()
        if (urls.isNotEmpty()) {
            urls.forEach { newTab(it, switch = false) }
            switchTo(cur.coerceIn(0, tabs.size - 1))
        } else {
            newTab(START_URL)
        }
        intent?.data?.toString()?.let { newTab(it) }
    }

    /** Picks the narrow (phone/split-screen) or wide (tablet) layout and wires it up. Called again on resize. */
    private fun bindViews() {
        val w = resources.configuration.screenWidthDp >= 600
        if (wide == w) return
        wide = w
        tabOrNull()?.webView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        setContentView(if (w) R.layout.activity_main_wide else R.layout.activity_main)

        container = findViewById(R.id.webContainer)
        urlBar = findViewById(R.id.urlBar)
        urlIcon = findViewById(R.id.urlIcon)
        progress = findViewById(R.id.progress)
        tabCount = findViewById(R.id.tabCount)
        btnStar = findViewById(R.id.btnStar)
        findBar = findViewById(R.id.findBar)
        findText = findViewById(R.id.findText)
        findCount = findViewById(R.id.findCount)
        tabStrip = findViewById(R.id.tabStrip)
        tabScroll = findViewById(R.id.tabScroll)

        urlBar.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) { load(urlBar.text.toString()); true } else false
        }
        urlBar.setOnFocusChangeListener { _, focused ->
            if (tabOrNull() == null) return@setOnFocusChangeListener
            if (focused) { urlBar.setText(displayUrl(tab.webView.url)); urlBar.selectAll() } else updateUrlBar()
        }
        findViewById<View>(R.id.btnBack).setOnClickListener { if (tab.webView.canGoBack()) tab.webView.goBack() }
        findViewById<View>(R.id.btnForward).setOnClickListener { if (tab.webView.canGoForward()) tab.webView.goForward() }
        findViewById<View>(R.id.btnReload).setOnClickListener { tab.webView.reload() }
        findViewById<View>(R.id.btnHome).setOnClickListener { tab.webView.loadUrl(START_URL) }
        findViewById<View>(R.id.btnImages).setOnClickListener { grabImages() }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMenu(it) }
        findViewById<View>(R.id.btnTabs).setOnClickListener { showTabs() }
        findViewById<View?>(R.id.btnNewTab)?.setOnClickListener { newTab(START_URL); focusUrlBar() }
        btnStar.setOnClickListener { toggleBookmark() }
        setupFindBar()

        if (tabOrNull() != null) switchTo(current)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        bindViews() // swaps layout when crossing 600dp (rotation, split screen, pop-up window); tabs survive
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.toString()?.let { newTab(it) }
    }

    override fun onPause() {
        super.onPause()
        store.saveSession(tabs.map { it.webView.url ?: START_URL }, current)
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        tabs.forEach { it.webView.destroy() }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ tabs

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): Tab {
        val wv = WebView(this)
        val t = Tab(wv)
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportMultipleWindows(true)
            // Must be true or window.open() silently returns null and onCreateWindow never fires,
            // which breaks every button that opens a window via JS. Pop-ups without a user tap
            // are still refused in onCreateWindow below.
            javaScriptCanOpenWindowsAutomatically = true
        }
        if (mobileUserAgent.isEmpty()) mobileUserAgent = wv.settings.userAgentString
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, true) // dark pages when system is dark
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        // Diagnostics: bridge + script that runs before the page's own scripts (see DiagJs.kt)
        wv.addJavascriptInterface(DiagBridge(t), "SBDiag")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, DIAG_JS, setOf("*"))
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host == START_HOST) {
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(startPageHtml().toByteArray()))
                }
                localLibrary(url.toString())?.let { asset ->
                    t.addLog("LOCAL  served bundled $asset for ${url}")
                    return WebResourceResponse("application/javascript", "utf-8", 200, "OK",
                        mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=86400"),
                        assets.open("lib/$asset"))
                }
                if (store.adBlock && !request.isForMainFrame && adBlocker.isBlocked(url.host)) {
                    t.blocked.incrementAndGet()
                    t.addLog("BLOCKED  ${url.host}  ${url.toString().take(200)}")
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme in listOf("http", "https", "about", "data", "blob", "javascript")) return false
                try {
                    val intent = if (scheme == "intent") Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                    else Intent(Intent.ACTION_VIEW, uri)
                    startActivity(intent)
                } catch (e: Exception) {
                    toast("No app can open this link")
                }
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                t.addLog("NET-ERR  ${error.description} (${error.errorCode})  ${request.url.toString().take(200)}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                t.addLog("HTTP ${response.statusCode}  ${request.url.toString().take(200)}")
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                t.blocked.set(0)
                t.log.clear()
                if (t === tabOrNull()) { updateUrlBar(); progress.visibility = View.VISIBLE }
                renderTabStrip()
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(DIAG_JS, null) // fallback when document-start injection isn't supported; no-op otherwise
                if (t === tabOrNull()) { updateUrlBar(); progress.visibility = View.INVISIBLE }
                updateTabsButton()
                if (!url.startsWith(START_URL)) store.addHistory(Entry(view.title ?: url, url))
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (t !== tabOrNull()) return
                progress.progress = newProgress
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.INVISIBLE
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (t === tabOrNull()) updateUrlBar()
                renderTabStrip()
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) {
                    t.addLog("POPUP BLOCKED (no tap)")
                    toast("Pop-up blocked")
                    return false
                }
                val nt = newTab(null)
                (resultMsg.obj as WebView.WebViewTransport).webView = nt.webView
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                val i = tabs.indexOfFirst { it.webView === window }
                if (i >= 0) closeTab(i)
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customViewCallback = callback
                (window.decorView as FrameLayout).addView(view, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }

            override fun onHideCustomView() = exitFullscreen()

            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                val lvl = m.messageLevel()
                if (lvl == android.webkit.ConsoleMessage.MessageLevel.ERROR || lvl == android.webkit.ConsoleMessage.MessageLevel.WARNING) {
                    val src = m.sourceId()?.substringAfterLast('/')?.take(60) ?: ""
                    t.addLog("$lvl  ${m.message().take(300)}  ($src:${m.lineNumber()})")
                }
                return false
            }
        }

        wv.setDownloadListener { url, ua, contentDisposition, mime, _ ->
            Downloads.start(this, url, ua, wv.url, contentDisposition, mime)
        }
        wv.setFindListener { active, total, done ->
            if (done) findCount.text = if (total == 0) "0/0" else "${active + 1}/$total"
        }
        wv.setOnLongClickListener { onLongPress(t) }
        return t
    }

    private fun tabOrNull(): Tab? = tabs.getOrNull(current)

    private fun newTab(url: String?, switch: Boolean = true): Tab {
        val t = createWebView()
        tabs.add(t)
        if (url != null) t.webView.loadUrl(url)
        if (switch) switchTo(tabs.size - 1) else updateTabsButton()
        return t
    }

    private fun switchTo(index: Int) {
        closeFind()
        current = index
        container.removeAllViews()
        container.addView(tab.webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        tab.webView.requestFocus()
        progress.visibility = View.INVISIBLE
        updateUrlBar()
        updateTabsButton()
    }

    private fun closeTab(index: Int) {
        val t = tabs.removeAt(index)
        container.removeView(t.webView)
        t.webView.destroy()
        if (tabs.isEmpty()) { current = -1; newTab(START_URL); return }
        switchTo(when {
            index < current -> current - 1
            index == current -> index.coerceAtMost(tabs.size - 1)
            else -> current
        })
    }

    private fun showTabs() {
        lateinit var dialog: AlertDialog
        val adapter = object : ArrayAdapter<Tab>(this, 0, tabs) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(4), dp(4), dp(4))
                }
                val t = tabs[position]
                val text = TextView(context).apply {
                    text = (if (position == current) "▶ " else "") + t.title + "\n" + displayUrl(t.webView.url)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    textSize = 15f
                }
                row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val close = ImageButton(context).apply {
                    setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                    background = null
                    isFocusable = false
                    setOnClickListener { closeTab(position); dialog.dismiss(); if (tabs.size > 1) showTabs() }
                }
                row.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
                return row
            }
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("Tabs (${tabs.size})")
            .setAdapter(adapter) { _, which -> switchTo(which) }
            .setPositiveButton("New tab") { _, _ -> newTab(START_URL); focusUrlBar() }
            .setNeutralButton("Close others") { _, _ ->
                val keep = tab
                tabs.filter { it !== keep }.forEach { it.webView.destroy() }
                tabs.retainAll { it === keep }
                switchTo(0)
            }
            .create()
        dialog.show()
    }

    // ------------------------------------------------------------------ navigation

    private fun load(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.matches(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) || text.startsWith("about:") -> text
            !text.contains(' ') && text.contains('.') -> "https://$text"
            else -> "https://duckduckgo.com/?q=" + Uri.encode(text)
        }
        tab.webView.loadUrl(url)
        urlBar.clearFocus()
        hideKeyboard(urlBar)
        tab.webView.requestFocus()
    }

    private fun updateUrlBar() {
        val url = tab.webView.url
        // Unfocused: tidy address (no scheme/www). Focused: full URL for editing.
        if (!urlBar.hasFocus()) urlBar.setText(prettyUrl(displayUrl(url)))
        urlIcon.setImageResource(if (url != null && url.startsWith("https://") && !url.startsWith(START_URL)) R.drawable.ic_lock else R.drawable.ic_search)
        btnStar.setImageResource(
            if (url != null && store.isBookmarked(url)) R.drawable.ic_star else R.drawable.ic_star_border
        )
    }

    private fun prettyUrl(u: String) = u.removePrefix("https://").removePrefix("http://").removePrefix("www.").removeSuffix("/")

    private fun updateTabsButton() {
        tabCount.text = if (tabs.size > 99) "∞" else tabs.size.toString()
        renderTabStrip()
    }

    /** Chrome-style tab strip, wide layout only. */
    private fun renderTabStrip() {
        val strip = tabStrip ?: return
        strip.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val selected = i == current
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
                setPadding(dp(12), 0, dp(2), 0)
                setOnClickListener { if (i != current) switchTo(i) }
            }
            chip.addView(TextView(this).apply {
                text = t.title
                maxWidth = dp(180)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                textSize = 13f
                setTextColor(getColor(if (selected) R.color.text else R.color.textDim))
            })
            chip.addView(ImageButton(this).apply {
                setImageResource(R.drawable.ic_close)
                background = null
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp(7), dp(7), dp(7), dp(7))
                contentDescription = "Close tab"
                setOnClickListener { closeTab(i) }
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            strip.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        }
        tabScroll?.post { strip.getChildAt(current)?.let { tabScroll?.requestChildRectangleOnScreen(it, android.graphics.Rect(0, 0, it.width, it.height), false) } }
    }

    private fun focusUrlBar() {
        urlBar.requestFocus()
        urlBar.selectAll()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(urlBar, 0)
    }

    private fun displayUrl(url: String?): String =
        if (url == null || url.startsWith(START_URL) || url == "about:blank") "" else url

    // ------------------------------------------------------------------ menu

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        val m = popup.menu
        m.add(0, 1, 0, "New tab")
        m.add(0, 2, 1, "Bookmarks")
        m.add(0, 3, 2, "History")
        m.add(0, 4, 3, "Find in page")
        m.add(0, 5, 4, "Share page")
        m.add(0, 6, 5, "Open in other app")
        m.add(0, 7, 6, "Desktop site").apply { isCheckable = true; isChecked = tab.uaMode == 1 }
        m.add(0, 11, 6, "Force mobile site").apply { isCheckable = true; isChecked = tab.uaMode == 2 }
        m.add(0, 8, 7, "Block ads (${tab.blocked.get()} blocked here)").apply { isCheckable = true; isChecked = store.adBlock }
        m.add(0, 9, 8, "Clear browsing data")
        m.add(0, 12, 9, "Inspect element (tap it next)")
        m.add(0, 10, 10, "Diagnose page (${tab.log.size} log lines)")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { newTab(START_URL); focusUrlBar() }
                2 -> showBookmarks()
                3 -> showHistory()
                4 -> openFind()
                5 -> shareText(tab.webView.url ?: "", tab.title)
                6 -> tab.webView.url?.takeIf { it.startsWith("http") }?.let {
                    try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(it)), "Open with")) }
                    catch (e: Exception) { toast("No app found") }
                }
                7 -> setUaMode(if (tab.uaMode == 1) 0 else 1)
                11 -> setUaMode(if (tab.uaMode == 2) 0 else 2)
                12 -> startInspect()
                8 -> { store.adBlock = !store.adBlock; toast(if (store.adBlock) "Ad blocking on" else "Ad blocking off"); tab.webView.reload() }
                9 -> confirmClearData()
                10 -> diagnosePage()
            }
            true
        }
        popup.show()
    }

    private fun setUaMode(mode: Int) {
        tab.uaMode = mode
        tab.webView.settings.userAgentString = when (mode) {
            1 -> DESKTOP_UA
            2 -> forcedMobileUa()
            else -> mobileUserAgent
        }
        toast(when (mode) { 1 -> "Desktop site"; 2 -> "Forced mobile site"; else -> "Default site" })
        tab.webView.reload()
    }

    /** Tablets' WebView UA lacks the "Mobile" token, so sites serve their tablet/desktop layout. */
    private fun forcedMobileUa(): String =
        if (mobileUserAgent.contains(" Mobile")) mobileUserAgent
        else mobileUserAgent.replace(" Safari/", " Mobile Safari/")

    // ------------------------------------------------------------------ diagnostics

    inner class DiagBridge(private val t: Tab) {
        @JavascriptInterface fun log(type: String, msg: String) { t.addLog("JS ${type.uppercase()}  $msg") }
        @JavascriptInterface fun inspect(report: String) { runOnUiThread { showText("Inspect element", report) } }
    }

    private fun startInspect() {
        tab.webView.evaluateJavascript(DIAG_JS, null) // make sure it's present (no-op if already injected)
        tab.webView.evaluateJavascript("window.__sbdInspect && window.__sbdInspect()", null)
        toast("Tap the button you want to inspect")
    }

    private fun diagnosePage() {
        val pkg = WebViewCompat.getCurrentWebViewPackage(this)
        val head = buildString {
            appendLine("SIMPLE BROWSER DIAGNOSTICS  (app ${BuildConfig.VERSION_NAME})")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}")
            appendLine("WebView: ${pkg?.packageName} ${pkg?.versionName}")
            appendLine("Screen: ${resources.configuration.screenWidthDp}x${resources.configuration.screenHeightDp} dp, smallest ${resources.configuration.smallestScreenWidthDp} dp")
            appendLine("Site mode: " + when (tab.uaMode) { 1 -> "desktop"; 2 -> "forced mobile"; else -> "default" })
            appendLine("Ad blocking: ${if (store.adBlock) "ON" else "off"} (${tab.blocked.get()} requests blocked on this page)")
            appendLine("URL: ${tab.webView.url}")
            appendLine("User agent: ${tab.webView.settings.userAgentString}")
        }
        val js = "(function(){return 'Viewport '+innerWidth+'x'+innerHeight+' css px, dpr '+devicePixelRatio+" +
            "', hover:'+matchMedia('(hover:hover)').matches+', pointer-fine:'+matchMedia('(pointer:fine)').matches+" +
            "', diagnostics script: '+(window.__sbd?'loaded':'MISSING')})()"
        tab.webView.evaluateJavascript(js) { v ->
            val page = try { JSONArray("[$v]").getString(0) } catch (e: Exception) { v }
            val log = tab.log.toList().ifEmpty { listOf("(empty)") }.joinToString("\n")
            showText("Diagnose page", head + page + "\n\nLOG (taps, window.open, requests, errors, blocked):\n" + log)
        }
    }

    private fun showText(title: String, text: String) {
        val tv = TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Close", null)
            .setNeutralButton("Copy") { _, _ -> copy(text) }
            .setNegativeButton("Share") { _, _ -> shareText(text, title) }
            .show()
    }

    private fun toggleBookmark() {
        val url = tab.webView.url ?: return
        if (!url.startsWith("http")) return
        if (store.isBookmarked(url)) { store.removeBookmark(url); toast("Bookmark removed") }
        else { store.addBookmark(Entry(tab.title, url)); toast("Bookmarked") }
        updateUrlBar()
    }

    private fun showBookmarks() = showEntryList("Bookmarks", store.bookmarks(),
        emptyText = "No bookmarks yet. Tap the star next to the address bar to add one.",
        onDelete = { store.removeBookmark(it.url) })

    private fun showHistory() = showEntryList("History", store.history(),
        emptyText = "No history yet.",
        onDelete = null,
        extraButton = "Clear history" to { store.clearHistory(); toast("History cleared") })

    private fun showEntryList(
        title: String, entries: MutableList<Entry>, emptyText: String,
        onDelete: ((Entry) -> Unit)?, extraButton: Pair<String, () -> Unit>? = null
    ) {
        if (entries.isEmpty()) {
            AlertDialog.Builder(this).setTitle(title).setMessage(emptyText).setPositiveButton("OK", null).show()
            return
        }
        val labels = entries.map { it.title.ifBlank { it.url } + "\n" + it.url }.toMutableList()
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; textSize = 15f
                }
        }
        val list = ListView(this).apply { this.adapter = adapter }
        val builder = AlertDialog.Builder(this).setTitle(title).setView(list).setNegativeButton("Close", null)
        extraButton?.let { (label, action) -> builder.setNeutralButton(label) { _, _ -> action() } }
        val dialog = builder.create()
        list.setOnItemClickListener { _, _, pos, _ -> dialog.dismiss(); tab.webView.loadUrl(entries[pos].url) }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val e = entries[pos]
            val options = mutableListOf("Open in new tab", "Copy link", "Share")
            if (onDelete != null) options.add("Delete")
            AlertDialog.Builder(this).setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Open in new tab" -> { dialog.dismiss(); newTab(e.url) }
                    "Copy link" -> copy(e.url)
                    "Share" -> shareText(e.url, e.title)
                    "Delete" -> { onDelete?.invoke(e); entries.removeAt(pos); labels.removeAt(pos); adapter.notifyDataSetChanged(); updateUrlBar() }
                }
            }.show()
            true
        }
        dialog.show()
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this)
            .setTitle("Clear browsing data?")
            .setMessage("Deletes history, cookies (you'll be logged out of sites), cache and site storage. Bookmarks are kept.")
            .setPositiveButton("Clear") { _, _ ->
                store.clearHistory()
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
                tabs.forEach { it.webView.clearCache(true); it.webView.clearHistory() }
                toast("Browsing data cleared")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ find in page

    private fun setupFindBar() {
        findText.setOnEditorActionListener { _, _, _ -> tab.webView.findNext(true); hideKeyboard(findText); true }
        findText.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString() ?: ""
                if (q.isEmpty()) { tab.webView.clearMatches(); findCount.text = "" } else tab.webView.findAllAsync(q)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        findViewById<ImageButton>(R.id.findNext).setOnClickListener { tab.webView.findNext(true) }
        findViewById<ImageButton>(R.id.findPrev).setOnClickListener { tab.webView.findNext(false) }
        findViewById<ImageButton>(R.id.findClose).setOnClickListener { closeFind() }
    }

    private fun openFind() {
        findBar.visibility = View.VISIBLE
        findText.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(findText, 0)
    }

    private fun closeFind() {
        if (findBar.visibility != View.VISIBLE) return
        findBar.visibility = View.GONE
        findText.setText("")
        tabOrNull()?.webView?.clearMatches()
        hideKeyboard(findText)
    }

    // ------------------------------------------------------------------ long press

    private fun onLongPress(t: Tab): Boolean {
        val r = t.webView.hitTestResult
        val extra = r.extra ?: return false
        when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE ->
                if (extra.startsWith("javascript:", ignoreCase = true)) return false else linkMenu(extra)
            WebView.HitTestResult.IMAGE_TYPE -> imageMenu(extra, null)
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val msg = Handler(Looper.getMainLooper()) { m ->
                    imageMenu(extra, m.data.getString("url")); true
                }.obtainMessage()
                t.webView.requestFocusNodeHref(msg)
            }
            else -> return false
        }
        return true
    }

    private fun linkMenu(url: String) {
        val options = arrayOf("Open in new tab", "Open in background tab", "Copy link", "Share link", "Download link")
        AlertDialog.Builder(this).setTitle(url).setItems(options) { _, which ->
            when (which) {
                0 -> newTab(url)
                1 -> { newTab(url, switch = false); toast("Opened in background") }
                2 -> copy(url)
                3 -> shareText(url, null)
                4 -> Downloads.start(this, url, tab.webView.settings.userAgentString, tab.webView.url)
            }
        }.show()
    }

    private fun imageMenu(src: String, link: String?) {
        val options = mutableListOf("Save image", "Open image in new tab", "Copy image link", "Share image link")
        if (!link.isNullOrEmpty() && link != src) options.addAll(listOf("Open link in new tab", "Copy link"))
        AlertDialog.Builder(this).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Save image" -> Downloads.start(this, src, tab.webView.settings.userAgentString, tab.webView.url)
                "Open image in new tab" -> newTab(src)
                "Copy image link" -> copy(src)
                "Share image link" -> shareText(src, null)
                "Open link in new tab" -> newTab(link!!)
                "Copy link" -> copy(link!!)
            }
        }.show()
    }

    // ------------------------------------------------------------------ images

    private fun grabImages() {
        tab.webView.evaluateJavascript(GRAB_JS) { result ->
            val urls = try {
                val arr = JSONArray(JSONArray("[$result]").getString(0))
                (0 until arr.length()).map { arr.getString(it) }
            } catch (e: Exception) { emptyList() }
            if (urls.isEmpty()) { toast("No images found on this page"); return@evaluateJavascript }
            startActivity(Intent(this, GalleryActivity::class.java).apply {
                putStringArrayListExtra(GalleryActivity.EXTRA_URLS, ArrayList(urls.filter { it.length < 4000 }.take(500)))
                putExtra(GalleryActivity.EXTRA_PAGE_URL, tab.webView.url ?: "about:blank")
                putExtra(GalleryActivity.EXTRA_USER_AGENT, tab.webView.settings.userAgentString)
            })
        }
    }

    // ------------------------------------------------------------------ start page

    private fun startPageHtml(): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun tiles(list: List<Entry>) = list.joinToString("") {
            val host = Uri.parse(it.url).host?.removePrefix("www.") ?: it.url
            "<a class=\"tile\" href=\"${esc(it.url)}\"><b>${esc(host.take(1).uppercase())}</b>" +
                "<span>${esc(it.title.ifBlank { host })}</span><small>${esc(host)}</small></a>"
        }
        val bookmarks = store.bookmarks()
        val bookmarkUrls = bookmarks.map { it.url }.toSet()
        val recent = store.history().filter { it.url !in bookmarkUrls }.distinctBy { Uri.parse(it.url).host }.take(8)
        return """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Start page</title><style>
:root{color-scheme:light dark}
body{font-family:sans-serif;margin:0;padding:6vh 4vw;background:Canvas;color:CanvasText}
form{display:flex;max-width:720px;margin:0 auto 5vh}
input{flex:1;font-size:20px;padding:14px 18px;border-radius:28px;border:1px solid #8886;background:transparent;color:inherit;outline:none}
h2{font-size:14px;text-transform:uppercase;letter-spacing:.08em;opacity:.6;max-width:960px;margin:28px auto 10px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:12px;max-width:960px;margin:0 auto}
.tile{display:flex;flex-direction:column;align-items:center;gap:6px;padding:16px 8px;border-radius:14px;background:#8881;text-decoration:none;color:inherit;overflow:hidden}
.tile b{width:44px;height:44px;border-radius:50%;background:#5b8def;color:#fff;display:flex;align-items:center;justify-content:center;font-size:20px}
.tile span{font-size:14px;text-align:center;max-height:2.6em;overflow:hidden}
.tile small{font-size:12px;opacity:.55}
p{max-width:960px;margin:0 auto;opacity:.6}
</style></head><body>
<form action="https://duckduckgo.com/" method="get"><input name="q" placeholder="Search DuckDuckGo" autocomplete="off"></form>
<h2>Bookmarks</h2>
${if (bookmarks.isEmpty()) "<p>Tap the star next to the address bar to add bookmarks here.</p>" else "<div class=\"grid\">${tiles(bookmarks)}</div>"}
${if (recent.isEmpty()) "" else "<h2>Recently visited</h2><div class=\"grid\">${tiles(recent)}</div>"}
</body></html>"""
    }

    // ------------------------------------------------------------------ helpers

    private fun exitFullscreen() {
        val view = customView ?: return
        (window.decorView as FrameLayout).removeView(view)
        customView = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    private fun copy(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", text))
        toast("Copied")
    }

    private fun shareText(text: String, subject: String?) {
        if (text.isEmpty()) return
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        subject?.let { i.putExtra(Intent.EXTRA_SUBJECT, it) }
        startActivity(Intent.createChooser(i, "Share"))
    }

    private fun hideKeyboard(v: View) =
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Bundled copy for jQuery 3.x CDN requests, so pages work even when the CDN is unreachable/blocked. */
    private fun localLibrary(url: String): String? =
        if (JQUERY_CDN.containsMatchIn(url)) "jquery-3.7.1.min.js" else null

    companion object {
        private val JQUERY_CDN = Regex(
            "^https?://(ajax\\.googleapis\\.com/ajax/libs/jquery/3\\.[0-9.]+/jquery(\\.min)?\\.js" +
            "|code\\.jquery\\.com/jquery-3\\.[0-9.]+(\\.min)?\\.js" +
            "|cdnjs\\.cloudflare\\.com/ajax/libs/jquery/3\\.[0-9.]+/jquery(\\.min)?\\.js" +
            "|cdn\\.jsdelivr\\.net/npm/jquery@3[0-9.]*/dist/jquery(\\.min)?\\.js)(\\?.*)?$")
        const val START_HOST = "start.simplebrowser.local"
        const val START_URL = "https://$START_HOST/"
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
