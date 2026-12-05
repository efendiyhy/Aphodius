'use strict';
/* Teman: ID unik 8 karakter, daftar teman (disimpan lokal), dan chat pribadi lewat Firebase (skema sama dengan Android).
 * Jalur: ids/<ID> = uid, users/<uid> = {name,id}, dm/<uidKecil_uidBesar>/<kunci> = {u,m,t}, inbox/<penerima>/<pengirim> = waktu. */
var Friends = {
  list: Store.get('friends', []),
  read: Store.get('fr.read', {}),
  myId: Store.get('fr.id', ''),

  save: function () { Store.set('friends', this.list); Store.set('fr.read', this.read); },
  pair: function (uid) { var a = Fb.uid, b = uid; return a < b ? a + '_' + b : b + '_' + a; },
  normId: function (s) { return String(s || '').toUpperCase().replace(/[^A-Z0-9]/g, ''); },

  /** ID milik perangkat ini; dibuat sekali lalu disimpan. */
  async ensureId() {
    await Fb.token();
    if (!this.myId) {
      var u = await Fb.req('GET', 'users/' + Fb.uid);
      var j = u.code === 200 && u.text !== 'null' ? JSON.parse(u.text) : null;
      if (j && j.id) this.myId = j.id;
      for (var i = 0; !this.myId && i < 6; i++) {
        var id = ''; for (var k = 0; k < 8; k++) id += CODE_CHARS[Math.floor(Math.random() * CODE_CHARS.length)];
        var r = await Fb.req('PUT', 'ids/' + id, JSON.stringify(Fb.uid), { 'If-Match': 'null_etag' });
        if (r.code === 200) this.myId = id;
        else if (r.code !== 412) throw new Error(r.code === 401 || r.code === 403 ? 'Aturan database belum diperbarui untuk fitur Teman' : 'Gagal membuat ID (kode ' + r.code + ')');
      }
      if (!this.myId) throw new Error('Gagal membuat ID, coba lagi');
      Store.set('fr.id', this.myId);
    }
    await this.publishName();
    return this.myId;
  },
  publishName: function () {
    return Fb.req('PUT', 'users/' + Fb.uid, JSON.stringify({ name: (App.nickname || 'Tamu').slice(0, 30), id: this.myId, photo: App.photo || null })).catch(function () {});
  },

  /** Foto teman: dibaca dari users/<uid>.photo, disimpan lokal agar tampil langsung. */
  photos: Store.get('fr.photos', {}),
  async loadPhotos() {
    var self = this, changed = false;
    await Promise.all(this.list.map(async function (fr) {
      var u = await Fb.req('GET', 'users/' + fr.uid).catch(function () { return null; });
      if (!u || u.code !== 200 || u.text === 'null') return;
      var p = JSON.parse(u.text).photo || '';
      if ((self.photos[fr.uid] || '') !== p) { if (p) self.photos[fr.uid] = p; else delete self.photos[fr.uid]; changed = true; }
    }));
    if (changed) { Store.set('fr.photos', this.photos); render(); }
  },
  /** Kirim permintaan pertemanan. Jika dia sudah lebih dulu meminta kita, langsung diterima. */
  async add(raw) {
    var id = this.normId(raw);
    if (id.length !== 8) throw new Error('ID teman terdiri dari 8 karakter');
    if (id === this.myId) throw new Error('Itu ID kamu sendiri');
    var r = await Fb.req('GET', 'ids/' + id);
    if (r.code !== 200 || r.text === 'null') throw new Error('ID tidak ditemukan');
    var uid = JSON.parse(r.text);
    if (this.list.some(function (f) { return f.uid === uid; })) throw new Error('Sudah ada di daftar teman');
    var u = await Fb.req('GET', 'users/' + uid);
    var name = (u.code === 200 && u.text !== 'null' && JSON.parse(u.text).name) || 'Teman';
    var back = await Fb.req('GET', 'req/' + Fb.uid + '/' + uid);
    if (back.code === 200 && back.text !== 'null') { await this.accept({ uid: uid, id: id, name: name }); return { name: name, accepted: true }; }
    var w = await Fb.req('PUT', 'req/' + uid + '/' + Fb.uid, JSON.stringify({ n: (App.nickname || 'Tamu').slice(0, 30), i: this.myId, t: SV }));
    if (w.code !== 200) throw new Error('Gagal mengirim permintaan (kode ' + w.code + ')');
    return { name: name, accepted: false };
  },
  /** Permintaan masuk yang belum dijawab: [{uid, name, id}]. */
  async requests() {
    var r = await Fb.req('GET', 'req/' + Fb.uid);
    var j = r.code === 200 && r.text !== 'null' ? JSON.parse(r.text) : {};
    return Object.keys(j).map(function (k) { return { uid: k, name: j[k].n || 'Teman', id: j[k].i || '' }; });
  },
  async accept(q) {
    if (!this.list.some(function (f) { return f.uid === q.uid; })) { this.list.push({ uid: q.uid, id: q.id, name: q.name }); this.save(); }
    await Fb.req('PUT', 'acc/' + q.uid + '/' + Fb.uid, JSON.stringify({ n: (App.nickname || 'Tamu').slice(0, 30), i: this.myId, t: SV }));
    Fb.req('DELETE', 'req/' + Fb.uid + '/' + q.uid).catch(function () {});
  },
  decline: function (q) { return Fb.req('DELETE', 'req/' + Fb.uid + '/' + q.uid).catch(function () {}); },
  /** Permintaan kita yang sudah diterima: masuk ke daftar teman. Mengembalikan nama-nama baru. */
  async accepted() {
    var r = await Fb.req('GET', 'acc/' + Fb.uid);
    var j = r.code === 200 && r.text !== 'null' ? JSON.parse(r.text) : {}, self = this, names = [];
    Object.keys(j).forEach(function (k) {
      if (!self.list.some(function (f) { return f.uid === k; })) { self.list.push({ uid: k, id: j[k].i || '', name: j[k].n || 'Teman' }); names.push(j[k].n || 'Teman'); }
      Fb.req('DELETE', 'acc/' + Fb.uid + '/' + k).catch(function () {});
    });
    if (names.length) this.save();
    return names;
  },
  remove: function (uid) { this.list = this.list.filter(function (f) { return f.uid !== uid; }); delete this.read[uid]; this.save(); },

  async messages(uid) {
    var r = await Fb.req('GET', 'dm/' + this.pair(uid), null, null, '&orderBy=%22$key%22&limitToLast=80');
    if (r.code !== 200) throw new Error('kode ' + r.code);
    var j = JSON.parse(r.text) || {};
    return Object.keys(j).sort().map(function (k) { return { id: k, uid: j[k].u, text: j[k].m, t: Number(j[k].t) || 0 }; });
  },
  async send(uid, text) {
    var t = String(text).trim().slice(0, 500); if (!t) return;
    var r = await Fb.req('POST', 'dm/' + this.pair(uid), JSON.stringify({ u: Fb.uid, m: t, t: SV }));
    if (r.code !== 200) throw new Error('kode ' + r.code);
    Fb.req('PUT', 'inbox/' + uid + '/' + Fb.uid, JSON.stringify(SV)).catch(function () {});
  },
  /** Teman yang mengirim pesan setelah terakhir kali chat-nya dibuka: { uid: waktu }. */
  async unread() {
    if (!this.list.length) return {};
    var r = await Fb.req('GET', 'inbox/' + Fb.uid);
    var j = r.code === 200 && r.text !== 'null' ? JSON.parse(r.text) : {}, self = this, out = {};
    Object.keys(j).forEach(function (k) { if (Number(j[k]) > (self.read[k] || 0) && self.list.some(function (f) { return f.uid === k; })) out[k] = Number(j[k]); });
    return out;
  },
  markRead: function (uid, ts) {
    this.read[uid] = Math.max(this.read[uid] || 0, ts || 0); this.save();
    if (window.Inbox && Inbox.unread[uid]) { delete Inbox.unread[uid]; Inbox.badge = Inbox.reqs.length + Object.keys(Inbox.unread).length; Inbox.paint(); }
  },
};

