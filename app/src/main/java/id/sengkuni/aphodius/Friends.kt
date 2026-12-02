package id.sengkuni.aphodius

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class Friend(val uid: String, val id: String, val name: String)
data class Dm(val id: String, val uid: String, val text: String)

/**
 * Teman: ID unik 8 karakter, daftar teman (disimpan di HP), chat pribadi lewat Firebase. Skema sama dengan Windows:
 * ids/<ID> = uid, users/<uid> = {name,id}, dm/<uidKecil_uidBesar>/<kunci> = {u,m,t}, inbox/<penerima>/<pengirim> = waktu.
 */
class Friends(ctx: Context, private val fb: Fb, private val nick: () -> String) {
    private val sp = ctx.getSharedPreferences("friends", Context.MODE_PRIVATE)
    var myId by mutableStateOf(sp.getString("id", "") ?: "")
        private set
    var list by mutableStateOf(load())
        private set
    private val read = JSONObject(sp.getString("read", "{}") ?: "{}")

    private fun load(): List<Friend> = runCatching {
        val a = JSONArray(sp.getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Friend(o.getString("uid"), o.optString("id"), o.optString("name", "Teman")) } }
    }.getOrDefault(emptyList())

    private fun save() {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("uid", it.uid).put("id", it.id).put("name", it.name)) }
        sp.edit().putString("list", a.toString()).putString("read", read.toString()).apply()
    }

    fun pair(uid: String): String { val a = fb.uid; return if (a < uid) "${a}_$uid" else "${uid}_$a" }
    fun norm(s: String) = s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    /** ID milik HP ini; dibuat sekali lalu disimpan. */
    suspend fun ensureId(): String {
        fb.token()
        if (myId.isEmpty()) {
            val u = fb.req("GET", "users/${fb.uid}")
            if (u.first == 200 && u.second != "null") JSONObject(u.second).optString("id").takeIf { it.isNotEmpty() }?.let { myId = it }
            repeat(6) {
                if (myId.isNotEmpty()) return@repeat
                val id = (1..8).map { CODE_CHARS.random() }.joinToString("")
                val r = fb.req("PUT", "ids/$id", JSONObject.quote(fb.uid), mapOf("If-Match" to "null_etag"))
                when {
                    r.first == 200 -> myId = id
                    r.first == 401 || r.first == 403 -> throw IllegalStateException("Aturan database belum diperbarui untuk fitur Teman")
                    r.first != 412 -> throw IllegalStateException("Gagal membuat ID (kode ${r.first})")
                }
            }
            if (myId.isEmpty()) throw IllegalStateException("Gagal membuat ID, coba lagi")
            sp.edit().putString("id", myId).apply()
        }
        publishName()
        return myId
    }

    suspend fun publishName() { runCatching { fb.req("PUT", "users/${fb.uid}", JSONObject().put("name", nick().ifBlank { "Tamu" }.take(30)).put("id", myId).toString()) } }

    /** Tambah teman dari ID. Mengembalikan nama teman. */
    suspend fun add(raw: String): String {
        val id = norm(raw)
        require(id.length == 8) { "ID teman terdiri dari 8 karakter" }
        require(id != myId) { "Itu ID kamu sendiri" }
        val r = fb.req("GET", "ids/$id")
        require(r.first == 200 && r.second != "null") { "ID tidak ditemukan" }
        val uid = JSONArray("[${r.second}]").getString(0)
        require(list.none { it.uid == uid }) { "Sudah ada di daftar teman" }
        val u = fb.req("GET", "users/$uid")
        val name = if (u.first == 200 && u.second != "null") JSONObject(u.second).optString("name", "Teman") else "Teman"
        list = list + Friend(uid, id, name); save()
        return name
    }

    fun remove(uid: String) { list = list.filter { it.uid != uid }; read.remove(uid); save() }

    suspend fun messages(uid: String): List<Dm> {
        val r = fb.req("GET", "dm/${pair(uid)}", query = "&orderBy=%22\$key%22&limitToLast=80")
        check(r.first == 200) { "kode ${r.first}" }
        if (r.second == "null") return emptyList()
        val j = JSONObject(r.second)
        return j.keys().asSequence().sorted().map { k -> j.getJSONObject(k).let { Dm(k, it.optString("u"), it.optString("m")) } }.toList()
    }

    suspend fun send(uid: String, text: String): Boolean {
        val t = text.trim().take(500)
        if (t.isEmpty()) return true
        val r = runCatching { fb.req("POST", "dm/${pair(uid)}", JSONObject().put("u", fb.uid).put("m", t).put("t", SV).toString()) }.getOrNull()
        if (r?.first != 200) return false
        runCatching { fb.req("PUT", "inbox/$uid/${fb.uid}", SV.toString()) }
        return true
    }

    /** Teman yang mengirim pesan setelah chat-nya terakhir dibuka: uid -> waktu. */
    suspend fun unread(): Map<String, Long> {
        if (list.isEmpty()) return emptyMap()
        val r = fb.req("GET", "inbox/${fb.uid}")
        if (r.first != 200 || r.second == "null") return emptyMap()
        val j = JSONObject(r.second)
        return j.keys().asSequence().filter { k -> list.any { it.uid == k } && j.optLong(k) > read.optLong(k) }.associateWith { j.optLong(it) }
    }

    // + 1 menit toleransi selisih jam HP dengan server
    fun markRead(uid: String) { read.put(uid, System.currentTimeMillis() + 60_000); save() }
}

