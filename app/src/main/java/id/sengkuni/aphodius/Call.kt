package id.sengkuni.aphodius

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.VideoTrack

data class Incoming(val from: String, val name: String, val cid: String, val t: Long)

/**
 * Panggilan video 1-lawan-1 antar teman. Protokol sama dengan Windows:
 * call/<yang ditelepon> = {from, n, st: ring|acc, cid, t}; sinyal WebRTC di csig/<pair>/<tujuan>/<id> = {from, cid, type, data}.
 * Memakai VoiceEngine yang sama dengan nobar.
 */
class CallSession(val fb: Fb, val peer: String, val name: String, val cid: String, val caller: Boolean, ctx: Context, private val io: CoroutineScope) : RtcHost {
    override val me: String get() = fb.uid
    override var micOn by mutableStateOf(true)
    override var camOn by mutableStateOf(true)
    override var localVideo by mutableStateOf<VideoTrack?>(null)
    override val videos = mutableStateMapOf<String, VideoTrack>()
    override val peerState = mutableStateMapOf<String, String>()
    override var voiceError by mutableStateOf("")
    var status by mutableStateOf("")
    var connected by mutableStateOf(false)
    var job: Job? = null
    var offered = false
    var ringStart = 0L
    val pair: String get() = if (me < peer) "${me}_$peer" else "${peer}_$me"
    val engine = VoiceEngine(ctx, this)

    override fun sendSig(to: String, type: String, data: String) {
        val id = "${System.currentTimeMillis()}_${(Math.random() * 1000).toInt()}"
        val body = JSONObject().put("from", me).put("cid", cid).put("type", type).put("data", data).toString()
        io.launch { runCatching { fb.req("PUT", "csig/$pair/$to/$id", body) } }
    }

    override fun voiceFailed(msg: String) { voiceError = msg; status = "Gagal: $msg" }
}

class Calls(private val ctx: Context, private val fb: Fb, private val friends: Friends, private val nick: () -> String, private val inRoom: () -> Boolean) {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var cur by mutableStateOf<CallSession?>(null)
        private set
    var incoming by mutableStateOf<Incoming?>(null)
        private set
    private var tone: ToneGenerator? = null
    private var ringJob: Job? = null
    private var ringtone: android.media.Ringtone? = null

