package no.ernst.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Entry(val title: String, val url: String)

/** Small SharedPreferences-backed store for bookmarks, history, open tabs and settings. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)

    // ---- bookmarks ----
    fun bookmarks(): MutableList<Entry> = readList("bookmarks")
    fun isBookmarked(url: String) = bookmarks().any { it.url == url }
    fun addBookmark(e: Entry) {
        val list = bookmarks().filterNot { it.url == e.url }.toMutableList()
        list.add(e); writeList("bookmarks", list)
    }
    fun removeBookmark(url: String) = writeList("bookmarks", bookmarks().filterNot { it.url == url })

    // ---- history (newest first, capped) ----
    fun history(): MutableList<Entry> = readList("history")
    fun addHistory(e: Entry) {
        if (!e.url.startsWith("http")) return
        val list = history()
        if (list.firstOrNull()?.url == e.url) { list[0] = e } else list.add(0, e)
        writeList("history", list.take(500))
    }
    fun clearHistory() = writeList("history", emptyList())

    // ---- session ----
    fun saveSession(urls: List<String>, current: Int) {
        prefs.edit().putString("session", JSONArray(urls).toString()).putInt("session_current", current).apply()
    }
    fun session(): Pair<List<String>, Int> {
        val arr = JSONArray(prefs.getString("session", "[]"))
        return (0 until arr.length()).map { arr.getString(it) } to prefs.getInt("session_current", 0)
    }

    // ---- settings ----
    var adBlock: Boolean
        get() = prefs.getBoolean("adblock", true)
        set(v) { prefs.edit().putBoolean("adblock", v).apply() }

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
