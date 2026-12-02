package no.ernst.browser

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.format.Formatter
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.AutoCompleteTextView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.Filter
import android.widget.Filterable
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    inner class Tab(val webView: WebView) {
        /** 0 = default, 1 = desktop site, 2 = forced mobile site (tablet UAs lack "Mobile"). */
        var uaMode = 0
        var parent: Tab? = null
        @Volatile var inspectRequested = false
        /** Recent JS errors, network errors, blocked requests and pop-ups, for "Page log". */
        val log = java.util.concurrent.ConcurrentLinkedDeque<String>()
        fun addLog(line: String) {
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
            log.addLast("$ts  $line"); while (log.size > 300) log.pollFirst()
        }
        var icon: Bitmap? = null
        var thumb: Bitmap? = null
        val blocked = AtomicInteger(0)
        val blockedUnsaved = AtomicInteger(0)
        @Volatile var pageHost: String? = null
        // HTTPS-first state: we tried https:// for upgradeFrom (an http:// URL)
        var upgradeFrom: String? = null
        var upgradeTo: String? = null
        var upgradeCommitted = false
        var navUrl: String? = null

        val url: String? get() = webView.url
        val title: String
            get() = webView.title?.takeIf { it.isNotBlank() && !it.startsWith(InternalPages.BASE) && !it.startsWith("http") }
                ?: displayPlain(webView.url).ifEmpty { "New tab" }

        fun clearUpgrade() { upgradeFrom = null; upgradeTo = null; upgradeCommitted = false }
    }

    private val tabs = mutableListOf<Tab>()
    private var current = -1
    private val tab: Tab get() = tabs[current]
    private val main = Handler(Looper.getMainLooper())

    private lateinit var store: Store
    private lateinit var adBlocker: AdBlocker
    private lateinit var container: FrameLayout
    private lateinit var urlBar: AutoCompleteTextView
    private lateinit var pill: View
    private lateinit var siteIcon: ImageView
    private lateinit var notSecure: TextView
    private lateinit var progress: View
    private lateinit var tabCount: TextView
    private lateinit var btnStar: ImageButton
    private lateinit var findBar: LinearLayout
    private lateinit var findText: EditText
    private lateinit var findCount: TextView
    private lateinit var suggestions: SuggestionAdapter
    private lateinit var tabStripRow: View
    private lateinit var tabStrip: LinearLayout
    private lateinit var tabScroll: android.widget.HorizontalScrollView

    private var mobileUserAgent = ""
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private val iconDir by lazy { File(filesDir, "icons").apply { mkdirs() } }
    private val iconCache = HashMap<String, Bitmap?>()

    private fun color(id: Int) = ContextCompat.getColor(this, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)
        adBlocker = AdBlocker(this)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.START_SAFE_BROWSING)) {
            WebViewCompat.startSafeBrowsing(this) { }
        }

        container = findViewById(R.id.webContainer)
        urlBar = findViewById(R.id.urlBar)
        pill = findViewById(R.id.pill)
        siteIcon = findViewById(R.id.siteIcon)
        notSecure = findViewById(R.id.notSecure)
        progress = findViewById(R.id.progress)
        tabCount = findViewById(R.id.tabCount)
        btnStar = findViewById(R.id.btnStar)
        findBar = findViewById(R.id.findBar)
        findText = findViewById(R.id.findText)
        findCount = findViewById(R.id.findCount)
        progress.pivotX = 0f
        tabStripRow = findViewById(R.id.tabStripRow)
        tabStrip = findViewById(R.id.tabStrip)
        tabScroll = findViewById(R.id.tabScroll)
        findViewById<View>(R.id.stripNewTab).setOnClickListener { openNewTab() }

        setupUrlBar()
        findViewById<View>(R.id.btnBack).setOnClickListener { goBack(tab) }
        findViewById<View>(R.id.btnForward).setOnClickListener { if (tab.webView.canGoForward()) tab.webView.goForward() }
        findViewById<View>(R.id.btnReload).setOnClickListener { reload() }
        findViewById<View>(R.id.btnHome).setOnClickListener { tab.webView.loadUrl(InternalPages.BASE) }
        findViewById<View>(R.id.btnImages).setOnClickListener { grabImages() }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMenu(it) }
        findViewById<View>(R.id.siteButton).setOnClickListener { showSiteInfo() }
        findViewById<View>(R.id.btnTabs).apply {
            setOnClickListener { showTabSwitcher() }
            setOnLongClickListener { openNewTab(); true }
        }
        btnStar.setOnClickListener { toggleBookmark() }
        setupFindBar()
        applyWidth()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    findBar.visibility == View.VISIBLE -> closeFind()
                    backOffset(tab.webView) != null -> goBack(tab)
                    tabs.size > 1 -> closeTab(current)
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
                }
            }
        })

        val (urls, cur) = store.session()
        if (urls.isNotEmpty()) {
            urls.forEach { addTab(it, switch = false) }
            switchTo(cur.coerceIn(0, tabs.size - 1))
        } else {
            addTab(InternalPages.BASE)
        }
        handleIncoming(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyWidth()
    }

    /** Wide screens get a tab strip; narrow ones (split screen, pop-up window) drop the less used buttons. */
    private fun applyWidth() {
        val w = resources.configuration.screenWidthDp
        tabStripRow.visibility = if (w >= 840) View.VISIBLE else View.GONE
        val roomy = if (w >= 600) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnForward).visibility = roomy
        findViewById<View>(R.id.btnHome).visibility = roomy
        renderTabStrip()
    }

    private fun renderTabStrip() {
        if (!::tabStrip.isInitialized || tabStripRow.visibility != View.VISIBLE) return
        tabStrip.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val selected = i == current
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(2), 0)
                background = if (selected) ContextCompat.getDrawable(context, R.drawable.chip_selected)
                    else ContextCompat.getDrawable(context, selectableBg())
                setOnClickListener { if (i != current) switchTo(i) }
            }
            val icon = ImageView(this)
            if (t.icon != null) icon.setImageBitmap(t.icon) else {
                icon.setImageResource(R.drawable.ic_search)
                icon.imageTintList = ColorStateList.valueOf(color(R.color.text_dim))
            }
            chip.addView(icon, LinearLayout.LayoutParams(dp(16), dp(16)))
            chip.addView(TextView(this).apply {
                text = t.title; maxWidth = dp(190); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                textSize = 13f; setTextColor(color(if (selected) R.color.text else R.color.text_dim))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            chip.addView(ImageButton(this).apply {
                setImageResource(R.drawable.ic_close); background = null
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(7), dp(7), dp(7), dp(7))
                contentDescription = "Close tab"
                setOnClickListener { closeTab(i) }
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            tabStrip.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(4) })
        }
        tabScroll.post {
            tabStrip.getChildAt(current)?.let { tabScroll.requestChildRectangleOnScreen(it, android.graphics.Rect(0, 0, it.width, it.height), false) }
        }
    }

    private fun handleIncoming(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "http" || data.scheme == "https") addTab(data.toString())
    }

    override fun onPause() {
        super.onPause()
        store.saveSession(tabs.map { sessionUrl(it.url) }, current)
        tabs.forEach { store.addBlocked(it.blockedUnsaved.getAndSet(0)) }
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        tabs.forEach { it.webView.destroy() }
        super.onDestroy()
    }

    // ================================================================== tabs

    @SuppressLint("SetJavaScriptEnabled")
    private fun createTab(): Tab {
        val wv = WebView(this)
        val t = Tab(wv)
        wv.setBackgroundColor(color(R.color.chrome))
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
            // Must be true, or window.open() returns null and onCreateWindow never fires, which breaks
            // every button that opens a window from JavaScript. Pop-ups without a tap are still refused below.
            javaScriptCanOpenWindowsAutomatically = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
        }
        if (mobileUserAgent.isEmpty()) mobileUserAgent = wv.settings.userAgentString
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(wv.settings, true)
        }
        applyDarkPages(wv)
        if (store.devTools) {
            // Diagnostics for Page log / Inspect element (see DiagJs.kt), injected before the page's own scripts
            wv.addJavascriptInterface(DiagBridge(t), "SBDiag")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(wv, DIAG_JS, setOf("*"))
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, !store.blockThirdPartyCookies)

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host == InternalPages.HOST) return serveInternal(request)
                localLibrary(u.toString())?.let { asset ->
                    t.addLog("LOCAL  served bundled $asset for $u")
                    return WebResourceResponse("application/javascript", "utf-8", 200, "OK",
                        mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=86400"),
                        assets.open("lib/$asset"))
                }
                if (store.adBlock && !request.isForMainFrame && !store.isAdBlockOffFor(t.pageHost) &&
                    adBlocker.isBlocked(u.host)) {
                    t.blocked.incrementAndGet()
                    t.blockedUnsaved.incrementAndGet()
                    t.addLog("BLOCKED  ${u.host}  ${u.toString().take(200)}")
                    return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme == InternalPages.ACTION_SCHEME) {
                    if (Uri.parse(view.url ?: "").host == InternalPages.HOST) handleAction(t, uri)
                    return true
                }
                if (scheme == "http" || scheme == "https") {
                    if (!request.isForMainFrame) return false
                    if (needsUpgrade(uri)) {
                        if (t.upgradeFrom == uri.toString()) showInsecure(t, uri.toString()) // https bounced back to http
                        else startUpgrade(t, uri.toString())
                        return true
                    }
                    if (!request.isRedirect) t.clearUpgrade()
                    t.navUrl = uri.toString()
                    return false
                }
                if (scheme in listOf("about", "data", "blob", "javascript")) return false
                openExternal(t, uri, request.hasGesture())
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                t.blocked.set(0)
                t.log.clear()
                t.pageHost = Uri.parse(url).host
                t.navUrl = url
                if (Uri.parse(url).host != InternalPages.HOST) t.icon = favicon
                if (t === tabOrNull()) { updateChrome(); showProgress(5) }
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (t.upgradeTo != null && url.startsWith("https") && Uri.parse(url).host != InternalPages.HOST) t.upgradeCommitted = true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (t.upgradeTo != null && t.upgradeCommitted) t.clearUpgrade()
                if (t === tabOrNull()) { updateChrome(); showProgress(100) }
                if (Uri.parse(url).host != InternalPages.HOST && !url.startsWith("about:")) {
                    store.addHistory(Entry(view.title ?: url, url))
                }
                store.addBlocked(t.blockedUnsaved.getAndSet(0))
                if (store.devTools && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(DIAG_JS, null)
                }
                renderTabStrip()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                t.addLog("HTTP ${response.statusCode}  ${request.url.toString().take(200)}")
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                t.addLog("NET-ERR  ${error.description} (${error.errorCode})  ${request.url.toString().take(200)}")
                if (!request.isForMainFrame) return
                val desc = error.description?.toString() ?: ""
                if (t.upgradeTo != null && !t.upgradeCommitted) { showInsecure(t, t.upgradeFrom!!); return }
                if ("ERR_ABORTED" in desc || error.errorCode == ERROR_UNSUPPORTED_SCHEME) return
                val failed = request.url.toString()
                if (Uri.parse(failed).host == InternalPages.HOST) return
                view.loadUrl(InternalPages.errorUrl(failed, desc))
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel() // never bypass certificate errors
                if (t.upgradeTo != null && !t.upgradeCommitted) { showInsecure(t, t.upgradeFrom!!); return }
                val errHost = Uri.parse(error.url).host
                if (errHost != null && errHost == Uri.parse(t.navUrl ?: "").host) {
                    val reason = when (error.primaryError) {
                        SslError.SSL_EXPIRED -> "it has expired"
                        SslError.SSL_IDMISMATCH -> "it was issued for a different site"
                        SslError.SSL_UNTRUSTED -> "it wasn't issued by a trusted authority"
                        SslError.SSL_NOTYETVALID -> "it isn't valid yet"
                        SslError.SSL_DATE_INVALID -> "its date is invalid"
                        else -> "it is invalid"
                    }
                    view.loadUrl(InternalPages.certUrl(error.url, reason))
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (t === tabOrNull()) showProgress(newProgress)
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (t === tabOrNull()) updateChrome()
                renderTabStrip()
            }

            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                val lvl = m.messageLevel()
                if (lvl == android.webkit.ConsoleMessage.MessageLevel.ERROR || lvl == android.webkit.ConsoleMessage.MessageLevel.WARNING) {
                    val src = m.sourceId()?.substringAfterLast('/')?.take(60) ?: ""
                    t.addLog("$lvl  ${m.message().take(300)}  ($src:${m.lineNumber()})")
                }
                return false
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap) {
                t.icon = icon
                val host = Uri.parse(view.url ?: return).host ?: return
                if (host == InternalPages.HOST) return
                saveIcon(host, icon)
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) { t.addLog("POPUP BLOCKED (no tap)"); toast("Pop-up blocked"); return false }
                val nt = addTab(null)
                nt.parent = t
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
        }

        wv.setDownloadListener { url, ua, contentDisposition, mime, length ->
            confirmDownload(url, ua, wv.url, contentDisposition, mime, length)
        }
        wv.setFindListener { active, total, done ->
            if (done) findCount.text = if (total == 0) "No matches" else "${active + 1} of $total"
        }
        wv.setOnLongClickListener { onLongPress(t) }
        return t
    }

    private fun tabOrNull(): Tab? = tabs.getOrNull(current)

    private fun addTab(url: String?, switch: Boolean = true, parent: Tab? = null): Tab {
        val t = createTab()
        t.parent = parent
        tabs.add(t)
        if (url != null) navigate(t, url)
        if (switch) switchTo(tabs.size - 1) else updateTabCount()
        return t
    }

    private fun openNewTab() {
        addTab(InternalPages.BASE)
        focusUrlBar()
    }

    private fun switchTo(index: Int) {
        tabOrNull()?.let { capture(it) }
        closeFind()
        current = index
        container.removeAllViews()
        container.addView(tab.webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        tab.webView.requestFocus()
        progress.animate().cancel(); progress.alpha = 0f
        updateChrome()
        updateTabCount()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val oldCurrent = current
        val t = tabs[index]
        // Detach "current" before touching the views: removing the focused WebView moves focus to
        // the address bar, whose listener must not see an index that no longer exists.
        current = -1
        tabs.removeAt(index)
        tabs.forEach { if (it.parent === t) it.parent = null }
        container.removeView(t.webView)
        main.post { t.webView.destroy() } // after the view is fully detached and pending callbacks ran
        if (tabs.isEmpty()) { addTab(InternalPages.BASE); return }
        val parentIndex = t.parent?.let { tabs.indexOf(it) } ?: -1
        val next = when {
            index == oldCurrent && parentIndex >= 0 -> parentIndex
            index < oldCurrent -> oldCurrent - 1
            index == oldCurrent -> index.coerceAtMost(tabs.size - 1)
            else -> oldCurrent
        }
        switchTo(next.coerceIn(0, tabs.size - 1))
    }

    private fun capture(t: Tab) {
        val wv = t.webView
        if (wv.width == 0 || wv.height == 0) return
        try {
            val scale = 0.3f
            val bmp = Bitmap.createBitmap((wv.width * scale).toInt(), (wv.height * scale).toInt(), Bitmap.Config.RGB_565)
            val c = Canvas(bmp)
            c.scale(scale, scale)
            c.translate(-wv.scrollX.toFloat(), -wv.scrollY.toFloat())
            wv.draw(c)
            t.thumb = bmp
        } catch (e: Throwable) { /* out of memory etc. – keep old thumbnail */ }
    }

    private fun showTabSwitcher() {
        capture(tab)
        val dialog = Dialog(this, R.style.Theme_Nordlys_Tabs)
        dialog.setContentView(R.layout.tab_switcher)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val title = dialog.findViewById<TextView>(R.id.tabsTitle)
        val grid = dialog.findViewById<GridView>(R.id.tabGrid)
        fun updateTitle() { title.text = if (tabs.size == 1) "1 open tab" else "${tabs.size} open tabs" }

        val adapter = object : BaseAdapter() {
            override fun getCount() = tabs.size
            override fun getItem(position: Int) = tabs[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_tab, parent, false)
                val t = tabs[position]
                v.findViewById<TextView>(R.id.tabTitle).text = t.title
                val icon = v.findViewById<ImageView>(R.id.tabIcon)
                if (t.icon != null) { icon.imageTintList = null; icon.setImageBitmap(t.icon) }
                else { icon.setImageResource(R.drawable.ic_search); icon.imageTintList = ColorStateList.valueOf(Color.parseColor("#8A97A8")) }
                val thumb = v.findViewById<ImageView>(R.id.tabThumb)
                if (t.thumb != null) thumb.setImageBitmap(t.thumb) else thumb.setImageDrawable(null)
                (v as MaterialCardView).strokeWidth = if (position == current) dp(3) else 0
                v.setOnClickListener { switchTo(position); dialog.dismiss() }
                v.findViewById<View>(R.id.tabClose).setOnClickListener {
                    closeTab(position)
                    notifyDataSetChanged(); updateTitle()
                }
                return v
            }
        }
        grid.adapter = adapter
        updateTitle()
        dialog.findViewById<View>(R.id.closeSwitcher).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<View>(R.id.closeAll).setOnClickListener {
            val closing = tabs.toList()
            current = -1; tabs.clear(); container.removeAllViews()
            main.post { closing.forEach { it.webView.destroy() } }
            addTab(InternalPages.BASE)
            dialog.dismiss()
        }
        dialog.findViewById<ExtendedFloatingActionButton>(R.id.newTabFab).setOnClickListener {
            dialog.dismiss(); openNewTab()
        }
        dialog.show()
    }

    // ================================================================== navigation

    private fun isLocalHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return true
        if (h == "localhost" || !h.contains('.') || h.endsWith(".local") || h.endsWith(".lan") ||
            h.endsWith(".home") || h.endsWith(".internal")) return true
        val p = h.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size == 4) {
            return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) ||
                (p[0] == 169 && p[1] == 254) || (p[0] == 100 && p[1] in 64..127)
        }
        return false
    }

    private fun needsUpgrade(uri: Uri) = uri.scheme == "http" && store.httpsFirst &&
        !isLocalHost(uri.host) && !store.isHttpAllowed(uri.host)

    /** Every navigation the app starts goes through here so HTTPS-first applies. */
    private fun navigate(t: Tab, url: String) {
        val uri = Uri.parse(url)
        if (needsUpgrade(uri)) { startUpgrade(t, url); return }
        t.clearUpgrade()
        t.navUrl = url
        t.pageHost = uri.host
        t.webView.loadUrl(url)
    }

    private fun startUpgrade(t: Tab, httpUrl: String) {
        val https = "https://" + httpUrl.substringAfter("://")
        t.upgradeFrom = httpUrl
        t.upgradeTo = https
        t.upgradeCommitted = false
        t.navUrl = https
        t.pageHost = Uri.parse(https).host
        t.webView.loadUrl(https)
        main.postDelayed({
            if (t.upgradeTo == https && !t.upgradeCommitted && tabs.contains(t)) {
                t.webView.stopLoading()
                showInsecure(t, httpUrl)
            }
        }, 8000)
    }

    private fun showInsecure(t: Tab, httpUrl: String) {
        t.clearUpgrade()
        t.webView.loadUrl(InternalPages.insecureUrl(httpUrl))
    }

    private fun handleAction(t: Tab, uri: Uri) {
        val target = uri.getQueryParameter("url") ?: ""
        when (uri.host) {
            "back" -> if (backOffset(t.webView) != null) goBack(t) else t.webView.loadUrl(InternalPages.BASE)
            "retry" -> if (target.startsWith("http")) navigate(t, target)
            "allow-http" -> if (target.startsWith("http://")) {
                Uri.parse(target).host?.let { store.setHttpAllowed(it, true) }
                navigate(t, target)
            }
        }
    }

    /** URL identity used to skip duplicate/internal history entries when going back. */
    private fun backKey(url: String?): String {
        if (url == null) return ""
        val u = Uri.parse(url)
        if (u.host == InternalPages.HOST) u.getQueryParameter("url")?.let { return backKey(it) }
        return url.substringAfter("://").trimEnd('/')
    }

    private fun backOffset(wv: WebView): Int? {
        val list = wv.copyBackForwardList()
        val cur = list.currentIndex
        if (cur <= 0) return null
        val key = backKey(list.currentItem?.url)
        for (i in cur - 1 downTo 0) {
            if (backKey(list.getItemAtIndex(i).url) != key) return i - cur
        }
        return null
    }

    private fun goBack(t: Tab) { backOffset(t.webView)?.let { t.webView.goBackOrForward(it) } }

    private fun reload() {
        val url = tab.url ?: return
        val u = Uri.parse(url)
        val target = if (u.host == InternalPages.HOST) u.getQueryParameter("url") else null
        if (target != null) navigate(tab, target) else tab.webView.reload()
    }

    private fun load(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.matches(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) || text.startsWith("about:") -> text
            !text.contains(' ') && (text.contains('.') || text.startsWith("localhost")) -> "https://$text"
            else -> store.engine.prefix + Uri.encode(text)
        }
        urlBar.dismissDropDown()
        urlBar.clearFocus()
        hideKeyboard(urlBar)
        navigate(tab, url)
        tab.webView.requestFocus()
    }

    private fun sessionUrl(url: String?): String {
        if (url == null) return InternalPages.BASE
        val u = Uri.parse(url)
        if (u.host == InternalPages.HOST) return u.getQueryParameter("url") ?: InternalPages.BASE
        return url
    }

    private fun openExternal(t: Tab, uri: Uri, userGesture: Boolean) {
        val intent: Intent = try {
            if (uri.scheme == "intent") {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    // Never let a web page target a specific component (including this app's own screens)
                    component = null
                    selector?.let { it.component = null; it.addCategory(Intent.CATEGORY_BROWSABLE) }
                }
            } else Intent(Intent.ACTION_VIEW, uri)
        } catch (e: Exception) { return }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        if (intent.`package` == packageName) return
        val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

        fun launch() {
            try { startActivity(intent) }
            catch (e: ActivityNotFoundException) {
                if (fallback != null) navigate(t, fallback) else toast("No app installed that can open this link")
            } catch (e: SecurityException) { toast("This link can't be opened") }
        }
        if (userGesture) launch()
        else MaterialAlertDialogBuilder(this)
            .setTitle("Open another app?")
            .setMessage("${InternalPages.hostOf(t.url ?: "This site")} wants to open a link outside the browser.")
            .setPositiveButton("Open") { _, _ -> launch() }
            .setNegativeButton("Stay here") { _, _ -> fallback?.let { navigate(t, it) } }
            .show()
    }

    // ================================================================== internal pages & icons

    private fun serveInternal(request: WebResourceRequest): WebResourceResponse {
        val u = request.url
        val headers = mapOf("Cache-Control" to "no-store", "Content-Security-Policy" to "frame-ancestors 'none'")
        fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers, ByteArrayInputStream(ByteArray(0)))
        if (u.path == "/icon") {
            // Only our own pages may load stored favicons (stops other sites probing your history)
            val referer = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: ""
            if (!referer.startsWith(InternalPages.BASE)) return notFound()
            val f = iconFile(u.getQueryParameter("host") ?: "") ?: return notFound()
            if (!f.exists()) return notFound()
            return WebResourceResponse("image/png", null, 200, "OK", headers, f.inputStream())
        }
        if (!request.isForMainFrame) return notFound()
        val target = u.getQueryParameter("url") ?: ""
        val html = when (u.path) {
            "/insecure" -> InternalPages.insecurePage(target)
            "/error" -> InternalPages.errorPage(target, u.getQueryParameter("desc") ?: "")
            "/cert" -> InternalPages.certPage(target, u.getQueryParameter("reason") ?: "it is invalid")
            else -> InternalPages.startPage(store)
        }
        return WebResourceResponse("text/html", "utf-8", 200, "OK", headers, ByteArrayInputStream(html.toByteArray()))
    }

    private fun iconFile(host: String): File? {
        val h = host.lowercase().removePrefix("www.")
        if (h.isEmpty() || !h.matches(Regex("[a-z0-9.-]+"))) return null
        return File(iconDir, "$h.png")
    }

    private fun saveIcon(host: String, icon: Bitmap) {
        val f = iconFile(host) ?: return
        iconCache.remove(host.lowercase().removePrefix("www."))
        Thread {
            try { FileOutputStream(f).use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (e: Exception) { }
        }.start()
    }

    private fun loadIcon(host: String): Bitmap? {
        val h = host.lowercase().removePrefix("www.")
        return iconCache.getOrPut(h) { iconFile(h)?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }
    }

    // ================================================================== address bar

    private fun setupUrlBar() {
        suggestions = SuggestionAdapter()
        urlBar.setAdapter(suggestions)
        urlBar.setDropDownBackgroundResource(R.drawable.dropdown_bg)
        pill.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> urlBar.dropDownWidth = v.width }
        urlBar.setOnItemClickListener { _, _, pos, _ ->
            val e = suggestions.items.getOrNull(pos) ?: return@setOnItemClickListener
            load(e.first.url)
        }
        urlBar.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) { load(urlBar.text.toString()); true } else false
        }
        urlBar.setOnFocusChangeListener { _, hasFocus ->
            val t = tabOrNull() ?: return@setOnFocusChangeListener
            if (hasFocus) {
                urlBar.setText(fullUrl(t.url), false)
                urlBar.post { urlBar.selectAll() }
                notSecure.visibility = View.GONE
            } else {
                urlBar.dismissDropDown()
                updateChrome()
            }
        }
    }

    private fun fullUrl(url: String?): String {
        if (url == null) return ""
        val u = Uri.parse(url)
        if (u.host == InternalPages.HOST) return u.getQueryParameter("url") ?: ""
        return url
    }

    private fun displayPlain(url: String?): String = fullUrl(url).substringAfter("://").trimEnd('/')

    /** Unfocused address bar: host in full colour, the rest dimmed, scheme hidden (the icon shows security). */
    private fun displayStyled(url: String?): CharSequence {
        val full = fullUrl(url)
        if (full.isEmpty()) return ""
        val host = Uri.parse(full).host ?: return full
        val rest = full.substringAfter(host).let { if (it == "/") "" else it }
        val sb = SpannableStringBuilder(host)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, host.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (rest.isNotEmpty()) {
            val start = sb.length
            sb.append(rest)
            sb.setSpan(ForegroundColorSpan(color(R.color.text_dim)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private enum class Security { START, SECURE, INSECURE, LOCAL, WARNING }

    private fun securityOf(url: String?): Security {
        val u = Uri.parse(url ?: return Security.START)
        return when {
            u.host == InternalPages.HOST -> if (u.path.isNullOrEmpty() || u.path == "/") Security.START else Security.WARNING
            url.startsWith("about:") -> Security.START
            u.scheme == "https" -> Security.SECURE
            u.scheme == "http" && isLocalHost(u.host) -> Security.LOCAL
            u.scheme == "http" -> Security.INSECURE
            else -> Security.LOCAL
        }
    }

    private fun updateChrome() {
        val t = tabOrNull() ?: return
        if (!urlBar.hasFocus()) urlBar.setText(displayStyled(t.url), false)
        val sec = securityOf(t.url)
        siteIcon.setImageResource(when (sec) {
            Security.START -> R.drawable.ic_search
            Security.SECURE -> R.drawable.ic_lock
            Security.LOCAL -> R.drawable.ic_info
            Security.INSECURE, Security.WARNING -> R.drawable.ic_warning
        })
        siteIcon.imageTintList = ColorStateList.valueOf(color(
            if (sec == Security.INSECURE || sec == Security.WARNING) R.color.warn else R.color.icon))
        notSecure.visibility = if (sec == Security.INSECURE && !urlBar.hasFocus()) View.VISIBLE else View.GONE
        val url = t.url
        val starred = url != null && store.isBookmarked(url)
        btnStar.setImageResource(if (starred) R.drawable.ic_star_filled else R.drawable.ic_star)
        btnStar.imageTintList = ColorStateList.valueOf(color(if (starred) R.color.accent else R.color.icon))
        btnStar.visibility = if (url != null && url.startsWith("http") && Uri.parse(url).host != InternalPages.HOST) View.VISIBLE else View.GONE
    }

    private fun showProgress(p: Int) {
        progress.animate().cancel()
        if (p >= 100) {
            progress.animate().scaleX(1f).setDuration(150).withEndAction {
                progress.animate().alpha(0f).setDuration(350).start()
            }.start()
        } else {
            if (progress.alpha < 1f) { progress.alpha = 1f; if (p <= 10) progress.scaleX = 0f }
            progress.animate().scaleX(p / 100f).setDuration(220).start()
        }
    }

    private fun updateTabCount() {
        tabCount.text = if (tabs.size > 99) ":D" else tabs.size.toString()
        renderTabStrip()
    }

    private fun focusUrlBar() {
        urlBar.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(urlBar, 0)
    }

    /** Address bar suggestions from bookmarks and history. */
    inner class SuggestionAdapter : BaseAdapter(), Filterable {
        var items: List<Pair<Entry, Boolean>> = emptyList()  // entry, isBookmark

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val (e, isBookmark) = items[position]
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            row.addView(ImageView(this@MainActivity).apply {
                setImageResource(if (isBookmark) R.drawable.ic_star_filled else R.drawable.ic_history)
                imageTintList = ColorStateList.valueOf(color(if (isBookmark) R.color.accent else R.color.text_dim))
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            row.addView(twoLine(e.title.ifBlank { displayPlain(e.url) }, displayPlain(e.url)),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
            return row
        }

        override fun getFilter(): Filter = object : Filter() {
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val q = constraint?.toString()?.trim()?.lowercase() ?: ""
                val out = mutableListOf<Pair<Entry, Boolean>>()
                if (q.isNotEmpty()) {
                    val matches: (Entry) -> Boolean = { e -> e.url.lowercase().contains(q) || e.title.lowercase().contains(q) }
                    val rank: (Entry) -> Int = { e -> if (displayPlain(e.url).lowercase().startsWith(q)) 0 else 1 }
                    store.bookmarks().filter(matches).sortedBy(rank).forEach { out.add(it to true) }
                    val seen = out.map { it.first.url }.toHashSet()
                    store.history().filter { it.url !in seen && matches(it) }.sortedBy(rank).take(10).forEach { out.add(it to false) }
                }
                return FilterResults().apply { values = out.take(8); count = minOf(out.size, 8) }
            }

            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                items = (results?.values as? List<Pair<Entry, Boolean>>) ?: emptyList()
                notifyDataSetChanged()
            }

            override fun convertResultToString(resultValue: Any?): CharSequence =
                (resultValue as? Pair<*, *>)?.let { (it.first as Entry).url } ?: ""
        }
    }

    // ================================================================== menu

    private fun showMenu(anchor: View) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(8).toFloat()
            setCardBackgroundColor(color(R.color.surface))
            strokeColor = color(R.color.divider)
            strokeWidth = dp(1)
            addView(list)
        }
        val frame = FrameLayout(this).apply { setPadding(dp(10), dp(4), dp(10), dp(14)); addView(card) }
        val popup = PopupWindow(frame, dp(320), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        fun item(icon: Int, label: String, action: () -> Unit) {
            list.addView(menuRow(icon, label, null) { popup.dismiss(); action() })
        }
        fun toggle(icon: Int, label: String, checked: Boolean, action: (Boolean) -> Unit) {
            list.addView(menuRow(icon, label, checked) { on -> action(on) })
        }
        fun divider() = list.addView(View(this).apply { setBackgroundColor(color(R.color.divider)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(dp(16), dp(6), dp(16), dp(6)) })

        item(R.drawable.ic_add, "New tab") { openNewTab() }
        item(R.drawable.ic_star, "Bookmarks") { showEntries(bookmarks = true) }
        item(R.drawable.ic_history, "History") { showEntries(bookmarks = false) }
        item(R.drawable.ic_download, "Downloads") {
            try { startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) } catch (e: Exception) { toast("No downloads app found") }
        }
        divider()
        item(R.drawable.ic_search, "Find in page") { openFind() }
        item(R.drawable.ic_share, "Share page") { tab.url?.takeIf { it.startsWith("http") }?.let { shareText(it, tab.title) } }
        item(R.drawable.ic_open_in, "Open in another app") { tab.url?.takeIf { it.startsWith("http") }?.let {
            try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(it)), "Open with")) }
            catch (e: Exception) { toast("No app found") } } }
        toggle(R.drawable.ic_desktop, "Desktop site", tab.uaMode == 1) { on -> popup.dismiss(); setUaMode(if (on) 1 else 0) }
        toggle(R.drawable.ic_phone, "Mobile site", tab.uaMode == 2) { on -> popup.dismiss(); setUaMode(if (on) 2 else 0) }
        if (store.devTools) {
            divider()
            item(R.drawable.ic_inspect, "Inspect element") { startInspect() }
            item(R.drawable.ic_log, "Page log (${tab.log.size})") { diagnosePage() }
        }
        divider()
        item(R.drawable.ic_settings, "Settings") { showSettings() }

        popup.elevation = dp(8).toFloat()
        popup.showAsDropDown(anchor, 0, 0, Gravity.END)
    }

    private fun menuRow(icon: Int, label: String, checked: Boolean?, onClick: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(50)
            setPadding(dp(20), 0, dp(16), 0)
            background = ContextCompat.getDrawable(context, selectableBg())
            isClickable = true
        }
        row.addView(ImageView(this).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(22), dp(22)))
        row.addView(TextView(this).apply {
            text = label; textSize = 16f; setTextColor(color(R.color.text))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(18) })
        if (checked != null) {
            val sw = MaterialSwitch(this).apply { isChecked = checked; isClickable = false; isFocusable = false }
            row.addView(sw)
            row.setOnClickListener { sw.isChecked = !sw.isChecked; onClick(sw.isChecked) }
        } else row.setOnClickListener { onClick(true) }
        return row
    }

    private fun selectableBg(): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return tv.resourceId
    }

    // ================================================================== sheets

    private fun sheet(content: View): BottomSheetDialog {
        val d = BottomSheetDialog(this)
        val scroll = androidx.core.widget.NestedScrollView(this).apply { addView(content) }
        d.setContentView(scroll)
        d.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        d.behavior.skipCollapsed = true
        return d
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), dp(28))
    }

    private fun heading(text: String, size: Float = 22f) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color(R.color.text))
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun dimText(text: String) = TextView(this).apply {
        this.text = text; textSize = 14f; setTextColor(color(R.color.text_dim)); setLineSpacing(0f, 1.2f)
    }

    private fun twoLine(title: String, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply {
            text = title; textSize = 15f; setTextColor(color(R.color.text)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(context).apply {
            text = sub; textSize = 13f; setTextColor(color(R.color.text_dim)); maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        })
    }

    private fun switchRow(title: String, sub: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(color(R.color.text)) })
        if (sub != null) texts.addView(dimText(sub).apply { setPadding(0, dp(2), dp(12), 0) })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = MaterialSwitch(this).apply { isChecked = checked; isEnabled = enabled }
        sw.setOnCheckedChangeListener { _, on -> onChange(on) }
        row.addView(sw)
        if (enabled) row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(color(R.color.divider))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(0, dp(12), 0, dp(12)) }
    }

    private fun showSiteInfo() {
        val t = tab
        val url = t.url ?: return
        val sec = securityOf(url)
        if (sec == Security.START) { focusUrlBar(); return }
        val target = fullUrl(url)
        val host = Uri.parse(target).host ?: return
        val col = column()

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val iconView = ImageView(this)
        val bmp = t.icon ?: loadIcon(host)
        if (bmp != null && sec != Security.WARNING) iconView.setImageBitmap(bmp) else iconView.setImageResource(R.drawable.ic_info)
        head.addView(iconView, LinearLayout.LayoutParams(dp(28), dp(28)))
        head.addView(heading(host.removePrefix("www."), 20f).apply { setPadding(dp(14), dp(12), 0, dp(12)) })
        col.addView(head)

        val (statusIcon, statusTitle, statusText) = when (sec) {
            Security.SECURE -> Triple(R.drawable.ic_lock, "Connection is secure",
                "What you send to this site, like passwords and card details, is encrypted.")
            Security.INSECURE -> Triple(R.drawable.ic_warning, "Not secure",
                "This site doesn't use encryption. Don't enter passwords or card details here.")
            Security.LOCAL -> Triple(R.drawable.ic_info, "Local network",
                "This page is on your own network or a local address, so Nordlys doesn't require HTTPS.")
            else -> Triple(R.drawable.ic_warning, "Page not opened",
                "Nordlys stopped this page. The message on the page explains why.")
        }
        val status = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        status.addView(ImageView(this).apply {
            setImageResource(statusIcon)
            imageTintList = ColorStateList.valueOf(color(if (sec == Security.SECURE) R.color.accent
                else if (sec == Security.LOCAL) R.color.icon else R.color.warn))
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { topMargin = dp(2) })
        val statusTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        statusTexts.addView(TextView(this).apply { text = statusTitle; textSize = 16f; setTextColor(color(R.color.text)) })
        statusTexts.addView(dimText(statusText).apply { setPadding(0, dp(4), 0, 0) })
        if (sec == Security.SECURE) {
            t.webView.certificate?.let { c ->
                val by = c.issuedBy?.oName?.ifBlank { c.issuedBy?.cName } ?: "unknown"
                val until = c.validNotAfterDate?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(it) } ?: "unknown"
                statusTexts.addView(dimText("Certificate from $by, valid until $until.").apply { setPadding(0, dp(8), 0, 0) })
            }
        }
        status.addView(statusTexts)
        col.addView(status)

        val dialog = sheet(col)
        if (sec == Security.INSECURE && store.isHttpAllowed(host)) {
            col.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Stop allowing the insecure connection"
                setOnClickListener { store.setHttpAllowed(host, false); dialog.dismiss(); navigate(t, target) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        }

        if (sec != Security.WARNING) {
            col.addView(divider())
            val blockedNow = t.blocked.get()
            val sub = when {
                !store.adBlock -> "Turned off for all sites in Settings"
                store.isAdBlockOffFor(host) -> "Off for this site"
                blockedNow == 1 -> "1 ad or tracker blocked on this page"
                else -> "$blockedNow ads and trackers blocked on this page"
            }
            col.addView(switchRow("Block ads and trackers on this site", sub,
                store.adBlock && !store.isAdBlockOffFor(host), enabled = store.adBlock) { on ->
                store.setAdBlockOffFor(host, !on); dialog.dismiss(); t.webView.reload()
            })
            col.addView(dimText(if (store.blockThirdPartyCookies) "Third-party cookies are blocked. You can change this in Settings."
                else "Third-party cookies are allowed. You can change this in Settings."))
        }
        dialog.show()
    }

    private fun showSettings() {
        val col = column()
        col.addView(heading("Settings"))

        col.addView(TextView(this).apply { text = "Search engine"; textSize = 16f; setTextColor(color(R.color.text)); setPadding(0, dp(8), 0, dp(4)) })
        val group = RadioGroup(this)
        SearchEngine.values().forEach { e ->
            group.addView(MaterialRadioButton(this).apply {
                id = View.generateViewId(); text = e.label; textSize = 15f; isChecked = e == store.engine
                setOnCheckedChangeListener { _, on -> if (on) store.engine = e }
            })
        }
        col.addView(group)
        col.addView(divider())

        col.addView(switchRow("Block ads and trackers", "Blocks the biggest ad and tracking networks. Turn it off for a single site from the icon in the address bar.", store.adBlock) {
            store.adBlock = it; tab.webView.reload()
        })
        col.addView(switchRow("Block third-party cookies", "Stops sites from following you across other sites. A few embedded logins and comment boxes need these.", store.blockThirdPartyCookies) { on ->
            store.blockThirdPartyCookies = on
            tabs.forEach { CookieManager.getInstance().setAcceptThirdPartyCookies(it.webView, !on) }
        })
        col.addView(switchRow("Always use secure connections", "Upgrades sites to HTTPS and warns you before opening one that doesn't support it.", store.httpsFirst) {
            store.httpsFirst = it
        })
        col.addView(switchRow("Dark websites in dark mode", "Darkens sites without their own dark theme when the tablet is in dark mode.", store.darkPages) { on ->
            store.darkPages = on
            tabs.forEach { applyDarkPages(it.webView) }
        })
        col.addView(switchRow("Developer tools", "Adds Inspect element and Page log to the menu, for finding out why a button or page doesn't work. Applies to tabs you open afterwards.", store.devTools) {
            store.devTools = it
        })
        col.addView(divider())
        val dialog = sheet(col)
        col.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Clear browsing data"
            setOnClickListener { dialog.dismiss(); confirmClearData() }
        })
        val engineVersion = WebViewCompat.getCurrentWebViewPackage(this)?.versionName ?: "unknown"
        val appVersion = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }
        col.addView(dimText("Nordlys $appVersion, running on Android System WebView $engineVersion.").apply { setPadding(0, dp(20), 0, 0) })
        dialog.show()
    }

    private fun applyDarkPages(wv: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, store.darkPages)
        }
    }

    private fun showEntries(bookmarks: Boolean) {
        val col = column()
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(heading(if (bookmarks) "Bookmarks" else "History"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(header)

        val all = (if (bookmarks) store.bookmarks().reversed() else store.history()).toMutableList()
        if (all.isEmpty()) {
            col.addView(dimText(if (bookmarks) "No bookmarks yet. Tap the star in the address bar to save the page you're on."
                else "Sites you visit will show up here."))
            sheet(col).show(); return
        }
        val search = EditText(this).apply {
            hint = if (bookmarks) "Search bookmarks" else "Search history"
            setSingleLine(); textSize = 16f
            background = ContextCompat.getDrawable(context, R.drawable.pill)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })

        var shown = all.toList()
        lateinit var dialog: BottomSheetDialog
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val e = shown[position]
                val host = Uri.parse(e.url).host ?: ""
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(10), 0, dp(10))
                }
                row.addView(siteBadge(host), LinearLayout.LayoutParams(dp(36), dp(36)))
                row.addView(twoLine(e.title.ifBlank { host }, displayPlain(e.url)),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
                row.addView(ImageButton(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_delete); background = null; isFocusable = false
                    contentDescription = "Remove"
                    setOnClickListener {
                        if (bookmarks) store.removeBookmark(e.url) else store.removeHistory(e.url)
                        all.remove(e); shown = shown.filter { it !== e }
                        notifyDataSetChanged(); updateChrome()
                    }
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                return row
            }
        }
        val list = ListView(this).apply {
            this.adapter = adapter
            divider = null
            isNestedScrollingEnabled = true
        }
        col.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.6).toInt()))
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s.toString().trim().lowercase()
                shown = if (q.isEmpty()) all.toList() else all.filter { it.url.lowercase().contains(q) || it.title.lowercase().contains(q) }
                adapter.notifyDataSetChanged()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        if (!bookmarks) {
            header.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Clear all"
                setOnClickListener {
                    MaterialAlertDialogBuilder(this@MainActivity).setTitle("Clear all history?")
                        .setPositiveButton("Clear") { _, _ -> store.clearHistory(); dialog.dismiss(); toast("History cleared") }
                        .setNegativeButton("Cancel", null).show()
                }
            })
        }
        dialog = BottomSheetDialog(this)
        dialog.setContentView(col)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        list.setOnItemClickListener { _, _, pos, _ -> dialog.dismiss(); navigate(tab, shown[pos].url) }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val e = shown[pos]
            val options = arrayOf("Open in new tab", "Copy link", "Share link")
            MaterialAlertDialogBuilder(this).setTitle(e.title.ifBlank { e.url }).setItems(options) { _, which ->
                when (which) {
                    0 -> { dialog.dismiss(); addTab(e.url) }
                    1 -> copy(e.url)
                    2 -> shareText(e.url, e.title)
                }
            }.show()
            true
        }
        dialog.show()
    }

    /** Saved favicon, or the site's first letter in a circle. */
    private fun siteBadge(host: String): View {
        val bmp = loadIcon(host)
        if (bmp != null) return FrameLayout(this).apply {
            background = ContextCompat.getDrawable(context, R.drawable.letter_circle)
            addView(ImageView(context).apply { setImageBitmap(bmp) },
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        return TextView(this).apply {
            text = host.removePrefix("www.").take(1).uppercase()
            gravity = Gravity.CENTER; textSize = 15f; setTextColor(color(R.color.text_dim))
            background = ContextCompat.getDrawable(context, R.drawable.letter_circle)
        }
    }

    private fun confirmClearData() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear browsing data?")
            .setMessage("This deletes your history, cookies, cached files and site storage, and signs you out of websites. Bookmarks are kept.")
            .setPositiveButton("Clear data") { _, _ ->
                store.clearHistory()
                store.clearHttpAllowed()
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
                WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
                tabs.forEach { it.webView.clearCache(true); it.webView.clearHistory(); it.webView.clearFormData() }
                toast("Browsing data cleared")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ================================================================== downloads

    private fun confirmDownload(url: String, ua: String?, referer: String?, cd: String?, mime: String?, length: Long) {
        val name = URLUtil.guessFileName(url, cd, mime)
        val size = if (length > 0) Formatter.formatShortFileSize(this, length) else "Unknown size"
        val from = InternalPages.hostOf(url)
        val isApk = name.endsWith(".apk", true) || mime == "application/vnd.android.package-archive"
        val msg = "$size, from $from" + if (isApk) "\n\nThis file can install an app. Only download it if you trust $from." else ""
        MaterialAlertDialogBuilder(this)
            .setTitle("Download $name?")
            .setMessage(msg)
            .setPositiveButton(if (isApk) "Download anyway" else "Download") { _, _ ->
                Downloads.start(this, url, ua, referer, cd, mime)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ================================================================== find in page

    private fun setupFindBar() {
        findText.setOnEditorActionListener { _, _, _ -> tab.webView.findNext(true); hideKeyboard(findText); true }
        findText.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val wv = tabOrNull()?.webView ?: return
                val q = s?.toString() ?: ""
                if (q.isEmpty()) { wv.clearMatches(); findCount.text = "" } else wv.findAllAsync(q)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        findViewById<View>(R.id.findNext).setOnClickListener { tab.webView.findNext(true) }
        findViewById<View>(R.id.findPrev).setOnClickListener { tab.webView.findNext(false) }
        findViewById<View>(R.id.findClose).setOnClickListener { closeFind() }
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

    // ================================================================== bookmarks

    private fun toggleBookmark() {
        val url = tab.url ?: return
        if (!url.startsWith("http")) return
        if (store.isBookmarked(url)) { store.removeBookmark(url); toast("Removed from bookmarks") }
        else { store.addBookmark(Entry(tab.title, url)); toast("Added to bookmarks and your start page") }
        updateChrome()
    }

    // ================================================================== long press

    private fun onLongPress(t: Tab): Boolean {
        val r = t.webView.hitTestResult
        val extra = r.extra ?: return false
        when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE ->
                if (extra.startsWith("javascript:", ignoreCase = true)) return false else linkMenu(t, extra)
            WebView.HitTestResult.IMAGE_TYPE -> imageMenu(t, extra, null)
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val msg = Handler(Looper.getMainLooper()) { m -> imageMenu(t, extra, m.data.getString("url")); true }.obtainMessage()
                t.webView.requestFocusNodeHref(msg)
            }
            else -> return false
        }
        return true
    }

    private fun linkMenu(t: Tab, url: String) {
        val options = arrayOf("Open in new tab", "Open in background tab", "Copy link", "Share link", "Download link")
        MaterialAlertDialogBuilder(this).setTitle(url).setItems(options) { _, which ->
            when (which) {
                0 -> addTab(url, parent = t)
                1 -> { addTab(url, switch = false, parent = t); toast("Opened in a background tab") }
                2 -> copy(url)
                3 -> shareText(url, null)
                4 -> confirmDownload(url, t.webView.settings.userAgentString, t.url, null, null, -1)
            }
        }.show()
    }

    private fun imageMenu(t: Tab, src: String, link: String?) {
        val options = mutableListOf("Save image", "Open image in new tab", "Copy image link", "Share image link")
        if (!link.isNullOrEmpty() && link != src) options.addAll(listOf("Open link in new tab", "Copy link"))
        MaterialAlertDialogBuilder(this).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Save image" -> Downloads.start(this, src, t.webView.settings.userAgentString, t.url)
                "Open image in new tab" -> addTab(src, parent = t)
                "Copy image link" -> copy(src)
                "Share image link" -> shareText(src, null)
                "Open link in new tab" -> addTab(link!!, parent = t)
                "Copy link" -> copy(link!!)
            }
        }.show()
    }

    // ================================================================== images

    private fun grabImages() {
        val pageUrl = tab.url ?: return
        if (securityOf(pageUrl) == Security.START) { toast("Open a page first, then tap this to see all its images"); return }
        tab.webView.evaluateJavascript(GRAB_JS) { result ->
            val urls = try {
                val arr = JSONArray(JSONArray("[$result]").getString(0))
                (0 until arr.length()).map { arr.getString(it) }
            } catch (e: Exception) { emptyList() }
            if (urls.isEmpty()) { toast("No images found on this page"); return@evaluateJavascript }
            startActivity(Intent(this, GalleryActivity::class.java).apply {
                putStringArrayListExtra(GalleryActivity.EXTRA_URLS, ArrayList(urls.filter { it.length < 4000 }.take(500)))
                putExtra(GalleryActivity.EXTRA_PAGE_URL, pageUrl)
                putExtra(GalleryActivity.EXTRA_USER_AGENT, tab.webView.settings.userAgentString)
            })
        }
    }

    // ================================================================== site modes & diagnostics

    private fun setUaMode(mode: Int) {
        tab.uaMode = mode
        tab.webView.settings.userAgentString = when (mode) {
            1 -> DESKTOP_UA
            2 -> if (mobileUserAgent.contains(" Mobile")) mobileUserAgent else mobileUserAgent.replace(" Safari/", " Mobile Safari/")
            else -> mobileUserAgent
        }
        toast(when (mode) { 1 -> "Showing the desktop site"; 2 -> "Showing the mobile site"; else -> "Showing the default site" })
        tab.webView.reload()
    }

    inner class DiagBridge(private val t: Tab) {
        @JavascriptInterface fun log(type: String, msg: String) { t.addLog("JS ${type.uppercase()}  $msg") }
        @JavascriptInterface fun inspect(report: String) {
            // Only show a report the user asked for; a page can't pop dialogs on its own
            if (!t.inspectRequested) return
            t.inspectRequested = false
            runOnUiThread { showText("Inspect element", report) }
        }
    }

    private fun startInspect() {
        if (!store.devTools) return
        tab.inspectRequested = true
        tab.webView.evaluateJavascript(DIAG_JS, null) // make sure it's present (no-op if already injected)
        tab.webView.evaluateJavascript("window.__sbdInspect && window.__sbdInspect()", null)
        toast("Tap the element you want to inspect")
    }

    private fun diagnosePage() {
        val pkg = WebViewCompat.getCurrentWebViewPackage(this)
        val appVersion = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        val head = buildString {
            appendLine("NORDLYS PAGE LOG  (app $appVersion)")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}")
            appendLine("WebView: ${pkg?.packageName} ${pkg?.versionName}")
            appendLine("Screen: ${resources.configuration.screenWidthDp}x${resources.configuration.screenHeightDp} dp")
            appendLine("Site mode: " + when (tab.uaMode) { 1 -> "desktop"; 2 -> "forced mobile"; else -> "default" })
            appendLine("Ad blocking: ${if (store.adBlock && !store.isAdBlockOffFor(tab.pageHost)) "on" else "off"} (${tab.blocked.get()} requests blocked on this page)")
            appendLine("Third-party cookies: ${if (store.blockThirdPartyCookies) "blocked" else "allowed"}")
            appendLine("URL: ${tab.url}")
            appendLine("User agent: ${tab.webView.settings.userAgentString}")
        }
        val js = "(function(){return 'Viewport '+innerWidth+'x'+innerHeight+' css px, dpr '+devicePixelRatio+" +
            "', hover:'+matchMedia('(hover:hover)').matches+', pointer-fine:'+matchMedia('(pointer:fine)').matches+" +
            "', diagnostics script: '+(window.__sbd?'loaded':'MISSING')})()"
        tab.webView.evaluateJavascript(js) { v ->
            val page = try { JSONArray("[$v]").getString(0) } catch (e: Exception) { v }
            val log = tab.log.toList().ifEmpty { listOf("(empty)") }.joinToString("\n")
            showText("Page log", head + page + "\n\nLOG (taps, window.open, requests, errors, blocked):\n" + log)
        }
    }

    private fun showText(title: String, text: String) {
        val tv = TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(android.widget.ScrollView(this).apply { setPadding(dp(20), 0, dp(20), 0); addView(tv) })
            .setPositiveButton("Close", null)
            .setNeutralButton("Copy") { _, _ -> copy(text) }
            .setNegativeButton("Share") { _, _ -> shareText(text, title) }
            .show()
    }

    /** Bundled copy for jQuery 3.x CDN requests, so pages work even when the CDN is unreachable or blocked. */
    private fun localLibrary(url: String): String? = if (JQUERY_CDN.containsMatchIn(url)) "jquery-3.7.1.min.js" else null

    // ================================================================== keyboard shortcuts

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val handled = when {
                event.isCtrlPressed -> when (event.keyCode) {
                    KeyEvent.KEYCODE_T -> { openNewTab(); true }
                    KeyEvent.KEYCODE_W -> { closeTab(current); true }
                    KeyEvent.KEYCODE_L -> { focusUrlBar(); true }
                    KeyEvent.KEYCODE_F -> { openFind(); true }
                    KeyEvent.KEYCODE_R -> { reload(); true }
                    KeyEvent.KEYCODE_D -> { toggleBookmark(); true }
                    KeyEvent.KEYCODE_TAB -> {
                        if (tabs.size > 1) switchTo((current + if (event.isShiftPressed) tabs.size - 1 else 1) % tabs.size); true
                    }
                    else -> false
                }
                event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> { goBack(tab); true }
                event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> { if (tab.webView.canGoForward()) tab.webView.goForward(); true }
                event.keyCode == KeyEvent.KEYCODE_F5 -> { reload(); true }
                else -> false
            }
            if (handled) return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ================================================================== helpers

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
        toast("Link copied")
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

    companion object {
        private val JQUERY_CDN = Regex(
            "^https?://(ajax\\.googleapis\\.com/ajax/libs/jquery/3\\.[0-9.]+/jquery(\\.min)?\\.js" +
            "|code\\.jquery\\.com/jquery-3\\.[0-9.]+(\\.min)?\\.js" +
            "|cdnjs\\.cloudflare\\.com/ajax/libs/jquery/3\\.[0-9.]+/jquery(\\.min)?\\.js" +
            "|cdn\\.jsdelivr\\.net/npm/jquery@3[0-9.]*/dist/jquery(\\.min)?\\.js)(\\?.*)?$")
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
