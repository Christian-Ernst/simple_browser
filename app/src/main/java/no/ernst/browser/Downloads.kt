package no.ernst.browser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast

object Downloads {
    /** Saves [url] to the public Downloads folder, with the page's cookies, user agent and referrer. */
    fun start(
        context: Context, url: String, userAgent: String?, referer: String?,
        contentDisposition: String? = null, mimeType: String? = null, quiet: Boolean = false
    ): Boolean {
        if (!url.startsWith("http")) {
            if (!quiet) Toast.makeText(context, "This item can't be downloaded", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                userAgent?.let { addRequestHeader("User-Agent", it) }
                referer?.takeIf { it.startsWith("http") }?.let { addRequestHeader("Referer", it) }
                if (mimeType != null) setMimeType(mimeType)
                setTitle(name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            }
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            if (!quiet) Toast.makeText(context, "Downloading $name", Toast.LENGTH_SHORT).show()
            true
        } catch (e: Exception) {
            if (!quiet) Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
            false
        }
    }
}
