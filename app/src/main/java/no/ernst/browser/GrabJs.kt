package no.ernst.browser

// Collects every image URL on the page (img incl. lazy attrs + largest srcset, picture sources,
// links to image files, CSS backgrounds, og:image). Skips icons and tracking pixels.
val GRAB_JS = """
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