/* Inbox: cek permintaan, teman yang menerima, dan pesan baru tiap 15 dtk; tampilkan notifikasi + badge */
var Inbox = {
  badge: 0, reqs: [], unread: {}, seen: {},
  notify: function (title, body) {
    toast(title + (body ? ': ' + body : ''), 4500);
    if (!document.hidden && document.hasFocus()) return;
    try {
      var go = function () { try { var n = new Notification(title, { body: body || '' }); n.onclick = function () { window.focus(); UI.go({ t: 'inbox' }); }; } catch (e) {} };
      if (Notification.permission === 'granted') go(); else if (Notification.permission === 'default') Notification.requestPermission().then(function (p) { if (p === 'granted') go(); });
    } catch (e) {}
  },
  paint: function () { document.querySelectorAll('.inbadge').forEach(function (el) { el.textContent = Inbox.badge > 9 ? '9+' : String(Inbox.badge); el.style.display = Inbox.badge ? '' : 'none'; }); },
  async check() {
    if (!Friends.myId) return;
    try {
      var names = await Friends.accepted();
      names.forEach(function (n) { Inbox.notify('🎉 ' + n + ' menerima permintaanmu', 'Sekarang kalian berteman'); });
      Inbox.reqs = await Friends.requests();
      Inbox.reqs.forEach(function (q) { if (!Inbox.seen['r' + q.uid]) { Inbox.seen['r' + q.uid] = 1; Inbox.notify('👋 Permintaan teman', q.name + ' ingin berteman'); } });
      Inbox.unread = await Friends.unread();
      var inDm = route().t === 'dm' ? route().uid : '';
      Object.keys(Inbox.unread).forEach(function (k) {
        if (k === inDm) return;
        var key = 'm' + k + ':' + Inbox.unread[k];
        if (Inbox.seen[key]) return; Inbox.seen[key] = 1;
        var f = Friends.list.find(function (x) { return x.uid === k; });
        if (f) Inbox.notify('💬 ' + f.name, 'Pesan baru');
      });
      Inbox.badge = Inbox.reqs.length + Object.keys(Inbox.unread).length; Inbox.paint();
      if (route().t === 'inbox' && Inbox.redraw) Inbox.redraw();
    } catch (e) { /* offline atau aturan belum diperbarui: coba lagi nanti */ }
  },
};
setInterval(function () { Inbox.check(); }, 15000);
setTimeout(function () { Friends.ensureId().then(function () { Inbox.check(); }).catch(function () {}); }, 3000);

