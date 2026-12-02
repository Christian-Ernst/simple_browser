package no.ernst.browser

import android.content.Context

/** Blocks requests to hosts (or subdomains of hosts) in assets/adhosts.txt. */
class AdBlocker(context: Context) {
    private val hosts: Set<String> = context.assets.open("adhosts.txt").bufferedReader().useLines { lines ->
        lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toHashSet()
    }

    fun isBlocked(host: String?): Boolean {
        var h = host?.lowercase() ?: return false
        while (true) {
            if (h in hosts) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false // stop at the registrable domain
            h = h.substring(dot + 1)
        }
    }
}
