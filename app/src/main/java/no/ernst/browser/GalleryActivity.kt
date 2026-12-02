package no.ernst.browser

import android.annotation.SuppressLint
import android.os.Bundle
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
        webView.webViewClient = WebViewClient()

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
  html, body { margin: 0; background: #111; color: #ddd; font-family: sans-serif; }
  #bar { position: sticky; top: 0; z-index: 2; background: #111; padding: 10px 12px; font-size: 15px; }
  #grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(180px, 1fr)); gap: 4px; padding: 4px; }
  #grid img { width: 100%; height: 180px; object-fit: cover; background: #222; display: block; }
  #grid .gone { display: none; }
  #viewer { display: none; position: fixed; inset: 0; background: #000; z-index: 5;
            overflow-x: auto; overflow-y: hidden; scroll-snap-type: x mandatory; white-space: nowrap; }
  #viewer.open { display: block; }
  .slide { display: inline-flex; width: 100vw; height: 100vh; scroll-snap-align: center;
           align-items: center; justify-content: center; vertical-align: top; }
  .slide img { max-width: 100vw; max-height: 100vh; object-fit: contain; }
  #count { position: fixed; top: 10px; right: 14px; z-index: 6; background: rgba(0,0,0,.6);
           padding: 4px 10px; border-radius: 12px; display: none; }
  #viewer.open ~ #count { display: block; }
</style></head>
<body>
<div id="bar"></div>
<div id="grid"></div>
<div id="viewer"></div>
<div id="count"></div>
<script>
  var urls = __URLS__;
  var grid = document.getElementById('grid'), viewer = document.getElementById('viewer');
  var bar = document.getElementById('bar'), count = document.getElementById('count');
  var loaded = 0, failed = 0, shown = [];

  function updateBar() {
    bar.textContent = (urls.length - failed) + ' images' + (failed ? ' (' + failed + ' failed to load)' : '') +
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
    shown = Array.prototype.filter.call(grid.children, function (i) { return !i.classList.contains('gone'); })
                     .map(function (i) { return i.src; });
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