/** Pemilih emoji: tombol + panel kecil yang menyisipkan emoji ke kolom tulis. */
var PICK_EMOJIS = '😀 😁 😂 🤣 😊 😍 😘 😎 🤔 😢 😭 😡 👍 👎 👏 🙏 💪 🔥 ❤️ 💔 🎉 🎬 🍿 😴 🤩 🥳 😱 🙄 😅 🤗 😉 🥺 💯 ✨ 👀 🙌'.split(' ');
function emojiButton(inp) {
  var pop = null;
  var close = function () { if (pop) { pop.remove(); pop = null; } };
  var b = h('button', { class: 'iconbtn', title: 'Emoji', onclick: function (e) {
    e.stopPropagation();
    if (pop) return close();
    pop = h('div', { class: 'emopop' }, PICK_EMOJIS.map(function (em) {
      return h('button', { class: 'emo', onclick: function (ev) { ev.stopPropagation(); var s = inp.selectionStart == null ? inp.value.length : inp.selectionStart; inp.value = inp.value.slice(0, s) + em + inp.value.slice(inp.selectionEnd == null ? s : inp.selectionEnd); inp.focus(); inp.setSelectionRange(s + em.length, s + em.length); } }, em);
    }));
    b.parentNode.append(pop);
    setTimeout(function () { document.addEventListener('click', function f() { document.removeEventListener('click', f); close(); }); }, 0);
  } }, '😊');
  return b;
}