    private fun toast(m: String) { android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(ctx, m, android.widget.Toast.LENGTH_LONG).show() } }

    private fun ring(on: Boolean, incomingCall: Boolean = false) {
        ringJob?.cancel(); ringJob = null
        runCatching { ringtone?.stop() }; ringtone = null
        runCatching { tone?.release() }; tone = null
        if (!on) return
        if (incomingCall) runCatching { ringtone = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)).also { it.play() } }
        else ringJob = io.launch {
            val t = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 50) }.getOrNull() ?: return@launch
            tone = t
            while (isActive) { t.startTone(ToneGenerator.TONE_SUP_RINGTONE, 1200); delay(3000) }
        }
    }

    fun start(f: Friend) {
        if (cur != null) return toast("Sedang dalam panggilan")
        if (inRoom()) return toast("Keluar dari ruangan nobar dulu untuk menelepon")
        io.launch {
            val c = CallSession(fb, f.uid, f.name, Math.random().toString().substring(2, 10), true, ctx, io)
            cur = c; c.status = "Menyiapkan kamera…"
            try {
                fb.token()
                val ex = fb.req("GET", "call/${f.uid}")
                if (ex.first == 200 && ex.second != "null") {
                    val j = JSONObject(ex.second)
                    if (j.optString("from") != fb.uid && System.currentTimeMillis() - j.optLong("t") < 60_000) { cur = null; return@launch toast("${f.name} sedang dalam panggilan lain") }
                }
                c.engine.setCam(true); c.engine.start(emptyList())
                val w = fb.req("PUT", "call/${f.uid}", JSONObject().put("from", fb.uid).put("n", nick().ifBlank { "Tamu" }.take(30)).put("st", "ring").put("cid", c.cid).put("t", SV).toString())
                check(w.first == 200) { "Server menolak panggilan (kode ${w.first})" }
                c.status = "Memanggil ${f.name}…"; c.ringStart = System.currentTimeMillis(); ring(true); loop(c)
            } catch (e: Throwable) { end(e.message ?: "Panggilan gagal") }
        }
    }

    fun accept() {
        val inc = incoming ?: return
        ring(false); incoming = null
        if (cur != null) return
        io.launch {
            val c = CallSession(fb, inc.from, inc.name, inc.cid, false, ctx, io)
            cur = c; c.status = "Menyambung…"
            try {
                c.engine.setCam(true); c.engine.start(emptyList())
                fb.req("PUT", "call/${fb.uid}", JSONObject().put("from", inc.from).put("n", inc.name).put("st", "acc").put("cid", inc.cid).put("t", inc.t).toString())
                loop(c)
            } catch (e: Throwable) { end(e.message ?: "Panggilan gagal") }
        }
    }

    fun decline() { ring(false); incoming = null; io.launch { runCatching { fb.req("DELETE", "call/${fb.uid}") } } }

    private fun loop(c: CallSession) {
        c.job = io.launch {
            while (isActive && cur === c) {
                runCatching { tick(c) }
                delay(900)
            }
        }
    }

    private suspend fun tick(c: CallSession) {
        val node = if (c.caller) c.peer else fb.uid
        val r = fb.req("GET", "call/$node")
        val j = if (r.first == 200 && r.second != "null") JSONObject(r.second) else null
        if (j == null || j.optString("cid") != c.cid) { end(if (c.caller && !c.connected) "Panggilan ditolak" else "Panggilan selesai", remote = true); return }
        if (c.caller && j.optString("st") == "acc" && !c.offered) { c.offered = true; ring(false); c.status = "Menyambung…"; c.engine.offerTo(c.peer) }
        if (c.caller && j.optString("st") == "ring" && System.currentTimeMillis() - c.ringStart > 45_000) { end("Tidak dijawab"); return }
        val s = fb.req("GET", "csig/${c.pair}/${fb.uid}")
        if (s.first == 200 && s.second != "null") {
            val sj = JSONObject(s.second)
            sj.keys().asSequence().sorted().toList().forEach { k ->
                val o = sj.getJSONObject(k)
                runCatching { fb.req("DELETE", "csig/${c.pair}/${fb.uid}/$k") }
                if (o.optString("cid") == c.cid) c.engine.onSignal(o.optString("from"), o.optString("type"), o.optString("data"))
            }
        }
        val st = c.peerState[c.peer]
        if (st == "ok") { c.connected = true; c.status = "" }
        else if (st == "gagal" && c.connected) c.status = "Koneksi terputus, menyambung ulang…"
    }

    fun end(msg: String? = null, remote: Boolean = false) {
        val c = cur ?: return
        cur = null; ring(false); incoming = null
        c.job?.cancel()
        runCatching { c.engine.stop() }
        if (!remote) io.launch { runCatching { fb.req("DELETE", "call/${if (c.caller) c.peer else fb.uid}") } }
        if (msg != null) toast(msg)
    }

    /** Pantau panggilan masuk tiap 3 detik selama aplikasi hidup dan punya teman. */
    suspend fun watch() {
        while (true) {
            delay(3000)
            if (friends.list.isEmpty() || fb.uid.isEmpty() || cur != null) continue
            runCatching {
                val r = fb.req("GET", "call/${fb.uid}")
                val j = if (r.first == 200 && r.second != "null") JSONObject(r.second) else null
                val from = j?.optString("from") ?: ""
                val f = friends.list.firstOrNull { it.uid == from }
                if (j != null && j.optString("st") == "ring" && f != null && Math.abs(System.currentTimeMillis() - j.optLong("t")) < 90_000) {
                    if (incoming?.cid != j.optString("cid")) {
                        incoming = Incoming(from, j.optString("n", f.name), j.optString("cid"), j.optLong("t")); ring(true, true)
                        Notify.show(ctx, "📞 ${f.name}", "Panggilan video masuk", 7001)
                    }
                } else if (incoming != null) { incoming = null; ring(false) }
            }
        }
    }
}

