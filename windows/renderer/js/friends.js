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
    return Fb.req('PUT', 'users/' + Fb.uid, JSON.stringify({ name: (App.nickname || 'Tamu').slice(0, 30), id: this.myId })).catch(function () {});
  },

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
    this.list.push({ uid: uid, id: id, name: name }); this.save();
    return name;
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
  markRead: function (uid, ts) { this.read[uid] = Math.max(this.read[uid] || 0, ts || 0); this.save(); },
};

/* Notifikasi pesan baru dari teman (cek tiap 45 dtk saat aplikasi terbuka) */
var lastNotified = {};
setInterval(function () {
  if (!Friends.list.length || route().t === 'dm') return;
  Friends.unread().then(function (u) {
    Object.keys(u).forEach(function (k) {
      if (lastNotified[k] === u[k]) return; lastNotified[k] = u[k];
      var f = Friends.list.find(function (x) { return x.uid === k; });
      if (f) toast('💬 Pesan baru dari ' + f.name + ' (Profil → Teman)', 4500);
    });
  }).catch(function () {});
}, 45000);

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
    Friends.add(inp.value).then(function (n) { toast(n + ' ditambahkan'); state.rerender(); }).catch(function (e) { toast(e.message, 3500); });
  };
  inp.addEventListener('keydown', function (e) { e.stopPropagation(); if (e.key === 'Enter') add(); });
  panel.append(h('div', { class: 'acts', style: { marginTop: '10px' } }, inp, btn('TAMBAH', null, true, add)));
  var box = h('div', { class: 'frlist' }); panel.append(box);
  var draw = function (unread) {
    clear(box);
    if (!Friends.list.length) box.append(h('div', { class: 'muted', style: { marginTop: '8px' } }, 'Belum ada teman. Bagikan ID kamu, atau masukkan ID teman.'));
    Friends.list.forEach(function (f) {
      box.append(h('div', { class: 'fr' }, avatar(f.name, 32), h('div', { class: 'grow' }, h('b', {}, f.name), h('div', { class: 'muted' }, 'ID ' + f.id)),
        unread[f.uid] ? h('span', { class: 'frdot', title: 'Pesan baru' }) : null,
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
  page.append(h('div', { class: 'topbar' }, h('button', { class: 'iconbtn', onclick: UI.back }, icon('back', 20)), avatar(f.name, 32), h('div', {}, h('h1', {}, f.name), status)));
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
  page.append(h('div', { class: 'chatbox dmbox' }, list, h('div', { class: 'chatin' }, inp, h('button', { class: 'iconbtn', onclick: function () { send(); inp.focus(); } }, icon('send', 18)))));
  load();
  var t = setInterval(load, 4000);
  state.disposers.push(function () { clearInterval(t); });
  setTimeout(function () { inp.focus(); }, 50);
  return page;
}