/** Panel Teman di Profil */
function friendsPanel(state) {
  var panel = h('div', { class: 'panel' }, h('h4', {}, 'Teman'));
  var idLine = h('div', { class: 'muted' }, 'Menyiapkan ID…');
  panel.append(idLine);
  Friends.ensureId().then(function (id) {
    clear(idLine);
    idLine.append('ID kamu: ', h('b', { class: 'frid' }, id), ' ',
      h('button', { class: 'iconbtn', title: 'Salin ID', onclick: function () { navigator.clipboard.writeText(id).then(function () { toast('ID disalin. Kirim ke temanmu'); }); } }, icon('copy', 16)));
  }).catch(function (e) { idLine.textContent = e.message; });
  var inp = h('input', { class: 'field', placeholder: 'Masukkan ID teman (8 karakter)', maxlength: 12 });
  var add = function () {
    Friends.add(inp.value).then(function (r) { inp.value = ''; toast(r.accepted ? r.name + ' ditambahkan' : 'Permintaan dikirim ke ' + r.name + '. Menunggu dia menerima', 3500); state.rerender(); }).catch(function (e) { toast(e.message, 3500); });
  };
  inp.addEventListener('keydown', function (e) { e.stopPropagation(); if (e.key === 'Enter') add(); });
  panel.append(h('div', { class: 'acts', style: { marginTop: '10px' } }, inp, btn('TAMBAH', null, true, add)));
  var box = h('div', { class: 'frlist' }); panel.append(box);
  var draw = function (unread) {
    clear(box);
    if (!Friends.list.length) box.append(h('div', { class: 'muted', style: { marginTop: '8px' } }, 'Belum ada teman. Masukkan ID teman untuk mengirim permintaan, atau bagikan ID kamu.'));
    Friends.list.forEach(function (f) {
      box.append(h('div', { class: 'fr' }, avatar(f.name, 32, Friends.photos[f.uid]), h('div', { class: 'grow' }, h('b', {}, f.name), h('div', { class: 'muted' }, 'ID ' + f.id)),
        unread[f.uid] ? h('span', { class: 'frdot', title: 'Pesan baru' }) : null,
        h('button', { class: 'iconbtn', title: 'Panggilan video', onclick: function () { Call.start(f); } }, icon('cam', 18)),
        btn('CHAT', null, true, function () { UI.go({ t: 'dm', uid: f.uid }); }),
        h('button', { class: 'iconbtn', title: 'Hapus teman', onclick: function () { confirmBox('Hapus ' + f.name + '?', 'Riwayat chat tetap tersimpan di server.', 'HAPUS', function () { Friends.remove(f.uid); state.rerender(); }); } }, icon('close', 14))));
    });
  };
  draw({});
  Friends.unread().then(draw).catch(function () {});
  return panel;
}

/** Layar chat pribadi dengan satu teman */
function dmScreen(uid, state) {
  var f = Friends.list.find(function (x) { return x.uid === uid; }) || { uid: uid, name: 'Teman', id: '' };
  var page = h('div', { class: 'page dm' });
  var status = h('div', { class: 'muted' }, 'ID ' + f.id);
  page.append(h('div', { class: 'topbar' }, h('button', { class: 'iconbtn', onclick: UI.back }, icon('back', 20)), avatar(f.name, 32, Friends.photos[f.uid]), h('div', { class: 'grow' }, h('h1', {}, f.name), status), h('button', { class: 'iconbtn', title: 'Panggilan video', onclick: function () { Call.start(f); } }, icon('cam', 22))));
  var list = h('div', { class: 'chatlist dmlist' });
  var inp = h('input', { placeholder: 'Tulis pesan…', maxlength: 500 });
  var lastKey = '';
  var load = function () {
    Friends.messages(uid).then(function (ms) {
      status.textContent = 'ID ' + f.id;
      var key = ms.length ? ms[ms.length - 1].id : '';
      if (key === lastKey) return; lastKey = key;
      clear(list);
      if (!ms.length) list.append(h('div', { style: { color: 'var(--subtle)' } }, 'Belum ada pesan. Sapa ' + f.name + '!'));
      ms.forEach(function (m) {
        var mine = m.uid === Fb.uid;
        list.append(h('div', { class: 'brow ' + (mine ? 'me' : 'o') }, h('div', { class: 'bub ' + (mine ? 'me' : 'o') }, h('div', { class: 'tx' }, m.text))));
      });
      if (ms.length) Friends.markRead(uid, Date.now() + 60000); // + toleransi selisih jam dengan server
      list.scrollTop = list.scrollHeight;
    }).catch(function (e) { status.textContent = /401|403/.test(e.message) ? 'Aturan database belum diperbarui untuk fitur Teman' : 'Koneksi bermasalah, mencoba lagi…'; });
  };
  var send = function () {
    var v = inp.value; if (!v.trim()) return; inp.value = '';
    Friends.send(uid, v).then(load).catch(function () { if (!inp.value) inp.value = v; toast('Pesan gagal terkirim. Coba lagi.', 3500); });
  };
  inp.addEventListener('keydown', function (e) { e.stopPropagation(); if (e.key === 'Enter') send(); });
  page.append(h('div', { class: 'chatbox dmbox' }, list, h('div', { class: 'chatin', style: { position: 'relative' } }, emojiButton(inp), inp, h('button', { class: 'iconbtn', onclick: function () { send(); inp.focus(); } }, icon('send', 18)))));
  load();
  var t = setInterval(load, 4000);
  state.disposers.push(function () { clearInterval(t); });
  setTimeout(function () { inp.focus(); }, 50);
  return page;
}

