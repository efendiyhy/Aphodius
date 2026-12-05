package id.sengkuni.aphodius

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// Data film disimpan web Master Stream di repo master-stream-data (harus berstatus public agar bisa dibaca aplikasi).
val DATA_URLS = listOf(
    "https://raw.githubusercontent.com/efendiyhy/master-stream-data/main/data.json",
)
private const val EXTRA_HASH = "9b9ea8122c0bc2f76051bf30aab683d4639115251e2348fbb1b059032aaa0577"
private const val ADULTS_HASH = "f9df6085f1c1e0a24a806a19428ff92a5f5ad23dd4fe1ada92275c470b04bfb0"
const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

data class Episode(val n: Int, val title: String, val link: String)

data class Film(
    val id: String,
    val link: String,
    val name: String,
    val year: Int?,
    val genres: List<String>,
    val poster: String,
    val added: Long,
    val synopsis: String = "",
    val country: String = "",
    val type: String = "film",          // "film" atau "series"
    val popular: Boolean = false,
    val recommended: Boolean = false,
    val rating: Double = 0.0,
    val episodes: List<Episode> = emptyList(),
) {
    val isSeries: Boolean get() = type.equals("series", ignoreCase = true)
    /** Film dewasa: bergenre 21+ (disembunyikan kecuali fitur Adults aktif). */
    /** Genre "Extraordinary": hanya tampil di menu sendiri saat fitur Extraordinary aktif. */
    val isExtra: Boolean get() = genres.any { it.trim().equals("Extraordinary", ignoreCase = true) }
    val isAdult: Boolean get() = genres.any { it.trim().equals("21+", ignoreCase = true) }
}

data class Prog(val pos: Long, val dur: Long, val ts: Long) {
    val frac: Float get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
}

/** GitHub API (selalu segar, tidak lewat cache CDN 5 menit milik raw.githubusercontent.com). */
const val API_URL = "https://api.github.com/repos/efendiyhy/master-stream-data/contents/data.json"
private var apiEtag: String? = null

/** Mengembalikan isi data.json, atau null bila belum berubah (304). */
fun fetchApi(timeoutMs: Int = 15000): String? {
    val c = URL(API_URL).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "application/vnd.github.raw+json")
        c.setRequestProperty("Cache-Control", "no-cache")
        apiEtag?.let { c.setRequestProperty("If-None-Match", it) }
        val code = c.responseCode
        if (code == 304) return null
        if (code !in 200..299) throw java.io.IOException("HTTP $code")
        apiEtag = c.getHeaderField("ETag")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

fun httpGet(url: String, timeoutMs: Int = 15000): String {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "application/json,text/plain,*/*")
        c.setRequestProperty("Cache-Control", "no-cache")
        val code = c.responseCode
        if (code !in 200..299) throw java.io.IOException("HTTP $code")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

fun parseFilms(text: String): Pair<List<Film>, List<String>> {
    val o = JSONObject(text)
    val arr = o.optJSONArray("films") ?: JSONArray()
    val films = ArrayList<Film>()
    for (i in 0 until arr.length()) {
        val f = arr.optJSONObject(i) ?: continue
        val link = f.optString("link", "")
        val name = f.optString("name", "")
        if (link.isBlank() || name.isBlank()) continue
        val g = ArrayList<String>()
        f.optJSONArray("genres")?.let { ga -> for (j in 0 until ga.length()) g.add(ga.optString(j)) }
        val poster = if (f.isNull("poster")) "" else f.optString("poster", "")
        val eps = ArrayList<Episode>()
        f.optJSONArray("episodes")?.let { ea ->
            for (j in 0 until ea.length()) {
                val e = ea.optJSONObject(j) ?: continue
                val el = e.optString("link", "")
                if (el.isBlank()) continue
                eps.add(Episode(e.optInt("n", j + 1), e.optString("title", "").ifBlank { "Episode ${e.optInt("n", j + 1)}" }, el))
            }
            eps.sortBy { it.n }
        }
        films.add(
            Film(
                id = f.optString("id").ifBlank { link },
                link = link,
                name = name,
                year = if (f.isNull("year") || !f.has("year")) null else f.optInt("year").takeIf { it > 0 },
                genres = g,
                poster = poster,
                added = f.optLong("added", 0L),
                synopsis = if (f.isNull("synopsis")) "" else f.optString("synopsis", "").trim(),
                country = if (f.isNull("country")) "" else f.optString("country", "").trim(),
                type = if (f.isNull("type")) "film" else f.optString("type", "film").trim().lowercase(),
                popular = f.optBoolean("popular", false),
                recommended = f.optBoolean("recommended", false),
                rating = f.optDouble("rating", 0.0).let { if (it.isNaN()) 0.0 else it },
                episodes = eps,
            )
        )
    }
    val genres = ArrayList<String>()
    o.optJSONArray("genres")?.let { ga -> for (j in 0 until ga.length()) genres.add(ga.optString(j)) }
    return films to genres
}

