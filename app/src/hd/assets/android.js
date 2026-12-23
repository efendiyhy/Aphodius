'use strict';
/* Aphodius HD: pengganti preload Electron (window.aph) + navigasi remote TV untuk antarmuka versi PC. */
(function () {
  var N = window.AphNative;
  if (!N) return;
  var seq = 0, pend = {}, subs = {};
  window.aphResolve = function (id, v) { var f = pend[id]; delete pend[id]; if (f) f(v); };
  window.aphEmit = function (ch, d) { (subs[ch] || []).slice().forEach(function (cb) { try { cb(d); } catch (e) {} }); };
  function call(name, arg) {
    return new Promise(function (res) { var id = ++seq; pend[id] = res; N.call(name, id, JSON.stringify(arg === undefined ? null : arg)); });
  }
  function send(name, arg) { N.call(name, 0, JSON.stringify(arg === undefined ? null : arg)); }
  function on(ch, cb) { (subs[ch] = subs[ch] || []).push(cb); return function () { subs[ch] = (subs[ch] || []).filter(function (x) { return x !== cb; }); }; }
  var nothing = function () { return Promise.resolve(null); };

  window.aph = {
    open: function (u) { return call('open', String(u)); },
    meta: function () { return call('meta'); },
    log: function (l) { send('log', String(l)); },
    readLog: function () { return call('log:read'); }, showLog: nothing,
    clearCache: function () { return call('cache:clear'); },
    setState: function (s) { send('state', s || {}); },
    setCfg: function () {},
    onCmd: function (cb) { return on('cmd', cb); },
    proto: function () { return Promise.resolve(false); },
    inviteReady: function () {},
    zoom: nothing,
    fullscreen: nothing,                        // aplikasi sudah layar penuh
    dlStart: function (id, url) { return call('dl:start', { id: id, url: url }); },
    dlCancel: function (id) { return call('dl:cancel', id); },
    dlRemove: function (id) { return call('dl:remove', id); },
    dlExists: function (id) { return call('dl:exists', id); },
    dlFolder: nothing,
    onDl: function (cb) { return on('dl:progress', cb); },
    updPrepare: function () { return call('upd:prepare'); },
    updApply: function () { return call('upd:apply'); },
    onUpd: function (cb) { return on('upd:progress', cb); },
  };

  /* Pemutar: film diputar pemutar Android (TV: kendali remote; tablet: pemutar lengkap versi HP).
     Pemutar web hanya untuk Nobar (sinkron ruangan) dan film yang sudah diunduh. */
  window.addEventListener('load', function () {
    if (!window.Player) return;
    var webOpen = Player.open.bind(Player), cur = null;
    var KEYS = ['id', 'link', 'name', 'year', 'genres', 'poster', 'added', 'synopsis', 'country', 'type', 'popular', 'recommended', 'rating', 'episodes'];
    var pick = function (f) {   // hanya kolom data (objek film di web juga membawa cache internal yang melingkar)
      if (!f) return null; var o = {};
      KEYS.forEach(function (k) { var v = f[k]; if (v != null && (k !== 'poster' || typeof v === 'string')) o[k] = k === 'episodes' ? v.map(function (e) { return { n: e.n, title: e.title, link: e.link }; }) : v; });
      return o;
    };
    Player.open = function (opts) {
      var f = opts && opts.film;
      if (!f || !f.link || opts.room || (App.downloads && App.downloads[f.id])) return webOpen(opts);
      var next = null; try { next = opts.next ? opts.next() : null; } catch (e) {}
      var pr = App.progress[f.id], resume = !opts.fromStart && pr && pr.dur > 0;
      cur = opts;
      send('play', { film: pick(f), next: pick(next), seek: resume ? pr.pos : 0, dur: resume ? pr.dur : 0 });
    };
    on('player:progress', function (d) { if (d && d.id) { App.saveProgress(d.id, d.pos, d.dur); if (App.emit) App.emit(); } });
    on('player:next', function () {
      var o = cur; if (!o) return;
      var n = null; try { n = o.next ? o.next() : null; } catch (e) {}
      if (!n) return;
      if (o.onNext) o.onNext(n); else Player.open(Object.assign({}, o, { film: n, fromStart: true }));
    });
    on('player:closed', function () { var o = cur; cur = null; if (o && o.onBack) o.onBack(); else if (window.render) render(); });
  });

  /* Tombol Kembali Android: tutup lapisan teratas; false = keluar aplikasi. */
  window.aphBack = function () {
    var esc = function () { document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); };
    try {
      if (document.fullscreenElement) { document.exitFullscreen(); return true; }
      var m = document.querySelector('.modal');
      if (m) { m.click(); return true; }        // klik latar modal = tutup
      if (window.Player && Player.cur) { esc(); return true; }
      if (window.State && State.stack && State.stack.length) { UI.back(); return true; }
      if (window.State && State.tab && State.tab !== 'home') { State.tab = 'home'; State.film = null; render(); return true; }
    } catch (e) { send('log', 'aphBack ' + e.message); }
    return false;
  };

  /* ---- Navigasi remote (D-pad): pindah fokus ke elemen terdekat di arah panah ---- */
  // Sorotan fokus remote: cincin gradasi aqua -> ungu -> merah muda (bukan outline kotak; outline membulat baru ada di WebView 94+).
  var css = document.createElement('style');
  css.textContent =
    'body.kbd :focus{outline:none!important}' +
    'body.kbd [data-act]:focus,body.kbd button:focus,body.kbd a:focus{position:relative;z-index:3;' +
      'box-shadow:0 0 0 3px #22c7ec,0 0 0 6px rgba(167,139,250,.75),0 0 0 9px rgba(244,114,182,.35),0 12px 34px rgba(34,199,236,.45)!important;' +
      '-webkit-transform:scale(1.06);transform:scale(1.06);-webkit-transition:-webkit-transform .15s,box-shadow .15s;transition:transform .15s,box-shadow .15s}' +
    'body.kbd [data-act]:focus::after,body.kbd button:focus::after{content:"";position:absolute;top:0;left:0;right:0;bottom:0;border-radius:inherit;pointer-events:none;' +
      'background:linear-gradient(135deg,rgba(34,199,236,.28),rgba(167,139,250,.18) 50%,rgba(244,114,182,.24))}' +
    'body.kbd input:focus,body.kbd textarea:focus,body.kbd select:focus{box-shadow:0 0 0 3px #22c7ec,0 0 0 6px rgba(167,139,250,.6)!important}' +
    // kartu film: cincin & gradasi di poster (bersudut bulat), di sisi dalam agar tidak terpotong baris
    'body.kbd .card:focus{box-shadow:none!important;-webkit-transform:scale(1.04);transform:scale(1.04)}' +
    'body.kbd .card:focus::after{display:none}' +
    'body.kbd .card:focus .poster{box-shadow:inset 0 0 0 3px #22c7ec,inset 0 0 0 6px rgba(167,139,250,.8),0 14px 30px rgba(34,199,236,.35)}' +
    'body.kbd .card:focus .poster::after{content:"";position:absolute;top:0;left:0;right:0;bottom:0;border-radius:inherit;pointer-events:none;' +
      'background:linear-gradient(160deg,rgba(34,199,236,.35),rgba(167,139,250,.15) 45%,rgba(244,114,182,.35));box-shadow:inset 0 0 0 3px #22c7ec,inset 0 0 0 6px rgba(167,139,250,.8)}' +
    'body.kbd .card:focus .t{color:#22c7ec}';
  document.head.appendChild(css);

  /* WebView lama (Chrome < 84) belum kenal "gap" pada flexbox: ganti dengan margin untuk aturan flex yang memakai gap. */
  var chrome = +((navigator.userAgent.match(/Chrome\/(\d+)/) || [])[1] || 0);
  (function gapFix() {
    var t = document.createElement('div'); t.style.cssText = 'display:flex;flex-direction:column;row-gap:1px;position:absolute';
    t.appendChild(document.createElement('div')); t.appendChild(document.createElement('div'));
    document.body.appendChild(t); var ok = t.scrollHeight === 1; t.remove();
    if (ok) return;
    var out = [];
    Array.prototype.forEach.call(document.styleSheets, function (sh) {
      var rules; try { rules = sh.cssRules; } catch (e) { return; }
      Array.prototype.forEach.call(rules || [], function (r) {
        if (!r.style || !r.selectorText) return;
        var rg = r.style.rowGap || r.style.gridRowGap, cg = r.style.columnGap || r.style.gridColumnGap;
        if (!rg && !cg) return;
        var d = r.style.display; if (/grid/.test(d)) return;           // grid sudah lama mendukung gap
        var el = !d && document.querySelector(r.selectorText); if (!d && el && /grid/.test(getComputedStyle(el).display)) return;
        var col = /column/.test(r.style.flexDirection || r.style.flexFlow || '');
        var wrap = /wrap/.test(r.style.flexWrap || r.style.flexFlow || '');
        r.selectorText.split(',').forEach(function (sel) {
          sel = sel.trim();
          if (wrap) out.push(sel + '>*{margin:0 ' + (cg || '0') + ' ' + (rg || '0') + ' 0}');
          else out.push(sel + '>*+*{' + (col ? 'margin-top:' + (rg || cg) : 'margin-left:' + (cg || rg)) + '}');
        });
      });
    });
    var st = document.createElement('style'); st.textContent = out.join('\n'); document.head.appendChild(st);
    send('log', 'gap-polyfill aktif (' + out.length + ' aturan), Chrome ' + chrome);
  })();
  if (chrome && chrome < 84) window.addEventListener('load', function () {
    setTimeout(function () { if (window.toast) toast('WebView TV ini versi lama (' + chrome + '). Perbarui "Android System WebView" agar tampilan lebih rapi.'); }, 2500);
  });

  var DIRS = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
  var SEL = 'button:not([disabled]),a[href],input:not([disabled]),select,textarea,[tabindex]:not([tabindex="-1"]),[data-act]';
  function candidates() {
    var scope = document.querySelector('.modal') || document;
    return Array.prototype.filter.call(scope.querySelectorAll(SEL), function (x) {
      var r = x.getBoundingClientRect();
      if (r.width < 4 || r.height < 4 || r.bottom < -innerHeight || r.top > innerHeight * 2) return false;
      var st = getComputedStyle(x);
      return st.visibility !== 'hidden' && st.pointerEvents !== 'none' && x.offsetParent !== null;
    });
  }
  function focusEl(x) {
    if (x.tabIndex < 0 && !x.hasAttribute('tabindex')) x.setAttribute('tabindex', '-1');
    x.focus({ preventScroll: true });
    x.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' });
  }
  function move(dir) {
    var els = candidates(), cur = document.activeElement;
    if (!cur || cur === document.body || els.indexOf(cur) < 0) {
      var vis = els.filter(function (x) { var r = x.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight && r.left >= 0 && r.right <= innerWidth; });
      var main = vis.filter(function (x) { return x.getBoundingClientRect().left > 120; });  // utamakan konten, bukan rail kiri
      var first = main[0] || vis[0] || els[0];
      if (first) focusEl(first);
      return !!first;
    }
    var c = cur.getBoundingClientRect(), best = null, bs = 1e9;
    els.forEach(function (x) {
      if (x === cur || x.contains(cur) || cur.contains(x)) return;
      var r = x.getBoundingClientRect();
      // jarak tepi ke tepi di arah gerak, dan selisih pusat di arah tegak lurus
      var along = dir[0] > 0 ? r.left - c.right : dir[0] < 0 ? c.left - r.right : dir[1] > 0 ? r.top - c.bottom : c.top - r.bottom;
      if (along < -Math.min(c.width, c.height) / 2) return;
      var side = dir[0] ? Math.abs((r.top + r.height / 2) - (c.top + c.height / 2)) : Math.abs((r.left + r.width / 2) - (c.left + c.width / 2));
      var overlap = dir[0] ? Math.min(r.bottom, c.bottom) - Math.max(r.top, c.top) : Math.min(r.right, c.right) - Math.max(r.left, c.left);
      var sc = Math.max(along, 0) + side * (overlap > 0 ? 0.6 : 2.5);
      if (sc < bs) { bs = sc; best = x; }
    });
    if (best) focusEl(best);
    return !!best;
  }
  var MEDIA = { MediaPlayPause: ' ', MediaPlay: ' ', MediaPause: ' ', MediaFastForward: 'ArrowRight', MediaRewind: 'ArrowLeft', MediaTrackNext: 'n' };
  function fire(key) { document.dispatchEvent(new KeyboardEvent('keydown', { key: key, bubbles: true, cancelable: true })); }

  // Fase tangkap di window: berjalan sebelum pemutar & aplikasi.
  window.addEventListener('keydown', function (e) {
    document.body.classList.add('kbd');
    var typing = /INPUT|TEXTAREA|SELECT/.test((e.target || {}).tagName || '');
    if (window.Player && Player.cur) {
      if (MEDIA[e.key] || (e.key === 'Enter' && !typing)) { e.preventDefault(); e.stopImmediatePropagation(); fire(MEDIA[e.key] || ' '); }
      return;                                   // ◀ ▶ ▲ ▼ ditangani pemutar (geser / volume)
    }
    if (e.key === 'Enter' && !typing) {
      var a = document.activeElement;
      if (a && a.hasAttribute && a.hasAttribute('data-act') && !/BUTTON|A/.test(a.tagName)) { e.preventDefault(); a.click(); }
    }
  }, true);
  // Fase gelembung: hanya bila aplikasi tidak memakai panah itu sendiri.
  window.addEventListener('keydown', function (e) {
    var d = DIRS[e.key];
    if (!d || e.defaultPrevented || (window.Player && Player.cur)) return;
    var t = e.target || {};
    if (/INPUT|TEXTAREA/.test(t.tagName || '') && d[0] && t.value) return;   // kiri/kanan = geser kursor teks
    if (move(d)) e.preventDefault();
  });
  window.addEventListener('pointerdown', function () { document.body.classList.remove('kbd'); }, true);
})();
