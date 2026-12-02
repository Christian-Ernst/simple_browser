package no.ernst.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Entry(val title: String, val url: String)

enum class SearchEngine(val label: String, val prefix: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    GOOGLE("Google", "https://www.google.com/search?q="),
    BRAVE("Brave Search", "https://search.brave.com/search?q="),
    STARTPAGE("Startpage", "https://www.startpage.com/do/search?q="),
    BING("Bing", "https://www.bing.com/search?q=")
}

/**
 * Bookmarks, history, open tabs and settings. Kept in memory and written through to
 * SharedPreferences; all methods are synchronized because the WebView reads some of
 * this from its network thread.
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)

    private val bookmarks: MutableList<Entry> = readList("bookmarks")
    private val history: MutableList<Entry> = readList("history")
    private val httpAllowed: MutableSet<String> = prefs.getStringSet("http_allowed", emptySet())!!.toHashSet()
    private val adBlockOff: MutableSet<String> = prefs.getStringSet("adblock_off", emptySet())!!.toHashSet()

    // ---- settings ----
    @Volatile var adBlock = prefs.getBoolean("adblock", true)
        set(v) { field = v; prefs.edit().putBoolean("adblock", v).apply() }
    @Volatile var httpsFirst = prefs.getBoolean("https_first", true)
        set(v) { field = v; prefs.edit().putBoolean("https_first", v).apply() }
    @Volatile var blockThirdPartyCookies = prefs.getBoolean("block_3p_cookies", true)
        set(v) { field = v; prefs.edit().putBoolean("block_3p_cookies", v).apply() }
    @Volatile var darkPages = prefs.getBoolean("dark_pages", true)
        set(v) { field = v; prefs.edit().putBoolean("dark_pages", v).apply() }
    @Volatile var devTools = prefs.getBoolean("dev_tools", true)
        set(v) { field = v; prefs.edit().putBoolean("dev_tools", v).apply() }
    @Volatile var engine: SearchEngine = SearchEngine.values().firstOrNull { it.name == prefs.getString("engine", null) }
        ?: SearchEngine.DUCKDUCKGO
        set(v) { field = v; prefs.edit().putString("engine", v.name).apply() }

    // ---- bookmarks ----
    @Synchronized fun bookmarks(): List<Entry> = bookmarks.toList()
    @Synchronized fun isBookmarked(url: String) = bookmarks.any { it.url == url }
    @Synchronized fun addBookmark(e: Entry) {
        bookmarks.removeAll { it.url == e.url }; bookmarks.add(e); writeList("bookmarks", bookmarks)
    }
    @Synchronized fun removeBookmark(url: String) {
        bookmarks.removeAll { it.url == url }; writeList("bookmarks", bookmarks)
    }

    // ---- history (newest first) ----
    @Synchronized fun history(): List<Entry> = history.toList()
    @Synchronized fun addHistory(e: Entry) {
        if (!e.url.startsWith("http")) return
        history.removeAll { it.url == e.url }
        history.add(0, e)
        while (history.size > 1000) history.removeAt(history.size - 1)
        writeList("history", history)
    }
    @Synchronized fun removeHistory(url: String) { history.removeAll { it.url == url }; writeList("history", history) }
    @Synchronized fun clearHistory() { history.clear(); writeList("history", history) }

    // ---- per-site exceptions ----
    @Synchronized fun isHttpAllowed(host: String?) = host != null && host.lowercase() in httpAllowed
    @Synchronized fun setHttpAllowed(host: String, allowed: Boolean) {
        if (allowed) httpAllowed.add(host.lowercase()) else httpAllowed.remove(host.lowercase())
        prefs.edit().putStringSet("http_allowed", HashSet(httpAllowed)).apply()
    }
    @Synchronized fun clearHttpAllowed() { httpAllowed.clear(); prefs.edit().remove("http_allowed").apply() }

    @Synchronized fun isAdBlockOffFor(host: String?) = host != null && host.lowercase().removePrefix("www.") in adBlockOff
    @Synchronized fun setAdBlockOffFor(host: String, off: Boolean) {
        val h = host.lowercase().removePrefix("www.")
        if (off) adBlockOff.add(h) else adBlockOff.remove(h)
        prefs.edit().putStringSet("adblock_off", HashSet(adBlockOff)).apply()
    }

    // ---- stats ----
    @Synchronized fun addBlocked(n: Int) {
        if (n > 0) prefs.edit().putLong("blocked_total", blockedTotal() + n).apply()
    }
    @Synchronized fun blockedTotal(): Long = prefs.getLong("blocked_total", 0)

    // ---- session ----
    fun saveSession(urls: List<String>, current: Int) {
        prefs.edit().putString("session", JSONArray(urls).toString()).putInt("session_current", current).apply()
    }
    fun session(): Pair<List<String>, Int> {
        val arr = try { JSONArray(prefs.getString("session", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map { arr.getString(it) } to prefs.getInt("session_current", 0)
    }

    private fun readList(key: String): MutableList<Entry> {
        val arr = try { JSONArray(prefs.getString(key, "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it); Entry(o.optString("t"), o.optString("u"))
        }.toMutableList()
    }
    private fun writeList(key: String, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.title).put("u", it.url)) }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