class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("aphodius", Context.MODE_PRIVATE)
    var cachedJson: String?
        get() = sp.getString("cache", null)
        set(v) { sp.edit().putString("cache", v).apply() }
    var quality: Int
        get() = sp.getInt("quality", 0)
        set(v) { sp.edit().putInt("quality", v).apply() }
    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) { sp.edit().putFloat("speed", v).apply() }
    /** Persen bagian atas video yang dipotong (menyembunyikan banner/iklan di atas video). */
    var cropOn: Boolean
        get() = sp.getBoolean("cropOn", false)
        set(v) { sp.edit().putBoolean("cropOn", v).apply() }
    /** Inset crop (0..0.45) dari tepi kiri, atas, kanan, bawah. */
    var crop: List<Float>
        get() = (sp.getString("crop", "0,0,0,0") ?: "0,0,0,0").split(",").mapNotNull { it.toFloatOrNull() }.let { if (it.size == 4) it else listOf(0f, 0f, 0f, 0f) }
        set(v) { sp.edit().putString("crop", v.joinToString(",")).apply() }
    var nickname: String
        get() = sp.getString("nickname", "") ?: ""
        set(v) { sp.edit().putString("nickname", v).apply() }
    var pinSalt: String
        get() = sp.getString("pinSalt", "") ?: ""
        set(v) { sp.edit().putString("pinSalt", v).apply() }
    var pinHash: String
        get() = sp.getString("pinHash", "") ?: ""
        set(v) { sp.edit().putString("pinHash", v).apply() }
    var hiddenCont: Set<String>
        get() = sp.getStringSet("hiddenCont", emptySet()) ?: emptySet()
        set(v) { sp.edit().putStringSet("hiddenCont", v).apply() }
    var skipSec: Int
        get() = sp.getInt("skipSec", 10)
        set(v) { sp.edit().putInt("skipSec", v).apply() }
    var mobileQuality: Int
        get() = sp.getInt("mobileQuality", 480)
        set(v) { sp.edit().putInt("mobileQuality", v).apply() }
    var hintSeen: Boolean
        get() = sp.getBoolean("hintSeen", false)
        set(v) { sp.edit().putBoolean("hintSeen", v).apply() }
    var floatChat: Boolean
        get() = sp.getBoolean("floatChat", true)
        set(v) { sp.edit().putBoolean("floatChat", v).apply() }
    var duck: Boolean
        get() = sp.getBoolean("duck", true)
        set(v) { sp.edit().putBoolean("duck", v).apply() }
    var thumbPoster: Boolean
        get() = sp.getBoolean("thumbPoster", true)
        set(v) { sp.edit().putBoolean("thumbPoster", v).apply() }
    var surround: Boolean
        get() = sp.getBoolean("surround", false)
        set(v) { sp.edit().putBoolean("surround", v).apply() }
    var eq: List<Float>
        get() = (sp.getString("eq", "0,0,0,0,0") ?: "").split(",").mapNotNull { it.toFloatOrNull() }.let { if (it.size == 5) it else EQ_FLAT }
        set(v) { sp.edit().putString("eq", v.joinToString(",")).apply() }
    var adults: Boolean
        get() = sp.getBoolean("adults", false)
        set(v) { sp.edit().putBoolean("adults", v).apply() }
    var extra: Boolean
        get() = sp.getBoolean("extra", false)
        set(v) { sp.edit().putBoolean("extra", v).apply() }
    var theme: String
        get() = sp.getString("theme", "samudra") ?: "samudra"
        set(v) { sp.edit().putString("theme", v).apply() }
    var biometric: Boolean
        get() = sp.getBoolean("biometric", false)
        set(v) { sp.edit().putBoolean("biometric", v).apply() }
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) { sp.edit().putLong("lastUpdateCheck", v).apply() }
    fun favs(): Set<String> = sp.getStringSet("favs", emptySet())!!.toSet()
    fun saveFavs(s: Set<String>) { sp.edit().putStringSet("favs", s).apply() }
    fun progress(): Map<String, Prog> {
        val o = JSONObject(sp.getString("progress", "{}") ?: "{}")
        val m = HashMap<String, Prog>()
        for (k in o.keys()) {
            val a = o.optJSONArray(k) ?: continue
            m[k] = Prog(a.optLong(0), a.optLong(1), a.optLong(2))
        }
        return m
    }
    fun saveProgress(m: Map<String, Prog>) {
        val o = JSONObject()
        for ((k, v) in m) o.put(k, JSONArray().put(v.pos).put(v.dur).put(v.ts))
        sp.edit().putString("progress", o.toString()).apply()
    }
}

