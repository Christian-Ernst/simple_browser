package no.ernst.browser

import android.net.Uri
import java.util.Locale

/** HTML for the browser's own pages: start page, insecure-site warning, error pages. */
object InternalPages {
    const val HOST = "start.simplebrowser.local"
    const val BASE = "https://$HOST/"
    const val ACTION_SCHEME = "simplebrowser"

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    fun insecureUrl(target: String) = BASE + "insecure?url=" + Uri.encode(target)
    fun errorUrl(target: String, desc: String) = BASE + "error?url=" + Uri.encode(target) + "&desc=" + Uri.encode(desc)
    fun certUrl(target: String, reason: String) = BASE + "cert?url=" + Uri.encode(target) + "&reason=" + Uri.encode(reason)

    private fun action(name: String, target: String) = "$ACTION_SCHEME://$name?url=" + Uri.encode(target)

    /** Night sky, aurora and horizon, shared by every internal page. */
    private val SKY = """
<div class="sky" aria-hidden="true">
  <svg class="aurora" viewBox="0 0 1200 400" preserveAspectRatio="none">
    <defs>
      <linearGradient id="a1" x1="0" x2="1"><stop offset="0" stop-color="#46E0A0"/><stop offset=".55" stop-color="#9A86FF"/><stop offset="1" stop-color="#FF7EB6"/></linearGradient>
      <linearGradient id="a2" x1="0" x2="1"><stop offset="0" stop-color="#2BC4D9"/><stop offset="1" stop-color="#46E0A0"/></linearGradient>
      <filter id="soft"><feGaussianBlur stdDeviation="18"/></filter>
    </defs>
    <g filter="url(#soft)">
      <path class="r1" fill="url(#a1)" opacity=".55" d="M-50,210 C200,90 420,260 650,150 C850,60 1000,170 1250,80 L1250,150 C1000,250 860,140 650,230 C420,330 220,170 -50,290 Z"/>
      <path class="r2" fill="url(#a2)" opacity=".35" d="M-50,260 C260,170 480,300 760,210 C960,150 1100,230 1250,170 L1250,210 C1080,280 950,200 760,260 C470,350 250,230 -50,320 Z"/>
    </g>
  </svg>
  <svg class="horizon" viewBox="0 0 1200 60" preserveAspectRatio="none">
    <path d="M0,42 L90,36 L180,40 L260,33 L340,38 L430,30 L520,36 L610,31 L700,37 L790,29 L880,35 L940,33 L946,14 L950,14 L954,33 L1040,37 L1120,32 L1200,36 L1200,60 L0,60 Z"/>
    <circle cx="948" cy="12" r="2.2" class="beam"/>
  </svg>
</div>"""

    private val CSS = """
:root{color-scheme:light dark;--sky:#0E1726;--bg:#EEF2F7;--text:#16202E;--dim:#5C6B7E;--field:#FFFFFF;--line:#D3DBE5;--accent:#0F9D6A;--warn:#C2410C;--tile:#DFE6EF}
@media (prefers-color-scheme:dark){:root{--sky:#22314F;--bg:#0E1726;--text:#E8EEF6;--dim:#8A97A8;--field:#1C2A40;--line:#26354D;--accent:#46E0A0;--warn:#FF9F5A;--tile:#1C2A40}}
*{box-sizing:border-box}
html,body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;-webkit-text-size-adjust:100%}
a{color:inherit}
.sky{position:relative;height:clamp(220px,38vh,380px);background:
  radial-gradient(1px 1px at 12% 22%,#fff9,transparent),radial-gradient(1px 1px at 33% 12%,#fff7,transparent),
  radial-gradient(1.5px 1.5px at 57% 28%,#fffa,transparent),radial-gradient(1px 1px at 71% 9%,#fff8,transparent),
  radial-gradient(1px 1px at 86% 24%,#fff7,transparent),radial-gradient(1px 1px at 92% 6%,#fff6,transparent),
  linear-gradient(#070D18 20%,var(--sky));overflow:hidden}
.aurora{position:absolute;inset:0;width:100%;height:100%}
.r1{animation:drift 38s ease-in-out infinite alternate}
.r2{animation:drift 52s ease-in-out infinite alternate-reverse}
@keyframes drift{from{transform:translateX(-4%)}to{transform:translateX(4%)}}
.horizon{position:absolute;left:0;right:0;bottom:-1px;width:100%;height:60px}
.horizon path{fill:var(--bg)}
.beam{fill:#FFE6A6;animation:blink 4s steps(1) infinite}
@keyframes blink{50%{fill:#FFE6A633}}
@media (prefers-reduced-motion:reduce){.r1,.r2,.beam{animation:none}}
.over{position:absolute;left:0;right:0;bottom:78px;padding:0 6vw;max-width:1100px;margin:0 auto;color:#E8EEF6}
main{max-width:1100px;margin:0 auto;padding:0 6vw 64px}
button,.btn{font:inherit;font-size:16px;border-radius:24px;padding:12px 22px;border:0;cursor:pointer;text-decoration:none;display:inline-block}
.primary{background:var(--accent);color:var(--bg);font-weight:600}
.quiet{background:transparent;color:var(--text);border:1px solid var(--line)}
:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
"""