/** Inbox: permintaan teman (terima/tolak) + percakapan dengan penanda pesan baru */
function inboxScreen(state) {
  var page = h('div', { class: 'page' });
  page.append(h('div', { class: 'topbar' }, h('h1', {}, 'Inbox')));
  var box = h('div', {}); page.append(box);
  var draw = function () {
    clear(box);
    var p1 = h('div', { class: 'panel' }, h('h4', {}, 'Permintaan teman' + (Inbox.reqs.length ? ' (' + Inbox.reqs.length + ')' : '')));
    if (!Inbox.reqs.length) p1.append(h('div', { class: 'muted' }, 'Tidak ada permintaan baru.'));
    Inbox.reqs.forEach(function (q) {
      p1.append(h('div', { class: 'fr' }, avatar(q.name, 36), h('div', { class: 'grow' }, h('b', {}, q.name), h('div', { class: 'muted' }, q.id ? 'ID ' + q.id : '')),
        btn('TERIMA', null, true, function () { Friends.accept(q).then(function () { toast(q.name + ' sekarang temanmu'); Inbox.check(); }).catch(function () { toast('Gagal, coba lagi', 3000); }); }),
        btn('TOLAK', null, false, function () { Friends.decline(q).then(function () { Inbox.check(); }); })));
    });
    box.append(p1);
    var p2 = h('div', { class: 'panel' }, h('h4', {}, 'Pesan'));
    if (!Friends.list.length) p2.append(h('div', { class: 'muted' }, 'Belum ada teman. Tambahkan di Profil → Teman.'));
    Friends.list.slice().sort(function (a, b) { return (Inbox.unread[b.uid] || 0) - (Inbox.unread[a.uid] || 0); }).forEach(function (f) {
      p2.append(h('div', { class: 'fr', style: { cursor: 'pointer' }, onclick: function () { UI.go({ t: 'dm', uid: f.uid }); } }, avatar(f.name, 36, Friends.photos[f.uid]),
        h('div', { class: 'grow' }, h('b', {}, f.name), h('div', { class: 'muted' }, Inbox.unread[f.uid] ? 'Pesan baru' : 'ID ' + f.id)),
        Inbox.unread[f.uid] ? h('span', { class: 'frdot' }) : null,
        h('button', { class: 'iconbtn', title: 'Panggilan video', onclick: function (e) { e.stopPropagation(); Call.start(f); } }, icon('cam', 18))));
    });
    box.append(p2);
  };
  Inbox.redraw = draw; draw(); Inbox.check();
  state.disposers.push(function () { if (Inbox.redraw === draw) Inbox.redraw = null; });
  return page;
}

/* ---------- Panggilan video 1-lawan-1 ----------
 * call/<yang ditelepon> = {from, n, st: 'ring'|'acc', cid, t}; sinyal WebRTC di csig/<pair>/<tujuan>/<id> = {from, cid, type, data}.
 * Memakai VoiceEngine yang sama dengan nobar lewat "room" tiruan. */