class AppState(ctx: Context) {
    val store = Store(ctx)
    val nobar = Nobar(ctx)
    val friends by lazy { Friends(ctx, nobar.fb) { nickname } }
    val calls by lazy { Calls(ctx, nobar.fb, friends, { nickname }, { nobar.room != null }) }
    var crashInfo by mutableStateOf<String?>(null)
    /** Kode ruangan dari link undangan aphodius://join/KODE, menunggu diproses setelah aplikasi siap. */
    var pendingJoin by mutableStateOf<String?>(null)
    var allFilms by mutableStateOf<List<Film>>(emptyList())
    var surround by mutableStateOf(store.surround)
    var floatChat by mutableStateOf(store.floatChat)
    var duck by mutableStateOf(store.duck)
    var skipSec by mutableStateOf(store.skipSec)
    var hiddenCont by mutableStateOf(store.hiddenCont)
    /** Catatan singkat hasil muat ulang ("3 film baru"), hilang sendiri di Beranda. */
    var refreshNote by mutableStateOf("")
    var mobileQuality by mutableStateOf(store.mobileQuality)
    var hintSeen by mutableStateOf(store.hintSeen)
    var thumbPoster by mutableStateOf(store.thumbPoster.also { Thumbs.enabled = it })
    var eq by mutableStateOf(store.eq)
    var adults by mutableStateOf(store.adults && store.pinHash.isNotEmpty())
    /** Daftar yang tampil: film 21+ disembunyikan bila Adults mati. */
    private val visible: List<Film> get() = if (adults) allFilms else allFilms.filter { !it.isAdult }
    var extra by mutableStateOf(store.extra && store.pinHash.isNotEmpty())
    /** Extraordinary sudah dibuka dengan PIN di sesi ini; ditutup lagi saat pindah tab atau aplikasi terkunci. */
    var extraOpen by mutableStateOf(false)
    var theme by mutableStateOf(store.theme.also { C.pal = THEMES[it] ?: THEMES.getValue("samudra") })
    fun setThemePref(k: String) { theme = k; store.theme = k; C.pal = THEMES[k] ?: THEMES.getValue("samudra") }
    /** Film biasa: film Extraordinary tidak pernah bercampur di sini. */
    val films: List<Film> get() = visible.filter { !it.isExtra }
    /** Film Extraordinary: hanya ada bila fitur aktif. */
    val extraFilms: List<Film> get() = if (extra) visible.filter { it.isExtra } else emptyList()
    var genres by mutableStateOf<List<String>>(emptyList())
    var loaded by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var netError by mutableStateOf(false)
    var lastError by mutableStateOf("")
    var lastRefresh = 0L
    var favs by mutableStateOf(store.favs())
    val progress = mutableStateMapOf<String, Prog>().also { it.putAll(store.progress()) }
    var quality by mutableStateOf(store.quality)
    var speed by mutableStateOf(store.speed)
    var cropOn by mutableStateOf(store.cropOn)
    var crop by mutableStateOf(store.crop)
    var nickname by mutableStateOf(store.nickname)
    var lockEnabled by mutableStateOf(store.pinHash.isNotEmpty())
    var biometric by mutableStateOf(store.biometric)
    var update by mutableStateOf<UpdateInfo?>(null)

    fun find(id: String): Film? = (films + extraFilms).firstOrNull { it.id == id }

    /** Progres terakhir sebuah judul. Untuk series: episode yang terakhir ditonton. */
    fun lastProg(f: Film): Prog? =
        if (f.isSeries) progress.filterKeys { it.startsWith(f.id + "#") }.values.maxByOrNull { it.ts } else progress[f.id]

    fun epFilm(f: Film, i: Int): Film {
        val e = f.episodes[i]
        return f.copy(id = "${f.id}#${e.n}", link = e.link, name = "${f.name} • Ep ${e.n}", type = "film", episodes = emptyList())
    }