/** Bagian "Teman" di Profil. */
@Composable
fun FriendsSection(s: AppState, onChat: (String) -> Unit) {
    val fr = s.friends
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var idErr by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var unread by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var confirm by remember { mutableStateOf<Friend?>(null) }
    LaunchedEffect(Unit) {
        runCatching { fr.ensureId() }.onFailure { idErr = it.message ?: "Gagal menyiapkan ID" }
        unread = runCatching { fr.unread() }.getOrDefault(emptyMap())
    }
    val toast = { m: String -> android.widget.Toast.makeText(ctx, m, android.widget.Toast.LENGTH_LONG).show() }
    val add: () -> Unit = {
        val v = input
        scope.launch { runCatching { fr.add(v) }.onSuccess { toast("$it ditambahkan"); input = "" }.onFailure { toast(it.message ?: "Gagal") } }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        when {
            fr.myId.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ID kamu: ", color = C.Muted, fontSize = 14.sp)
                Text(fr.myId, color = C.Aqua, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 2.sp)
                Spacer(Modifier.width(6.dp))
                IconBtn(Ic.Copy, "Salin ID", {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("ID Aphodius", fr.myId))
                    toast("ID disalin. Kirim ke temanmu")
                }, size = 32.dp)
            }
            idErr.isNotEmpty() -> Text(idErr, color = Color(0xFFFFB454), fontSize = 12.sp)
            else -> Text("Menyiapkan ID…", color = C.Muted, fontSize = 13.sp)
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(input, { input = it.take(12) }, "ID teman (8 karakter)", Modifier.weight(1f), caps = true, onDone = add)
            Spacer(Modifier.width(8.dp))
            AButton("TAMBAH", null, true, onClick = add)
        }
        if (fr.list.isEmpty()) Text("Belum ada teman. Bagikan ID kamu, atau masukkan ID teman.", color = C.Subtle, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        fr.list.forEach { f ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).clickable { onChat(f.uid) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(f.name, 36)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(f.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("ID ${f.id}", color = C.Subtle, fontSize = 12.sp)
                }
                if (unread.containsKey(f.uid)) Box(Modifier.size(10.dp).clip(CircleShape).background(C.Aqua))
                Spacer(Modifier.width(8.dp))
                Text("CHAT", color = C.Aqua, fontWeight = FontWeight.Black, fontSize = 13.sp)
                IconBtn(Ic.Close, "Hapus teman", { confirm = f }, size = 32.dp)
            }
        }
    }
    confirm?.let { f ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = null }, containerColor = C.Surface,
            title = { Text("Hapus ${f.name}?", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("Riwayat chat tetap tersimpan di server.", color = C.Muted, fontSize = 13.sp) },
            confirmButton = { Text("HAPUS", color = C.Aqua, fontWeight = FontWeight.Black, fontSize = 13.sp, modifier = Modifier.clickable { fr.remove(f.uid); confirm = null }.padding(12.dp)) },
            dismissButton = { Text("BATAL", color = C.Muted, fontSize = 13.sp, modifier = Modifier.clickable { confirm = null }.padding(12.dp)) },
        )
    }
}

/** Chat pribadi dengan satu teman (diperbarui tiap 4 detik selama layar terbuka). */
@Composable
fun DmScreen(s: AppState, uid: String, onBack: () -> Unit) {
    val fr = s.friends
    val f = fr.list.firstOrNull { it.uid == uid } ?: Friend(uid, "", "Teman")
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msgs by remember { mutableStateOf<List<Dm>>(emptyList()) }
    var status by remember { mutableStateOf("ID ${f.id}") }
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    suspend fun reload() {
        runCatching { fr.messages(uid) }
            .onSuccess { if (it.lastOrNull()?.id != msgs.lastOrNull()?.id) msgs = it; if (it.isNotEmpty()) fr.markRead(uid); status = "ID ${f.id}" }
            .onFailure { status = if ((it.message ?: "").contains("40")) "Aturan database belum diperbarui untuk fitur Teman" else "Koneksi bermasalah, mencoba lagi…" }
    }
    LaunchedEffect(uid) { while (true) { reload(); delay(4000) } }
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) listState.scrollToItem(0) }
    val send: () -> Unit = {
        val v = draft
        if (v.isNotBlank()) {
            draft = ""
            scope.launch {
                if (fr.send(uid, v)) reload()
                else { if (draft.isEmpty()) draft = v; android.widget.Toast.makeText(ctx, "Pesan gagal terkirim. Coba lagi.", android.widget.Toast.LENGTH_LONG).show() }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(C.Navy).statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.Back, "Kembali", onBack)
            Spacer(Modifier.width(8.dp))
            Avatar(f.name, 36)
            Column(Modifier.padding(start = 10.dp)) {
                Text(f.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(status, color = C.Subtle, fontSize = 12.sp)
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp).clip(RoundedCornerShape(12.dp)).background(C.Surface).padding(horizontal = 10.dp),
            state = listState, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 10.dp),
        ) {
            items(msgs.asReversed(), key = { it.id }) { m ->
                val mine = m.uid == s.nobar.fb.uid
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    Text(m.text, color = Color.White, fontSize = 15.sp, modifier = Modifier.widthIn(max = 260.dp)
                        .clip(RoundedCornerShape(14.dp, 14.dp, if (mine) 4.dp else 14.dp, if (mine) 14.dp else 4.dp))
                        .background(if (mine) C.Aqua.copy(alpha = .22f) else C.SurfaceHigh).padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            if (msgs.isEmpty()) item { Text("Belum ada pesan. Sapa ${f.name}!", color = C.Subtle, fontSize = 14.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextInput(draft, { draft = it.take(500) }, "Tulis pesan…", Modifier.weight(1f), onDone = send)
            Spacer(Modifier.width(8.dp))
            IconBtn(Ic.Send, "Kirim", send, size = 44.dp, tint = C.Aqua)
        }
    }
}