var Call = {
  cur: null,
  me: function () { return Fb.uid; },
  async start(f) {
    if (this.cur) return toast('Sedang dalam panggilan', 2500);
    if (Nobar.room) return toast('Keluar dari ruangan nobar dulu untuk menelepon', 3500);
    await Fb.token();
    var cid = Math.random().toString(36).slice(2, 10);
    var c = this.make(f.uid, f.name, cid, true); this.cur = c;
    try {
      var ex = await Fb.req('GET', 'call/' + f.uid);
      if (ex.code === 200 && ex.text !== 'null') { var j = JSON.parse(ex.text); if (j.from !== Fb.uid && Date.now() - (Number(j.t) || 0) < 60000) { this.cur = null; return toast(f.name + ' sedang dalam panggilan lain', 3500); } }
      c.status = 'Menyiapkan kamera…'; this.ui();
      await c.engine.start([], true);
      var w = await Fb.req('PUT', 'call/' + f.uid, JSON.stringify({ from: Fb.uid, n: (App.nickname || 'Tamu').slice(0, 30), st: 'ring', cid: cid, t: SV }));
      if (w.code !== 200) throw new Error('Server menolak panggilan (kode ' + w.code + ')');
      c.status = 'Memanggil ' + f.name + '…'; c.ringStart = Date.now(); this.ring(true); this.ui(); this.loop();
    } catch (e) { this.end(e && e.name === 'NotAllowedError' ? 'Izin kamera atau mikrofon ditolak' : (e && e.message) || 'Panggilan gagal'); }
  },
  make: function (peer, name, cid, caller) {
    var c = { peer: peer, name: name, cid: cid, caller: caller, status: '', micOn: true, camOn: true, videos: {}, peerState: {}, speaking: {}, offered: false, t0: 0 };
    c.me = Fb.uid; c.emit = function () { Call.ui(); };
    var pair = Friends.pair(peer);
    c.sendSig = function (to, type, data) {
      var id = Date.now() + '_' + Math.floor(Math.random() * 1000);
      Fb.req('PUT', 'csig/' + pair + '/' + to + '/' + id, JSON.stringify({ from: Fb.uid, cid: cid, type: type, data: data })).catch(function () {});
    };
    c.engine = new VoiceEngine(c);
    return c;
  },
  /** Jawab panggilan masuk */
  async accept(inc) {
    this.ring(false); this.hideIncoming();
    if (this.cur) return;
    var c = this.make(inc.from, inc.name, inc.cid, false); this.cur = c; c.status = 'Menyambung…'; this.ui();
    try {
      await c.engine.start([], true);
      await Fb.req('PUT', 'call/' + Fb.uid, JSON.stringify({ from: inc.from, n: inc.name, st: 'acc', cid: inc.cid, t: inc.t }));
      this.loop();
    } catch (e) { this.end(e && e.name === 'NotAllowedError' ? 'Izin kamera atau mikrofon ditolak' : (e && e.message) || 'Panggilan gagal'); }
  },
  decline: function (inc) { this.ring(false); this.hideIncoming(); Fb.req('DELETE', 'call/' + Fb.uid).catch(function () {}); },
  loop: function () {
    var c = this.cur; if (!c || c.timer) return;
    var busy = false;
    c.timer = setInterval(async function () {
      if (busy || Call.cur !== c) return; busy = true;
      try {
        // keadaan panggilan
        var node = c.caller ? c.peer : Fb.uid;
        var r = await Fb.req('GET', 'call/' + node);
        var j = r.code === 200 && r.text !== 'null' ? JSON.parse(r.text) : null;
        if (!j || j.cid !== c.cid) { if (c.caller && !c.t0) return Call.end('Panggilan ditolak', true); return Call.end('Panggilan selesai', true); }
        if (c.caller && j.st === 'acc' && !c.offered) { c.offered = true; Call.ring(false); c.status = 'Menyambung…'; c.engine.connect(c.peer); Call.ui(); }
        if (c.caller && j.st === 'ring' && Date.now() - c.ringStart > 45000) return Call.end('Tidak dijawab');
        // sinyal
        var s = await Fb.req('GET', 'csig/' + Friends.pair(c.peer) + '/' + Fb.uid);
        if (s.code === 200 && s.text !== 'null') {
          var sj = JSON.parse(s.text);
          for (var k of Object.keys(sj).sort()) {
            Fb.req('DELETE', 'csig/' + Friends.pair(c.peer) + '/' + Fb.uid + '/' + k).catch(function () {});
            if (sj[k].cid === c.cid) await c.engine.onSignal(sj[k].from, sj[k].type, sj[k].data);
          }
        }
        var st = c.peerState[c.peer];
        if (st === 'ok' && !c.t0) { c.t0 = Date.now(); c.status = ''; Call.ui(); }
        if (st === 'gagal' && c.t0) { c.status = 'Koneksi terputus, menyambung ulang…'; Call.ui(); } else if (st === 'ok' && c.status) { c.status = ''; Call.ui(); }
      } catch (e) { /* coba lagi di putaran berikut */ } finally { busy = false; }
    }, 900);
  },
  end: function (msg, remote) {
    var c = this.cur; this.ring(false); this.hideIncoming();
    if (!c) return;
    this.cur = null; clearInterval(c.timer);
    try { c.engine.stop(); } catch (e) {}
    if (!remote) Fb.req('DELETE', 'call/' + (c.caller ? c.peer : Fb.uid)).catch(function () {});
    var ov = document.getElementById('callov'); if (ov) ov.remove();
    if (msg) toast(msg, 3000);
  },
  /* nada dering sederhana (WebAudio) */
  ring: function (on) {
    clearInterval(this.rt); this.rt = null;
    if (!on) return;
    var beep = function () { try { var a = Call.actx || (Call.actx = new (window.AudioContext || window.webkitAudioContext)()); var o = a.createOscillator(), g = a.createGain(); o.frequency.value = 440; g.gain.value = .06; o.connect(g); g.connect(a.destination); o.start(); o.stop(a.currentTime + .35); } catch (e) {} };
    beep(); this.rt = setInterval(beep, 1800);
  },
  hideIncoming: function () { var el = document.getElementById('callin'); if (el) el.remove(); },
  showIncoming: function (inc) {
    if (document.getElementById('callin')) return;
    this.ring(true);
    document.body.append(h('div', { id: 'callin', class: 'callin' }, avatar(inc.name, 54, Friends.photos[inc.uid]), h('div', { class: 'grow' }, h('b', {}, inc.name), h('div', { class: 'muted' }, 'Panggilan video masuk…')),
      btn('TERIMA', 'cam', true, function () { Call.accept(inc); }), btn('TOLAK', null, false, function () { Call.decline(inc); })));
    Inbox.notify('📞 ' + inc.name, 'Panggilan video masuk');
  },
  /** Gambar ulang layar panggilan */
  ui: function () {
    var c = this.cur; if (!c) return;
    var ov = document.getElementById('callov');
    if (!ov) {
      ov = h('div', { id: 'callov', class: 'callov' });
      ov.append(h('video', { class: 'rv', autoplay: true, playsinline: true }), h('video', { class: 'lv', autoplay: true, muted: true, playsinline: true }),
        h('div', { class: 'cinfo' }, h('b', { class: 'cn' }, c.name), h('div', { class: 'cs' })),
        h('div', { class: 'cbar' },
          h('button', { class: 'cbtn cmic', title: 'Mik', onclick: function () { c.micOn = !c.micOn; c.engine.setMic(c.micOn); Call.ui(); } }, icon('mic', 24)),
          h('button', { class: 'cbtn ccam', title: 'Kamera', onclick: function () { c.camOn = !c.camOn; c.engine.setCam(c.camOn).catch(function () {}); Call.ui(); } }, icon('cam', 24)),
          h('button', { class: 'cbtn hang', title: 'Akhiri', onclick: function () { Call.end('Panggilan diakhiri'); } }, icon('close', 24))));
      document.body.append(ov);
    }
    var rv = ov.querySelector('.rv'), lv = ov.querySelector('.lv');
    var rs = c.videos[c.peer]; if (rv.srcObject !== (rs || null)) rv.srcObject = rs || null;
    var ls = c.camOn ? c.engine.preview : null; if (lv.srcObject !== (ls || null)) lv.srcObject = ls || null;
    lv.style.display = ls ? '' : 'none';
    ov.classList.toggle('novid', !rs);
    ov.querySelector('.cs').textContent = c.status || (c.t0 ? '' : 'Menyambung…');
    ov.querySelector('.cmic').classList.toggle('off', !c.micOn); ov.querySelector('.ccam').classList.toggle('off', !c.camOn);
  },
};
/* Panggilan masuk: cek tiap 3 dtk selama ada teman */
setInterval(async function () {
  if (!Friends.list.length || !Fb.uid || Call.cur) return;
  try {
    var r = await Fb.req('GET', 'call/' + Fb.uid);
    var j = r.code === 200 && r.text !== 'null' ? JSON.parse(r.text) : null;
    if (j && j.st === 'ring' && j.from !== Fb.uid && Friends.list.some(function (f) { return f.uid === j.from; }) && Math.abs(Date.now() - (Number(j.t) || Date.now())) < 90000) {
      Call.showIncoming({ from: j.from, name: j.n || 'Teman', cid: j.cid, t: j.t });
    } else Call.hideIncoming(), Call.ring(false);
  } catch (e) {}
}, 3000);