    /** Indeks episode yang sebaiknya diputar: lanjutkan yang terakhir, atau episode berikutnya bila sudah selesai. */
    fun resumeEp(f: Film): Int {
        if (f.episodes.isEmpty()) return -1
        val best = f.episodes.indices.mapNotNull { i -> progress[epFilm(f, i).id]?.let { i to it } }.maxByOrNull { it.second.ts } ?: return 0
        return if (best.second.frac > 0.95f) (best.first + 1).coerceAtMost(f.episodes.lastIndex) else best.first
    }

    private fun apply(text: String): Boolean = try {
        val (f, g) = parseFilms(text)
        val before = allFilms.map { it.id }.toSet()
        allFilms = f.sortedByDescending { it.added }
        if (before.isNotEmpty()) {
            val n = allFilms.count { it.id !in before }
            if (n > 0) refreshNote = "$n film baru masuk"
        }
        genres = g
        loaded = true
        true
    } catch (e: Exception) {
        false
    }

    fun loadCache() { store.cachedJson?.let { apply(it) } }

    /** Ambil data terbaru dari web Master Stream. Mencoba beberapa alamat; hasil terakhir yang valid dipakai. */
    suspend fun refresh() {
        if (refreshing) return
        refreshing = true
        var err = ""
        try {
            val t = System.currentTimeMillis()
            // Jalur cepat: API GitHub + ETag (perubahan web terlihat dalam hitungan detik)
            try {
                val text = withContext(Dispatchers.IO) { fetchApi() }?.trim()
                if (text == null) { netError = false; lastError = ""; lastRefresh = System.currentTimeMillis(); return }
                if (text.startsWith("{") && apply(text)) {
                    store.cachedJson = text
                    netError = false
                    lastError = ""
                    lastRefresh = System.currentTimeMillis()
                    return
                }
            } catch (e: Exception) {
                err = "api.github.com: ${e.message ?: e.javaClass.simpleName}"
            }
            for (base in DATA_URLS) {
                try {
                    val text = withContext(Dispatchers.IO) { httpGet("$base?t=$t") }.trim()
                    if (!text.startsWith("{")) { err = "Respons bukan JSON dari ${base.substringAfter("//").substringBefore("/")}"; continue }
                    if (apply(text)) {
                        store.cachedJson = text
                        netError = false
                        lastError = ""
                        lastRefresh = System.currentTimeMillis()
                        return
                    } else err = "Format data tidak dikenali"
                } catch (e: Exception) {
                    err = "${base.substringAfter("//").substringBefore("/")}: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            netError = true
            lastError = err
        } finally {
            refreshing = false
        }
    }

    fun toggleFav(id: String) {
        if (find(id)?.isExtra == true) return // film Extraordinary tidak boleh masuk Daftarku
        favs = if (id in favs) favs - id else favs + id
        store.saveFavs(favs)
    }

    fun saveProgress(id: String, pos: Long, dur: Long) {
        if (dur <= 0) return
        progress[id] = Prog(pos, dur, System.currentTimeMillis())
        if (hiddenCont.isNotEmpty()) { val base = id.substringBefore('#'); if (base in hiddenCont) { hiddenCont = hiddenCont - base; store.hiddenCont = hiddenCont } }
        store.saveProgress(progress.toMap())
    }

    fun setQualityPref(q: Int) { quality = q; store.quality = q }
    fun setSpeedPref(s: Float) { speed = s; store.speed = s }
    val hasCrop: Boolean get() = crop.any { it > 0.001f }
    fun useCrop(b: Boolean) { cropOn = b; store.cropOn = b }
    /** Sembunyikan dari "Lanjutkan Menonton" tanpa menghapus riwayat. */
    fun hideFromContinue(f: Film) { hiddenCont = hiddenCont + f.id; store.hiddenCont = hiddenCont }
    fun removeHistory(key: String) { progress.remove(key); store.saveProgress(progress.toMap()) }
    fun clearHistory() { progress.clear(); store.saveProgress(emptyMap()) }
    /** Dipakai item 1 (jeda tenggang PIN): tandai bahwa aplikasi sengaja membuka aplikasi lain. */
    var graceUntil = 0L
    fun suppressLock() { graceUntil = System.currentTimeMillis() + 60_000L }
    fun updateSkip(v: Int) { skipSec = v; store.skipSec = v }
    fun updateMobileQuality(v: Int) { mobileQuality = v; store.mobileQuality = v }
    fun markHintSeen() { hintSeen = true; store.hintSeen = true }

    /** Top 10: film berating bagus (7,0 ke atas), diacak per hari (urutan sama sepanjang hari). Kurang dari 10 -> dilengkapi yang ratingnya tertinggi. */
    fun top10(list: List<Film>): List<Film> {
        val day = (System.currentTimeMillis() + java.util.TimeZone.getDefault().rawOffset) / 86_400_000L
        val (good, rest) = list.partition { it.rating >= 7.0 }
        return (good.sortedBy { it.id }.shuffled(java.util.Random(day)) + rest.sortedByDescending { it.rating }).take(10)
    }

    /** "Karena kamu menonton X": judul terakhir yang ditonton + judul lain bergenre sama yang belum ditonton. */
    fun becauseWatched(list: List<Film>): Pair<Film, List<Film>>? {
        val last = list.mapNotNull { f -> lastProg(f)?.let { f to it.ts } }.maxByOrNull { it.second }?.first ?: return null
        val g = last.genres.map { it.trim().lowercase() }.toSet() - setOf("21+", "extraordinary", "hd")
        val more = list.filter { it.id != last.id && lastProg(it) == null && it.genres.any { x -> x.trim().lowercase() in g } }
        return if (more.size >= 2) last to more else null
    }

    /** Film berikutnya: genre yang sama (utamakan yang belum ditonton), lalu Daftarku, lalu urutan daftar. */
    fun nextFor(f: Film): Film? {
        val pool = (if (f.isExtra) extraFilms else films).filter { !it.isSeries && it.id != f.id }
        if (pool.isEmpty()) return null
        fun done(x: Film) = (progress[x.id]?.frac ?: 0f) > 0.95f
        val g = f.genres.map { it.trim().lowercase() }.toSet() - setOf("21+", "extraordinary")
        val same = pool.map { it to it.genres.count { x -> x.trim().lowercase() in g } }.filter { it.second > 0 }
            .sortedWith(compareBy<Pair<Film, Int>>({ done(it.first) }, { -it.second }))
        if (same.isNotEmpty()) return same.first().first
        pool.filter { it.id in favs }.sortedBy { done(it) }.firstOrNull()?.let { return it }
        val idx = (if (f.isExtra) extraFilms else films).indexOfFirst { it.id == f.id }
        val all = if (f.isExtra) extraFilms else films
        return all.drop(idx + 1).firstOrNull { !it.isSeries } ?: pool.first()
    }
    fun updateFloatChat(b: Boolean) { floatChat = b; store.floatChat = b }
    fun updateDuck(b: Boolean) { duck = b; store.duck = b }
    fun updateSurround(b: Boolean) { surround = b; store.surround = b }
    fun updateThumbPoster(b: Boolean) { thumbPoster = b; store.thumbPoster = b; Thumbs.enabled = b }
    fun updateEq(l: List<Float>) { eq = l; store.eq = l }
    fun saveCrop(c: List<Float>) { crop = c; store.crop = c; useCrop(c.any { it > 0.001f }) }
    fun clearCrop() { crop = listOf(0f, 0f, 0f, 0f); store.crop = crop; useCrop(false) }
    fun saveNickname(n: String) { nickname = n.trim(); store.nickname = nickname; if (friends.myId.isNotEmpty()) kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { friends.publishName() } }
    fun setBiometricPref(b: Boolean) { biometric = b; store.biometric = b }

    fun setPin(pin: String) {
        val salt = java.util.UUID.randomUUID().toString()
        store.pinSalt = salt
        store.pinHash = hashPin(salt, pin)
        lockEnabled = true
    }
    fun checkPin(pin: String): Boolean = store.pinHash.isNotEmpty() && hashPin(store.pinSalt, pin) == store.pinHash
    fun clearPin() { store.pinHash = ""; store.pinSalt = ""; lockEnabled = false; setBiometricPref(false); enableAdults(false); enableExtra(false) }
    fun enableExtra(on: Boolean) { extraOpen = false; val v = on && lockEnabled; extra = v; store.extra = v }
    fun checkExtraPassword(pw: String): Boolean =
        java.security.MessageDigest.getInstance("SHA-256").digest(pw.trim().toByteArray()).joinToString("") { "%02x".format(it) } == EXTRA_HASH
    fun enableAdults(on: Boolean) { val v = on && lockEnabled; adults = v; store.adults = v }
    /** Password fitur Adults = password web Master Stream (disimpan sebagai hash). */
    fun checkAdultsPassword(pw: String): Boolean =
        java.security.MessageDigest.getInstance("SHA-256").digest(pw.trim().toByteArray()).joinToString("") { "%02x".format(it) } == ADULTS_HASH
    private fun hashPin(salt: String, pin: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }
}
