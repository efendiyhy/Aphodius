package id.sengkuni.aphodius

/* Pemutar native untuk Aphodius HD: antarmuka PC memanggil "play", film diputar dengan pemutar Android
   (TV: pemutar remote dari versi TV; tablet: pemutar lengkap versi HP). Progres dikirim balik ke antarmuka web. */

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject

object HdPlay {
    data class Req(val film: Film, val next: Film?, val n: Int)
    var req by mutableStateOf<Req?>(null)
    var running = false
    var emitFn: ((String, JSONObject) -> Unit)? = null
    private var n = 0
    private var state: AppState? = null
    fun state(ctx: Context) = state ?: AppState(ctx.applicationContext).also { state = it }
    fun emit(ch: String, d: JSONObject) { emitFn?.invoke(ch, d) }

    private fun film(j: JSONObject?) = j?.let { parseFilms(JSONObject().put("films", JSONArray().put(it)).toString()).first.firstOrNull() }

    /** Dari antarmuka web (benang latar): {film, next, seek, dur}. dur 0 = mulai dari awal. */
    fun start(ctx: Context, o: JSONObject) {
        val f = film(o.optJSONObject("film")) ?: return
        val next = film(o.optJSONObject("next"))
        val seek = o.optLong("seek"); val dur = o.optLong("dur")
        Handler(Looper.getMainLooper()).post {
            val s = state(ctx)
            // posisi lanjut milik antarmuka web jadi acuan pemutar native
            if (dur > 0) s.saveProgress(f.id, seek, dur) else s.progress.remove(f.id)
            req = Req(f, next, ++n)
            if (!running) ctx.startActivity(Intent(ctx, HdPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

class HdPlayerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HdPlay.running = true
        val s = HdPlay.state(this)
        val tv = (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        setContent { AphodiusTheme { CompositionLocalProvider(LocalApp provides s) { Host(s, tv) } } }
    }

    override fun onDestroy() { HdPlay.running = false; if (isFinishing && HdPlay.req != null) { HdPlay.req = null; HdPlay.emit("player:closed", JSONObject()) }; super.onDestroy() }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = TvKeys.hook?.invoke(event) == true || super.dispatchKeyEvent(event)

    @Composable
    private fun Host(s: AppState, tv: Boolean) {
        val r = HdPlay.req
        if (r == null) { LaunchedEffect(Unit) { finish() }; return }
        key(r.n) {
            DisposableEffect(Unit) {
                onDispose {   // berjalan setelah pemutar menyimpan posisi terakhirnya
                    s.progress[r.film.id]?.let { p -> HdPlay.emit("player:progress", JSONObject().put("id", r.film.id).put("pos", p.pos).put("dur", p.dur)) }
                    if (HdPlay.req == null) HdPlay.emit("player:closed", JSONObject())
                }
            }
            val close = { HdPlay.req = null }
            val next = { HdPlay.emit("player:next", JSONObject().put("id", r.film.id)) }
            BackHandler { close() }
            if (tv) TvPlayer(r.film, r.film, r.next != null, s, onBack = close, onNext = next)
            else PlayerScreen(r.film, r.next, s, onBack = close, onNext = { next() })
        }
    }
}