    private fun page(title: String, extraCss: String, over: String, body: String, script: String = "") = """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title><style>$CSS$extraCss</style></head><body>
${SKY.removeSuffix("</div>")}<div class="over">$over</div></div>
<main>$body</main>
$script
</body></html>"""

    fun startPage(store: Store): String {
        val bookmarks = store.bookmarks()
        val bookmarked = bookmarks.map { it.url }.toSet()
        val recent = store.history().filter { it.url !in bookmarked }.distinctBy { hostOf(it.url) }.take(8)
        val blocked = store.blockedTotal()

        fun icon(url: String, size: String): String {
            val host = hostOf(url)
            val letter = esc(host.removePrefix("www.").take(1).uppercase())
            return "<span class=\"ic $size\"><img src=\"/icon?host=${esc(Uri.encode(host))}\" alt=\"\" " +
                "onerror=\"this.remove()\"><b>$letter</b></span>"
        }
        val tiles = bookmarks.joinToString("") {
            val host = hostOf(it.url).removePrefix("www.")
            "<a class=\"tile\" href=\"${esc(it.url)}\">${icon(it.url, "big")}<span>${esc(it.title.ifBlank { host })}</span></a>"
        }
        val recentHtml = recent.joinToString("") {
            val host = hostOf(it.url).removePrefix("www.")
            "<a class=\"row\" href=\"${esc(it.url)}\">${icon(it.url, "small")}<span class=\"t\">${esc(it.title.ifBlank { host })}</span><span class=\"h\">${esc(host)}</span></a>"
        }
        val blockedLine = if (blocked > 0)
            "<p class=\"stat\">${String.format(Locale.US, "%,d", blocked).replace(',', '\u00A0')} ads and trackers blocked so far</p>" else ""

        val css = """
.clock{font-size:clamp(64px,11vw,132px);font-weight:200;letter-spacing:-.04em;line-height:.9;font-variant-numeric:tabular-nums}
.date{font-size:18px;opacity:.75;margin-top:10px;font-weight:400}
form{display:flex;align-items:center;gap:12px;background:var(--field);border:1px solid var(--line);border-radius:30px;padding:0 8px 0 22px;margin-top:-26px;position:relative;max-width:720px}
form svg{flex:none;opacity:.6}
input{flex:1;border:0;background:transparent;color:var(--text);font:inherit;font-size:18px;padding:16px 0;outline:none;min-width:0}
.stat{color:var(--dim);font-size:14px;margin:14px 0 0 24px}
h2{font-size:17px;font-weight:600;margin:48px 0 16px}
.tiles{display:grid;grid-template-columns:repeat(auto-fill,minmax(108px,1fr));gap:18px 12px}
.tile{display:flex;flex-direction:column;align-items:center;gap:10px;text-decoration:none;padding:6px;border-radius:18px}
.tile span:last-child{font-size:14px;text-align:center;line-height:1.3;max-height:2.6em;overflow:hidden;color:var(--text)}
.ic{position:relative;display:flex;align-items:center;justify-content:center;background:var(--tile);overflow:hidden;flex:none}
.ic img{position:absolute;inset:0;margin:auto;z-index:1;background:var(--tile)}
.ic b{font-weight:600;color:var(--dim)}
.big{width:64px;height:64px;border-radius:20px}.big img{width:34px;height:34px}.big b{font-size:24px}
.small{width:28px;height:28px;border-radius:9px}.small img{width:18px;height:18px}.small b{font-size:13px}
.recent{display:grid;grid-template-columns:repeat(auto-fill,minmax(320px,1fr));gap:4px 32px}
.row{display:flex;align-items:center;gap:14px;padding:10px 6px;text-decoration:none;border-radius:12px;min-width:0}
.row .t{flex:1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.row .h{color:var(--dim);font-size:13px;flex:none;max-width:40%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.empty{color:var(--dim);margin:0}
.tile:active,.row:active{background:var(--tile)}
"""
        val body = """
<form id="f" role="search">
  <svg width="22" height="22" viewBox="0 0 24 24"><path fill="currentColor" d="M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z"/></svg>
  <input id="q" name="q" placeholder="Search ${esc(store.engine.label)} or type an address" autocomplete="off" enterkeyhint="go">
</form>
$blockedLine
<h2>Your places</h2>
${if (tiles.isEmpty()) "<p class=\"empty\">Tap the star in the address bar to pin a site here.</p>" else "<div class=\"tiles\">$tiles</div>"}
${if (recentHtml.isEmpty()) "" else "<h2>Recently visited</h2><div class=\"recent\">$recentHtml</div>"}
"""
        val script = """<script>
var clock=document.getElementById('clock'),date=document.getElementById('date');
function p(n){return (n<10?'0':'')+n}
function tick(){var d=new Date();clock.textContent=p(d.getHours())+':'+p(d.getMinutes());
date.textContent=d.toLocaleDateString('en-GB',{weekday:'long',day:'numeric',month:'long'});}
tick();setInterval(tick,10000);
var prefix=${org.json.JSONObject.quote(store.engine.prefix)};
document.getElementById('f').onsubmit=function(e){e.preventDefault();
 var q=document.getElementById('q').value.trim();if(!q)return;
 if(/^[a-z][a-z0-9+.-]*:\/\//i.test(q))location.href=q;
 else if(q.indexOf(' ')<0&&q.indexOf('.')>0)location.href='https://'+q;
 else location.href=prefix+encodeURIComponent(q);};
</script>"""
        return page("New tab", css,
            "<div class=\"clock\" id=\"clock\"></div><div class=\"date\" id=\"date\"></div>", body, script)
    }

