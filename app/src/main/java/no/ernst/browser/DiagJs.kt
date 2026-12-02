package no.ernst.browser

/*
 * Diagnostics script, injected at document start (before the page's own scripts) when
 * "Diagnostics" is on. It:
 *  - records every addEventListener call, so the inspector can show which JS handlers a button
 *    (or any ancestor, for delegated handlers) actually has, with the start of their source code
 *  - logs window.open results, fetch/XHR requests with status, JS errors, unhandled promise
 *    rejections and every tap (what element received it)
 *  - provides __sbdInspect(): the next tap is swallowed and a full report on the tapped element
 *    is sent to the app instead of triggering the page.
 * Everything is reported through the SBDiag JavaScript interface.
 */
val DIAG_JS = """
(function () {
  if (window.__sbd) return; window.__sbd = true;
  function L(t, m) { try { SBDiag.log(t, String(m).slice(0, 600)); } catch (e) {} }

  var reg = new WeakMap();
  var oAdd = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (type, fn, opt) {
    try {
      var a = reg.get(this); if (!a) { a = []; reg.set(this, a); }
      var src = fn ? (typeof fn === 'function' ? String(fn) : '[object with handleEvent]') : '';
      var cap = opt === true || (opt && opt.capture) ? ' (capture)' : '';
      a.push(type + cap + ': ' + src.replace(/\s+/g, ' ').slice(0, 300));
    } catch (e) {}
    return oAdd.apply(this, arguments);
  };

  var oOpen = window.open;
  window.open = function (u) {
    var w = null, err = null;
    try { w = oOpen.apply(this, arguments); } catch (e) { err = e; }
    L('window.open', (u || '(empty)') + '  ->  ' + (err ? 'THREW ' + err : (w ? 'opened' : 'returned NULL (refused)')));
    if (err) throw err;
    return w;
  };

  oAdd.call(window, 'error', function (e) {
    if (e.target && e.target !== window && e.target.tagName) {
      L('load-fail', e.target.tagName + ' ' + (e.target.src || e.target.href || ''));
    } else {
      L('error', (e.message || '') + '  @ ' + String(e.filename || '').split('/').pop() + ':' + e.lineno);
    }
  }, true);
  oAdd.call(window, 'unhandledrejection', function (e) {
    var r = e.reason; L('promise', r && (r.stack || r.message || r));
  });

  if (window.fetch) {
    var oFetch = window.fetch;
    window.fetch = function (i) {
      var u = (i && i.url) || String(i);
      return oFetch.apply(this, arguments).then(
        function (r) { L('fetch', r.status + ' ' + u); return r; },
        function (err) { L('fetch', 'FAILED ' + u + '  ' + err); throw err; });
    };
  }
  var xo = XMLHttpRequest.prototype.open, xs = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (m, u) { this.__u = m + ' ' + u; return xo.apply(this, arguments); };
  XMLHttpRequest.prototype.send = function () {
    var x = this;
    oAdd.call(x, 'loadend', function () { L('xhr', (x.status || 'FAILED/0') + ' ' + x.__u); });
    return xs.apply(this, arguments);
  };

  function short(el) {
    if (!el || !el.tagName) return String(el);
    var s = el.tagName.toLowerCase();
    if (el.id) s += '#' + el.id;
    if (typeof el.className === 'string' && el.className.trim()) s += '.' + el.className.trim().split(/\s+/).join('.');
    var t = (el.innerText || el.value || '').trim().replace(/\s+/g, ' ').slice(0, 40);
    return t ? s + ' "' + t + '"' : s;
  }

  var inspecting = false;
  function report(el, x, y) {
    var o = [];
    o.push('TAPPED (top element at the tap point): ' + short(el));
    var stack = document.elementsFromPoint ? document.elementsFromPoint(x, y).slice(0, 6) : [];
    o.push('', 'ELEMENTS UNDER THE FINGER (top first; an invisible overlay on top would steal the tap):');
    stack.forEach(function (e, i) {
      var cs = getComputedStyle(e);
      o.push('  ' + i + '. ' + short(e) + '  [pos=' + cs.position + ' z=' + cs.zIndex + ' opacity=' + cs.opacity +
        ' pointer-events=' + cs.pointerEvents + ']');
    });
    o.push('', 'ELEMENT:');
    ['href', 'target', 'onclick', 'type', 'disabled', 'role', 'action', 'method', 'rel'].forEach(function (a) {
      if (el.hasAttribute && el.hasAttribute(a)) o.push('  ' + a + ' = ' + el.getAttribute(a));
    });
    if (el.dataset) Object.keys(el.dataset).forEach(function (k) { o.push('  data-' + k + ' = ' + el.dataset[k]); });
    var cs = getComputedStyle(el);
    o.push('  display=' + cs.display + ' visibility=' + cs.visibility + ' pointer-events=' + cs.pointerEvents + ' cursor=' + cs.cursor);
    o.push('', 'HTML:', '  ' + String(el.outerHTML).replace(/\s+/g, ' ').slice(0, 900));
    o.push('', 'JS HANDLERS ON THE ELEMENT AND ITS ANCESTORS (delegated handlers sit on a parent/document):');
    var n = el, depth = 0, any = false;
    while (n) {
      var lines = (reg.get(n) || []).slice();
      for (var k in n) {
        if (k.indexOf('on') === 0 && typeof n[k] === 'function') lines.push(k + ' (property): ' + String(n[k]).replace(/\s+/g, ' ').slice(0, 300));
      }
      if (lines.length) {
        any = true;
        o.push('  [' + (n === window ? 'window' : n === document ? 'document' : short(n)) + ']');
        lines.forEach(function (l) { o.push('    ' + l); });
      }
      n = n === document ? window : (n === window ? null : (n.parentNode || document));
      if (++depth > 40) break;
    }
    if (!any) o.push('  none recorded (handlers added before diagnostics loaded, or jQuery-style delegation on document)');
    if (window.jQuery && jQuery._data) {
      try {
        var jq = []; var m = el;
        while (m && m !== document.documentElement) {
          var ev = jQuery._data(m, 'events');
          if (ev) Object.keys(ev).forEach(function (t) { ev[t].forEach(function (h) {
            jq.push('    [' + short(m) + '] ' + t + (h.selector ? ' selector="' + h.selector + '"' : '') + ': ' + String(h.handler).replace(/\s+/g, ' ').slice(0, 300));
          }); });
          m = m.parentNode;
        }
        var dv = jQuery._data(document, 'events');
        if (dv) Object.keys(dv).forEach(function (t) { dv[t].forEach(function (h) {
          if (h.selector && el.closest && el.closest(h.selector)) jq.push('    [document] ' + t + ' selector="' + h.selector + '": ' + String(h.handler).replace(/\s+/g, ' ').slice(0, 300));
        }); });
        if (jq.length) { o.push('', 'JQUERY HANDLERS (version ' + jQuery.fn.jquery + '):'); o = o.concat(jq); }
      } catch (e) {}
    }
    o.push('', 'PAGE / DEVICE AS THE SITE SEES IT:');
    o.push('  viewport ' + innerWidth + 'x' + innerHeight + ' css px, devicePixelRatio ' + devicePixelRatio);
    o.push('  (hover:hover)=' + matchMedia('(hover:hover)').matches + '  (pointer:fine)=' + matchMedia('(pointer:fine)').matches +
      '  (any-hover:hover)=' + matchMedia('(any-hover:hover)').matches + '  touch points=' + navigator.maxTouchPoints);
    o.push('  user agent: ' + navigator.userAgent);
    o.push('  url: ' + location.href);
    return o.join('\n');
  }

  function swallow(e) {
    if (!inspecting) return;
    e.preventDefault(); e.stopImmediatePropagation(); e.stopPropagation();
    if (e.type === 'click') {
      inspecting = false;
      var x = e.clientX, y = e.clientY;
      var el = document.elementFromPoint(x, y) || e.target;
      try { SBDiag.inspect(report(el, x, y)); } catch (err) { L('error', 'inspector: ' + err); }
    }
  }
  ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'click'].forEach(function (t) {
    oAdd.call(window, t, swallow, { capture: true, passive: false });
  });
  oAdd.call(window, 'click', function (e) { if (!inspecting) L('tap', short(e.target)); }, true);

  window.__sbdInspect = function () { inspecting = true; };
})();
"""
