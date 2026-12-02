package no.ernst.browser

import android.annotation.SuppressLint
import android.os.Bundle
import android.content.Intent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray

/**
 * Shows the grabbed images in a WebView: a thumbnail grid, and tapping a thumbnail opens a
 * full-screen, swipeable, pinch-zoomable view. Loaded with the source page as base URL so the
 * images are requested with the same origin/referrer and cookies as on the real page.
 */
class GalleryActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val urls = intent.getStringArrayListExtra(EXTRA_URLS) ?: arrayListOf()
        val pageUrl = intent.getStringExtra(EXTRA_PAGE_URL) ?: "about:blank"
        val userAgent = intent.getStringExtra(EXTRA_USER_AGENT)

        webView = WebView(this)
        setContentView(webView)
        with(webView.settings) {
            javaScriptEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            useWideViewPort = false
            if (userAgent != null) userAgentString = userAgent
        }
        // The gallery page only shows images: block any navigation away from it
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
        }
        with(webView.settings) { allowFileAccess = false; allowContentAccess = false }
        webView.webChromeClient = android.webkit.WebChromeClient() // needed for confirm() dialogs
        webView.addJavascriptInterface(Bridge(pageUrl, userAgent), "Android")

        val json = JSONArray(urls).toString().replace("</", "<\\/")
        val html = HTML.replace("__URLS__", json)
        webView.loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", null)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // If the full-screen viewer is open, close it; otherwise leave the gallery.
                webView.evaluateJavascript("closeViewer()") { r ->
                    if (r != "true") finish()
                }
            }
        })
    }

    /** Called from the gallery page's buttons. */
    inner class Bridge(private val pageUrl: String, private val userAgent: String?) {
        @JavascriptInterface
        fun save(url: String) = runOnUiThread {
            if (url.startsWith("http")) Downloads.start(this@GalleryActivity, url, userAgent, pageUrl)
        }

        @JavascriptInterface
        fun saveAll(json: String) = runOnUiThread {
            val arr = JSONArray(json)
            var ok = 0
            for (i in 0 until arr.length()) {
                val u = arr.getString(i)
                if (u.startsWith("http") && Downloads.start(this@GalleryActivity, u, userAgent, pageUrl, quiet = true)) ok++
            }
            android.widget.Toast.makeText(this@GalleryActivity, "Downloading $ok images to Downloads", android.widget.Toast.LENGTH_LONG).show()
        }

        @JavascriptInterface
        fun share(url: String) = runOnUiThread {
            if (url.startsWith("http")) startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Share image link"))
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URLS = "urls"
        const val EXTRA_PAGE_URL = "page_url"
        const val EXTRA_USER_AGENT = "user_agent"

        private val HTML = """
<!DOCTYPE html>
<html><head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  html, body { margin: 0; background: #0E1726; color: #E8EEF6; font-family: system-ui, sans-serif; }
  #bar { position: sticky; top: 0; z-index: 2; background: #0E1726ee; padding: 14px 20px; font-size: 16px; }
  #grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 10px; padding: 6px 20px 40px; }
  #grid img { width: 100%; height: 200px; object-fit: cover; background: #1C2A40; display: block; border-radius: 12px; }
  #grid .gone { display: none; }
  #viewer { display: none; position: fixed; inset: 0; background: #070D18; z-index: 5;
            overflow-x: auto; overflow-y: hidden; scroll-snap-type: x mandatory; white-space: nowrap; }
  #viewer.open { display: block; }
  .slide { display: inline-flex; width: 100vw; height: 100vh; scroll-snap-align: center;
           align-items: center; justify-content: center; vertical-align: top; }
  .slide img { max-width: 100vw; max-height: 100vh; object-fit: contain; }
  #count { position: fixed; top: 14px; right: 18px; z-index: 6; background: #0E1726cc;
           padding: 6px 12px; border-radius: 14px; display: none; font-variant-numeric: tabular-nums; }
  #viewer.open ~ #count { display: block; }
  #bar { display: flex; align-items: center; gap: 12px; }
  #bar span { flex: 1; }
  button { background: #1C2A40; color: #E8EEF6; border: 0; border-radius: 22px; padding: 11px 20px; font: inherit; font-size: 15px; }
  #all, #tools button:first-child { background: #46E0A0; color: #06281A; font-weight: 600; }
  #tools { position: fixed; bottom: 18px; left: 0; right: 0; z-index: 6; display: none; justify-content: center; gap: 12px; }
  #viewer.open ~ #tools { display: flex; }
</style></head>
<body>
<div id="bar"></div>
<div id="grid"></div>
<div id="viewer"></div>
<div id="count"></div>
<div id="tools"><button onclick="Android.save(cur())">Save</button><button onclick="Android.share(cur())">Share</button><button onclick="closeViewer()">Close</button></div>
<script>
  var urls = __URLS__;
  var grid = document.getElementById('grid'), viewer = document.getElementById('viewer');
  var bar = document.getElementById('bar'), count = document.getElementById('count');
  var loaded = 0, failed = 0, shown = [];

  bar.innerHTML = '<span></span><button id="all">Save all</button>';
  document.getElementById('all').onclick = function () {
    var list = visible();
    if (confirm('Save ' + list.length + ' images to Downloads?')) Android.saveAll(JSON.stringify(list));
  };
  function visible() {
    return Array.prototype.filter.call(grid.children, function (i) { return !i.classList.contains('gone'); })
                .map(function (i) { return i.src; });
  }
  function cur() { return shown[Math.round(viewer.scrollLeft / window.innerWidth)]; }
  function updateBar() {
    bar.firstChild.textContent = (urls.length - failed) + ' images' + (failed ? ' (' + failed + ' hidden)' : '') +
      ' — tap one to view full size';
  }

  urls.forEach(function (u) {
    var img = document.createElement('img');
    img.loading = 'lazy';
    img.src = u;
    img.onload = function () {
      // Drop tiny images (icons, spacers) once we know their real size
      if (img.naturalWidth < 80 && img.naturalHeight < 80) { img.classList.add('gone'); failed++; updateBar(); }
    };
    img.onerror = function () { img.classList.add('gone'); failed++; updateBar(); };
    img.onclick = function () { openViewer(u); };
    grid.appendChild(img);
  });
  updateBar();

  function openViewer(start) {
    viewer.innerHTML = '';
    shown = visible();
    var idx = Math.max(0, shown.indexOf(start));
    shown.forEach(function (u) {
      var s = document.createElement('div'); s.className = 'slide';
      var im = document.createElement('img'); im.src = u;
      s.appendChild(im); viewer.appendChild(s);
    });
    viewer.classList.add('open');
    viewer.scrollLeft = idx * window.innerWidth;
    updateCount();
  }

  function updateCount() {
    var i = Math.round(viewer.scrollLeft / window.innerWidth) + 1;
    count.textContent = i + ' / ' + shown.length;
  }
  viewer.addEventListener('scroll', updateCount);

  function closeViewer() {
    if (!viewer.classList.contains('open')) return false;
    viewer.classList.remove('open'); viewer.innerHTML = '';
    return true;
  }
</script>
</body></html>
        """.trimIndent()
    }
}
