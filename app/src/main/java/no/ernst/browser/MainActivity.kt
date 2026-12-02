package no.ernst.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var btnDesktop: Button

    private var desktopMode = false
    private var mobileUserAgent: String = ""

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        btnDesktop = findViewById(R.id.btnDesktop)

        with(webView.settings) {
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
            setSupportMultipleWindows(false) // target=_blank opens in the same view
        }
        mobileUserAgent = webView.settings.userAgentString
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data" || scheme == "blob") {
                    return false
                }
                // intent://, mailto:, tel:, market:// etc. -> hand to the system
                try {
                    val intent = if (scheme == "intent") {
                        Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                    } else {
                        Intent(Intent.ACTION_VIEW, uri)
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "No app can open this link", Toast.LENGTH_SHORT).show()
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!urlBar.hasFocus()) urlBar.setText(url)
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!urlBar.hasFocus()) urlBar.setText(url)
                progress.visibility = View.GONE
                CookieManager.getInstance().flush()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden(); return
                }
                customView = view
                customViewCallback = callback
                (window.decorView as FrameLayout).addView(
                    view, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }

        webView.setDownloadListener { url, _, _, _, _ ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, "Can't download this here", Toast.LENGTH_SHORT).show()
            }
        }

        urlBar.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                load(urlBar.text.toString())
                true
            } else false
        }

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        findViewById<ImageButton>(R.id.btnForward).setOnClickListener { if (webView.canGoForward()) webView.goForward() }
        findViewById<ImageButton>(R.id.btnReload).setOnClickListener { webView.reload() }
        findViewById<Button>(R.id.btnImages).setOnClickListener { grabImages() }
        btnDesktop.setOnClickListener { toggleDesktop() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        val incoming = intent?.data?.toString()
        when {
            savedInstanceState != null -> webView.restoreState(savedInstanceState)
            incoming != null -> load(incoming)
            else -> load("https://duckduckgo.com")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.toString()?.let { load(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    private fun load(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            !text.contains(' ') && text.contains('.') -> "https://$text"
            else -> "https://duckduckgo.com/?q=" + Uri.encode(text)
        }
        webView.loadUrl(url)
        urlBar.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
        webView.requestFocus()
    }

    private fun toggleDesktop() {
        desktopMode = !desktopMode
        webView.settings.userAgentString = if (desktopMode) {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        } else {
            mobileUserAgent
        }
        btnDesktop.text = if (desktopMode) "Desktop" else "Mobile"
        webView.reload()
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        (window.decorView as FrameLayout).removeView(view)
        customView = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    private fun grabImages() {
        webView.evaluateJavascript(GRAB_JS) { result ->
            val urls = try {
                // evaluateJavascript returns a JSON-encoded string of our JSON array
                val inner = JSONArray("[$result]").getString(0)
                val arr = JSONArray(inner)
                (0 until arr.length()).map { arr.getString(it) }
            } catch (e: Exception) {
                emptyList()
            }
            if (urls.isEmpty()) {
                Toast.makeText(this, "No images found on this page", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val intent = Intent(this, GalleryActivity::class.java)
            intent.putStringArrayListExtra(GalleryActivity.EXTRA_URLS, ArrayList(urls.filter { it.length < 4000 }.take(500)))
            intent.putExtra(GalleryActivity.EXTRA_PAGE_URL, webView.url ?: "about:blank")
            intent.putExtra(GalleryActivity.EXTRA_USER_AGENT, webView.settings.userAgentString)
            startActivity(intent)
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        // Collects every image URL it can find: <img> (incl. lazy-load attributes and the
        // largest srcset candidate), <picture><source>, links pointing straight at image
        // files, CSS background images and og:image. Skips tiny icons and tracking pixels.
        private val GRAB_JS = """
            (function () {
              var out = [], seen = {};
              function abs(u) { try { return new URL(u, document.baseURI).href; } catch (e) { return null; } }
              function add(u) {
                if (!u) return;
                u = String(u).trim();
                if (!u || u.indexOf('data:image/svg') === 0) return;
                if (u.indexOf('data:') === 0 && u.length < 2000) return; // lazy-load placeholders
                var a = u.indexOf('data:') === 0 ? u : abs(u);
                if (a && !seen[a]) { seen[a] = 1; out.push(a); }
              }
              function bestFromSrcset(s) {
                if (!s) return null;
                var best = null, bestW = -1;
                s.split(',').forEach(function (part) {
                  var bits = part.trim().split(/\s+/);
                  if (!bits[0]) return;
                  var w = 1;
                  if (bits[1]) { var n = parseFloat(bits[1]); if (!isNaN(n)) w = n; }
                  if (w > bestW) { bestW = w; best = bits[0]; }
                });
                return best;
              }
              var lazyAttrs = ['data-src','data-original','data-lazy-src','data-full','data-large',
                               'data-zoom-image','data-hi-res','data-highres','data-image','data-url'];
              document.querySelectorAll('a[href]').forEach(function (a) {
                if (/\.(jpe?g|png|gif|webp|avif|bmp)(\?|#|$)/i.test(a.getAttribute('href'))) add(a.getAttribute('href'));
              });
              document.querySelectorAll('img').forEach(function (img) {
                var w = img.naturalWidth || img.width, h = img.naturalHeight || img.height;
                if (img.complete && w && h && w < 80 && h < 80) return; // icons, pixels
                add(bestFromSrcset(img.getAttribute('srcset') || img.getAttribute('data-srcset')));
                lazyAttrs.forEach(function (k) { add(img.getAttribute(k)); });
                add(img.currentSrc || img.src);
              });
              document.querySelectorAll('picture source').forEach(function (s) {
                add(bestFromSrcset(s.getAttribute('srcset') || s.getAttribute('data-srcset')));
              });
              var all = document.querySelectorAll('body *');
              for (var i = 0; i < all.length && i < 5000; i++) {
                var bg = getComputedStyle(all[i]).backgroundImage;
                if (bg && bg !== 'none') {
                  var r = all[i].getBoundingClientRect();
                  if (r.width < 80 && r.height < 80) continue;
                  var m, re = /url\(["']?([^"')]+)["']?\)/g;
                  while ((m = re.exec(bg))) add(m[1]);
                }
              }
              document.querySelectorAll('meta[property="og:image"], meta[name="twitter:image"]').forEach(function (m) {
                add(m.getAttribute('content'));
              });
              return JSON.stringify(out);
            })();
        """.trimIndent()
    }
}