private fun needPerms(ctx: Context) = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

/** Aksi "telepon teman": minta izin kamera + mik bila perlu, lalu mulai panggilan. */
@Composable
fun rememberCallAction(s: AppState): (Friend) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<Friend?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val f = pending; pending = null
        if (f != null && r.values.all { it }) s.calls.start(f) else android.widget.Toast.makeText(ctx, "Panggilan video butuh izin kamera dan mikrofon", android.widget.Toast.LENGTH_LONG).show()
    }
    return { f -> val need = needPerms(ctx); if (need.isEmpty()) s.calls.start(f) else { pending = f; launcher.launch(need.toTypedArray()) } }
}

/** Panggilan masuk (kartu di atas) dan layar panggilan penuh. Dipasang sekali di akar aplikasi. */
@Composable
fun CallOverlay(s: AppState) {
    val calls = s.calls
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) calls.accept() else { calls.decline(); android.widget.Toast.makeText(ctx, "Panggilan video butuh izin kamera dan mikrofon", android.widget.Toast.LENGTH_LONG).show() }
    }
    calls.cur?.let { CallScreen(it, calls) }
    if (calls.cur == null) calls.incoming?.let { inc ->
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp).clip(RoundedCornerShape(16.dp)).background(C.Surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(inc.name, 48)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(inc.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Panggilan video masuk…", color = C.Muted, fontSize = 12.sp)
            }
            Text("TOLAK", color = Color(0xFFFF6B6B), fontWeight = FontWeight.Black, fontSize = 13.sp, modifier = Modifier.clickable { calls.decline() }.padding(10.dp))
            Text("TERIMA", color = C.Aqua, fontWeight = FontWeight.Black, fontSize = 13.sp, modifier = Modifier.clickable { val need = needPerms(ctx); if (need.isEmpty()) calls.accept() else launcher.launch(need.toTypedArray()) }.padding(10.dp))
        }
    }
}

@Composable
private fun CallScreen(c: CallSession, calls: Calls) {
    BackHandler { } // keluar hanya lewat tombol akhiri supaya tidak tak sengaja memutus
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val remote = c.videos[c.peer]
        if (remote != null) key(remote) { VideoTile(remote, false, c.name, Modifier.fillMaxSize()) }
        else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) { Avatar(c.name, 96) }
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(c.name, fontSize = 24.sp, fontWeight = FontWeight.Black)
            val msg = c.voiceError.ifEmpty { c.status }
            if (msg.isNotEmpty()) Text(msg, color = C.Muted, fontSize = 13.sp)
        }
        c.localVideo?.takeIf { c.camOn }?.let { lv -> key(lv) { VideoTile(lv, true, "Kamu", Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 130.dp).size(100.dp, 140.dp)) } }
        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            IconBtn(if (c.micOn) Ic.Mic else Ic.MicOff, "Mik", { c.micOn = !c.micOn; c.engine.setMic(c.micOn) }, glass = true, size = 58.dp)
            IconBtn(if (c.camOn) Ic.Cam else Ic.CamOff, "Kamera", { c.camOn = !c.camOn; c.engine.setCam(c.camOn) }, glass = true, size = 58.dp)
            Box(Modifier.size(58.dp).clip(CircleShape).background(Color(0xFFE53935)).clickable { calls.end("Panggilan diakhiri") }, contentAlignment = Alignment.Center) { androidx.compose.material3.Icon(Ic.Close, "Akhiri", tint = Color.White) }
        }
    }
}