    private val NOTICE_CSS = """
.over h1{font-size:clamp(30px,4.4vw,46px);font-weight:300;letter-spacing:-.02em;margin:0;max-width:22ch;line-height:1.1}
.mark{display:inline-flex;width:44px;height:44px;border-radius:50%;align-items:center;justify-content:center;margin-bottom:16px}
.mark.warn{background:#FF9F5A22;color:#FF9F5A}
.mark.info{background:#9A86FF22;color:#C7BCFF}
main p{font-size:18px;line-height:1.55;max-width:62ch;margin:28px 0 0}
main p.small{font-size:14px;color:var(--dim);margin-top:18px}
.actions{display:flex;flex-wrap:wrap;gap:12px;margin-top:32px}
code{font-size:13px;color:var(--dim)}
"""
    private const val WARN_SVG = "<svg width=\"24\" height=\"24\" viewBox=\"0 0 24 24\"><path fill=\"currentColor\" d=\"M1,21h22L12,2 1,21zM13,18h-2v-2h2v2zM13,14h-2v-4h2v4z\"/></svg>"
    private const val INFO_SVG = "<svg width=\"24\" height=\"24\" viewBox=\"0 0 24 24\"><path fill=\"currentColor\" d=\"M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,17h-2v-6h2v6zM13,9h-2V7h2v2z\"/></svg>"

    fun insecurePage(target: String): String {
        val host = esc(hostOf(target))
        return page("Not secure", NOTICE_CSS,
            "<span class=\"mark warn\">$WARN_SVG</span><h1>$host doesn't offer a secure connection</h1>",
            """<p>Nordlys tried to open this site over an encrypted connection, but the site doesn't support one.
Anything you see or send here, like passwords or card details, can be read or changed by others on the network.</p>
<div class="actions"><a class="btn primary" href="${esc(action("back", target))}">Go back</a>
<a class="btn quiet" href="${esc(action("allow-http", target))}">Continue to $host</a></div>
<p class="small">If you continue, Nordlys remembers the choice for $host. Tap the warning sign in the address bar to undo it.</p>""")
    }

    fun errorPage(target: String, desc: String): String {
        val host = esc(hostOf(target))
        val reason = when {
            "INTERNET_DISCONNECTED" in desc -> "You're offline. Check Wi-Fi or mobile data, then try again."
            "NAME_NOT_RESOLVED" in desc || "NAME_RESOLUTION" in desc -> "The address couldn't be found. Check the spelling, or the site may no longer exist."
            "CONNECTION_REFUSED" in desc -> "The site refused the connection. It may be down, or the address may point to the wrong place."
            "TIMED_OUT" in desc -> "The site took too long to answer. It may be overloaded or down."
            "CONNECTION_RESET" in desc || "CONNECTION_CLOSED" in desc -> "The connection was interrupted. Try again in a moment."
            "ADDRESS_UNREACHABLE" in desc -> "The site's server can't be reached from this network."
            else -> "The site didn't respond the way it should."
        }
        return page("Can't reach $host", NOTICE_CSS,
            "<span class=\"mark info\">$INFO_SVG</span><h1>Can't reach $host</h1>",
            """<p>$reason</p>
<div class="actions"><a class="btn primary" href="${esc(action("retry", target))}">Try again</a>
<a class="btn quiet" href="${esc(action("back", target))}">Go back</a></div>
<p class="small"><code>${esc(desc)}</code></p>""")
    }

    fun certPage(target: String, reason: String): String {
        val host = esc(hostOf(target))
        return page("Connection isn't private", NOTICE_CSS,
            "<span class=\"mark warn\">$WARN_SVG</span><h1>The connection to $host isn't private</h1>",
            """<p>The site's security certificate can't be trusted: ${esc(reason)}. Someone could be pretending to be $host,
so Nordlys didn't open it.</p>
<p>If the site normally works, check that the tablet's date and time are correct, or try again from another network.</p>
<div class="actions"><a class="btn primary" href="${esc(action("back", target))}">Go back</a></div>""")
    }

    fun hostOf(url: String): String = Uri.parse(url).host ?: url
}
