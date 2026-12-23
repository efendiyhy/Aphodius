package id.sengkuni.aphodius

/* Aphodius untuk Android TV: Activity sendiri (LEANBACK_LAUNCHER), UI 10-kaki yang sepenuhnya digerakkan remote.
   Data, tema, ekstraktor, progres tonton dan pembaruan memakai kode yang sama dengan versi HP. */

import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as MC
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Pemutar TV membaca tombol remote langsung dari Activity (sebelum sistem fokus), agar OK/kiri/kanan/media selalu sampai. */
object TvKeys { var hook: ((KeyEvent) -> Boolean)? = null }

class TvActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        val s = AppState(applicationContext)
        setContent { AphodiusTheme { CompositionLocalProvider(LocalApp provides s) { TvApp(s) } } }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = TvKeys.hook?.invoke(event) == true || super.dispatchKeyEvent(event)
}

private sealed interface TvRoute {
    data class Detail(val id: String) : TvRoute
    data class Play(val id: String, val ep: Int) : TvRoute
}

private enum class TvTab(val label: String, val icon: ImageVector) {
    Search("Cari", Ic.Search), Home("Beranda", Ic.Home), Movie("Film", Ic.Play), Series("Series", Ic.Series), MyList("Daftarku", Ic.Bookmark), Settings("Pengaturan", Ic.More)
}

/** Ingatan fokus & posisi gulir: kembali dari detail/pemutar, fokus jatuh lagi di kartu yang tadi dipilih. */
private class TvNav {
    var focused by mutableStateOf<Film?>(null)
    var restore: String? = "start"   // kunci kartu yang harus difokus lagi saat layar tampil
    var clicked: String? = null        // kartu terakhir yang dipilih
    val back = ArrayList<String?>()    // kartu asal untuk tiap layar di tumpukan
    val rows = HashMap<String, LazyListState>()
    val grids = HashMap<String, LazyGridState>()
    val home = LazyListState()
    fun row(k: String) = rows.getOrPut(k) { LazyListState() }
    fun grid(k: String) = grids.getOrPut(k) { LazyGridState() }
}

/** Sorotan fokus remote: gradasi aqua -> ungu -> merah muda (sama dengan versi PC/HD). */
private val FocusGrad = Brush.linearGradient(listOf(Color(0xFF22C7EC), Color(0xFFA78BFA), Color(0xFFF472B6)))
private fun Modifier.focBg(foc: Boolean, off: Color) = if (foc) background(FocusGrad) else background(off)

private val SAFE_X = 56.dp           // batas aman overscan TV
private val RAIL = 84.dp

@Composable
private fun TvApp(s: AppState) {
    var ready by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(TvTab.Home) }
    var stack by remember { mutableStateOf(listOf<TvRoute>()) }
    val nav = remember { TvNav() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        s.loadCache()
        launch { s.refresh() }
        launch { while (true) { delay(60_000); s.refresh() } }
        launch { while (true) { Updater.check()?.let { s.update = it }; delay(6 * 3600_000L) } }
        if (!s.loaded) withTimeoutOrNull(8000) { snapshotFlow { s.loaded || s.netError }.first { it } }
        ready = true
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME && System.currentTimeMillis() - s.lastRefresh > 30_000) scope.launch { s.refresh() } }
        lifecycle.addObserver(o); onDispose { lifecycle.removeObserver(o) }
    }

    Box(Modifier.fillMaxSize().background(C.Navy)) {
        if (!ready) { TvSplash(); return@Box }
        val push = { r: TvRoute -> nav.back.add(nav.clicked); nav.clicked = null; stack = stack + r }
        val pop = { nav.restore = nav.back.removeLastOrNull() ?: "back"; stack = stack.dropLast(1) }
        val open = { f: Film -> push(TvRoute.Detail(f.id)) }
        val play = { f: Film -> push(TvRoute.Play(f.id, if (f.isSeries) s.resumeEp(f) else -1)) }
        when (val top = stack.lastOrNull()) {
            is TvRoute.Play -> {
                BackHandler { pop() }
                val base = s.find(top.id)
                if (base == null) LaunchedEffect(top) { pop() } else key(top) {
                    val film = if (top.ep >= 0 && top.ep < base.episodes.size) s.epFilm(base, top.ep) else base
                    val hasNext = top.ep >= 0 && top.ep < base.episodes.lastIndex
                    TvPlayer(film, base, hasNext, s, onBack = pop, onNext = { stack = stack.dropLast(1) + TvRoute.Play(top.id, top.ep + 1) })
                }
            }
            is TvRoute.Detail -> {
                BackHandler { pop() }
                val f = s.find(top.id)
                if (f == null) LaunchedEffect(top) { pop() } else key(top) {
                    TvDetail(f, s, nav, onPlay = { play(f) }, onEp = { i -> push(TvRoute.Play(f.id, i)) })
                }
            }
            null -> {
                BackHandler(enabled = tab != TvTab.Home) { tab = TvTab.Home; nav.restore = "tab" }
                Box(Modifier.fillMaxSize().padding(start = RAIL)) {
                    key(tab) {
                        when (tab) {
                            TvTab.Home -> TvHome(s, nav, open, play)
                            TvTab.Movie -> TvGrid("Film", s.films.filter { !it.isSeries }, s, nav, "movie", open)
                            TvTab.Series -> TvGrid("Series", s.films.filter { it.isSeries }, s, nav, "series", open)
                            TvTab.MyList -> TvGrid("Daftarku", s.films.filter { it.id in s.favs }, s, nav, "fav", open,
                                empty = "Belum ada film di Daftarku. Buka detail film lalu pilih “Daftarku”.")
                            TvTab.Search -> TvSearch(s, nav, open)
                            TvTab.Settings -> TvSettings(s, nav)
                        }
                    }
                }
                TvRail(tab, s.update != null) { t -> tab = t; nav.restore = "tab" }
            }
        }
    }
}

@Composable
private fun TvSplash() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        BeetleMark(96.dp)
        Spacer(Modifier.height(20.dp))
        Wordmark(22.dp)
        Spacer(Modifier.height(28.dp))
        CircularProgressIndicator(color = C.Aqua, strokeWidth = 3.dp, modifier = Modifier.size(30.dp))
    }
}

/* ---------------- Rail navigasi kiri (melebar saat difokus) ---------------- */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvRail(tab: TvTab, hasUpdate: Boolean, onTab: (TvTab) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val w by animateDpAsState(if (open) 236.dp else RAIL, label = "rail")
    val sel = remember { TvTab.values().associateWith { FocusRequester() } }
    Box(
        Modifier.fillMaxHeight().width(w).background(
            if (open) Brush.horizontalGradient(listOf(C.Navy, C.Navy.copy(alpha = .97f), C.Navy.copy(alpha = .0f)), endX = 900f)
            else Brush.horizontalGradient(listOf(C.Navy.copy(alpha = .92f), C.Navy.copy(alpha = .0f)))
        )
    ) {
        Column(
            Modifier.fillMaxHeight().padding(vertical = 28.dp, horizontal = 14.dp)
                .onFocusChanged { open = it.hasFocus }
                .focusProperties { enter = { sel.getValue(tab) } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.padding(start = 10.dp, bottom = 22.dp).height(40.dp), contentAlignment = Alignment.CenterStart) { BeetleMark(34.dp) }
            TvTab.values().forEach { t ->
                if (t == TvTab.Settings) Spacer(Modifier.weight(1f))
                val src = remember { MutableInteractionSource() }
                val foc by src.collectIsFocusedAsState()
                val on = t == tab
                Row(
                    Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
                        .focBg(foc, if (on) C.Aqua.copy(alpha = .16f) else Color.Transparent)
                        .focusRequester(sel.getValue(t))
                        .clickable(interactionSource = src, indication = null) { onTab(t) }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        Icon(t.icon, t.label, tint = if (foc) Color.White else if (on) C.Aqua else C.Muted, modifier = Modifier.size(24.dp))
                        if (t == TvTab.Settings && hasUpdate) Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(CircleShape).background(C.Gold))
                    }
                    if (open) {
                        Spacer(Modifier.width(16.dp))
                        Text(t.label, fontSize = 16.sp, maxLines = 1, fontWeight = if (on || foc) FontWeight.Bold else FontWeight.Medium, color = if (foc || on) Color.White else C.Muted)
                    }
                }
            }
        }
    }
}

/* ---------------- Komponen fokus ---------------- */
/** Fokus awal layar: bila tidak ada kartu yang dipulihkan, fokus ke [req]. */
@Composable
private fun DefaultFocus(nav: TvNav, req: FocusRequester) {
    LaunchedEffect(Unit) {
        delay(150)
        if (nav.restore != null) { nav.restore = null; runCatching { req.requestFocus() } }
    }
}

@Composable
private fun TvButton(text: String, icon: ImageVector?, modifier: Modifier = Modifier, primary: Boolean = false, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val foc by src.collectIsFocusedAsState()
    val sc by animateFloatAsState(if (foc) 1.06f else 1f, label = "b")
    Row(
        modifier.scale(sc).height(50.dp).clip(RoundedCornerShape(25.dp))
            .focBg(foc, if (primary) C.Aqua.copy(alpha = .9f) else Color.White.copy(alpha = .12f))
            .clickable(interactionSource = src, indication = null, onClick = onClick).padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = if (foc) Color.White else if (primary) C.OnAqua else Color.White
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp)) }
        Text(text, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun TvCard(f: Film, key: String, nav: TvNav, s: AppState, width: Dp = 150.dp, rank: Int = 0, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val foc by src.collectIsFocusedAsState()
    val fr = remember { FocusRequester() }
    val sc by animateFloatAsState(if (foc) 1.08f else 1f, label = "c")
    LaunchedEffect(foc) { if (foc) nav.focused = f }
    LaunchedEffect(Unit) {
        if (nav.restore == key) { withFrameNanos { }; if (runCatching { fr.requestFocus() }.isSuccess) nav.restore = null }
    }
    val p = s.lastProg(f)
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.width(width).zIndex(if (foc) 1f else 0f).scale(sc).focusRequester(fr)
            .clickable(interactionSource = src, indication = null) { nav.clicked = key; onClick() }
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Poster(f, Modifier.fillMaxSize(), shape)
            if (foc) Box(Modifier.fillMaxSize().clip(shape).background(Brush.linearGradient(listOf(Color(0x5922C7EC), Color(0x26A78BFA), Color(0x59F472B6)))).border(3.dp, FocusGrad, shape))
            if (rank > 0) Text(
                "$rank", fontSize = 46.sp, fontWeight = FontWeight.Black, color = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp),
            )
            if (f.isSeries) Text(
                "SERIES", fontSize = 9.sp, fontWeight = FontWeight.Black, color = C.OnAqua,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(4.dp)).background(C.Aqua).padding(horizontal = 5.dp, vertical = 2.dp),
            )
            if (p != null && p.frac in 0.02f..0.95f) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.Black.copy(alpha = .6f))) {
                Box(Modifier.fillMaxWidth(p.frac).fillMaxHeight().background(C.Aqua))
            }
        }
        Text(
            f.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (foc) C.Aqua else C.Muted, fontWeight = if (foc) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/* ---------------- Beranda ---------------- */
private data class TvShelf(val title: String, val films: List<Film>, val ranked: Boolean = false)

@Composable
private fun TvBackdrop(f: Film?) {
    Box(Modifier.fillMaxSize()) {
        Crossfade(f, Modifier.align(Alignment.TopEnd).fillMaxWidth(0.66f).fillMaxHeight(0.78f), label = "bg") { cur ->
            if (cur != null) Poster(cur, Modifier.fillMaxSize(), RectangleShape)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.28f to C.Navy, 0.62f to C.Navy.copy(alpha = .55f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 0.78f to C.Navy)))
    }
}

@Composable
private fun TvHome(s: AppState, nav: TvNav, open: (Film) -> Unit, play: (Film) -> Unit) {
    val films = s.films
    val shelves = remember(films, s.favs, s.progress.size) {
        val cont = films.filter { it.id !in s.hiddenCont && (s.lastProg(it)?.frac ?: 0f) in 0.02f..0.95f }.sortedByDescending { s.lastProg(it)?.ts ?: 0L }
        val out = mutableListOf(
            TvShelf("Lanjutkan Menonton", cont),
            TvShelf("Top 10 Hari Ini", s.top10(films), ranked = true),
            TvShelf("Terbaru", films.sortedByDescending { it.added }.take(24)),
            TvShelf("Rekomendasi", films.filter { it.recommended }),
            TvShelf("Series", films.filter { it.isSeries }.take(24)),
            TvShelf("Daftarku", films.filter { it.id in s.favs }),
        )
        s.genres.filter { g -> films.count { g in it.genres } >= 4 }.take(8).forEach { g -> out += TvShelf(g, films.filter { g in it.genres }.take(24)) }
        out.filter { it.films.isNotEmpty() }
    }
    val hero = nav.focused?.takeIf { f -> films.any { it.id == f.id } } ?: films.firstOrNull { it.recommended } ?: films.firstOrNull()
    val playReq = remember { FocusRequester() }
    DefaultFocus(nav, playReq)

    Box(Modifier.fillMaxSize()) {
        if (hero == null) {
            Text(if (s.netError) "Tidak bisa memuat film. Periksa koneksi internet TV." else "Belum ada film.", color = C.Muted, fontSize = 18.sp, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        Column(Modifier.fillMaxSize()) {
            // Banner seperti versi PC: kartu bersudut bulat, info di kiri, poster di kanan
            val heroShape = RoundedCornerShape(28.dp)
            Box(Modifier.fillMaxWidth().weight(0.5f).padding(start = SAFE_X - 16.dp, end = SAFE_X, top = 22.dp).clip(heroShape).background(Color(0xFF08121F))) {
                Crossfade(hero, Modifier.fillMaxSize(), label = "hero") { cur -> Poster(cur, Modifier.fillMaxSize().alpha(0.28f), RectangleShape) }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xF2060C16), 0.38f to Color(0xBF060C16), 0.7f to Color(0x26060C16), 1f to Color(0x59060C16))))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color(0xB3060C16))))
                Crossfade(hero, Modifier.align(Alignment.CenterEnd).padding(end = 36.dp, top = 18.dp, bottom = 18.dp).fillMaxHeight().aspectRatio(2f / 3f), label = "art") { cur ->
                    Poster(cur, Modifier.fillMaxSize(), RoundedCornerShape(20.dp))
                }
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.62f).padding(start = 36.dp, bottom = 22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BeetleMark(18.dp); Spacer(Modifier.width(8.dp))
                        Text("APHODIUS", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, color = Color(0xFFDFE9F3))
                    }
                    Text(hero.name.uppercase(), fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 5.sp, color = Color(0xFFC9DFF0),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp, bottom = 10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(meta(hero), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (hero.rating > 0) { Spacer(Modifier.width(14.dp)); Icon(Ic.Star, null, tint = Color.White, modifier = Modifier.size(15.dp)); Text(" %.1f".format(hero.rating), fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                    }
                    val rank = s.top10(films).indexOfFirst { it.id == hero.id }
                    if (rank >= 0) Text("#${rank + 1} di Top 10 hari ini", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = C.Aqua, modifier = Modifier.padding(top = 6.dp))
                    if (hero.synopsis.isNotBlank()) Text(hero.synopsis, color = Color(0xFFC6D3E0), fontSize = 13.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val pr = s.lastProg(hero)
                        TvButton(if (pr != null && pr.frac in 0.02f..0.95f) "Lanjutkan" else "Putar", Ic.PlayFill, Modifier.focusRequester(playReq), primary = true) { play(hero) }
                        TvButton("Info lengkap", Ic.Eps) { open(hero) }
                        TvButton(if (hero.id in s.favs) "Di Daftarku" else "Daftarku", if (hero.id in s.favs) Ic.Check else Ic.Plus) { s.toggleFav(hero.id) }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(0.5f), state = nav.home, contentPadding = PaddingValues(top = 14.dp, bottom = 40.dp)) {
                itemsIndexed(shelves, key = { _, sh -> sh.title }) { _, sh ->
                    Column(Modifier.padding(bottom = 12.dp)) {
                        Text(sh.title, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = SAFE_X - 16.dp, bottom = 10.dp))
                        LazyRow(state = nav.row(sh.title), contentPadding = PaddingValues(horizontal = SAFE_X - 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            itemsIndexed(sh.films, key = { _, f -> f.id }) { i, f ->
                                TvCard(f, "home:${sh.title}:${f.id}", nav, s, width = 132.dp, rank = if (sh.ranked) i + 1 else 0) {
                                    if (sh.title == "Lanjutkan Menonton") play(f) else open(f)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ---------------- Kisi (Film / Series / Daftarku / hasil cari) ---------------- */
@Composable
private fun TvGrid(title: String, list: List<Film>, s: AppState, nav: TvNav, k: String, open: (Film) -> Unit, empty: String = "Belum ada film.") {
    val first = remember { FocusRequester() }
    DefaultFocus(nav, first)
    Column(Modifier.fillMaxSize()) {
        Text(title, fontSize = 30.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(start = SAFE_X - 16.dp, top = 28.dp, bottom = 6.dp))
        Text("${list.size} judul", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(start = SAFE_X - 16.dp, bottom = 8.dp))
        if (list.isEmpty()) { Text(empty, color = C.Muted, fontSize = 16.sp, modifier = Modifier.padding(start = SAFE_X - 16.dp, top = 30.dp)); return@Column }
        LazyVerticalGrid(
            GridCells.Adaptive(140.dp), state = nav.grid(k), modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = SAFE_X - 16.dp, end = SAFE_X, top = 14.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            itemsIndexed(list, key = { _, f -> f.id }) { i, f ->
                Box(if (i == 0) Modifier.focusRequester(first) else Modifier) { TvCard(f, "$k:${f.id}", nav, s, width = 140.dp) { open(f) } }
            }
        }
    }
}

/* ---------------- Cari: keyboard di layar, cocok untuk remote ---------------- */
@Composable
private fun TvSearch(s: AppState, nav: TvNav, open: (Film) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    val firstKey = remember { FocusRequester() }
    DefaultFocus(nav, firstKey)
    val res = remember(q, s.films) {
        if (q.isBlank()) s.top10(s.films)
        else { val w = q.lowercase().split(' ').filter { it.isNotBlank() }; s.films.filter { f -> w.all { f.name.lowercase().contains(it) } } }
    }
    Row(Modifier.fillMaxSize().padding(start = SAFE_X - 16.dp, top = 28.dp)) {
        Column(Modifier.width(300.dp)) {
            Text("Cari", fontSize = 30.sp, fontWeight = FontWeight.Black)
            Box(Modifier.padding(top = 14.dp, bottom = 16.dp).fillMaxWidth().height(50.dp).clip(RoundedCornerShape(12.dp)).background(C.SurfaceHigh).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                Text(if (q.isEmpty()) "Ketik judul…" else q + "▏", color = if (q.isEmpty()) C.Subtle else Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val keys = "ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890"
            keys.chunked(6).forEachIndexed { r, line ->
                Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    line.forEachIndexed { c, ch -> TvKey(ch.toString(), Modifier.width(44.dp), if (r == 0 && c == 0) firstKey else null) { if (q.length < 40) q += ch.lowercase() } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvKey("SPASI", Modifier.width(138.dp)) { if (q.isNotEmpty() && !q.endsWith(' ')) q += " " }
                TvKey("HAPUS", Modifier.width(88.dp)) { q = q.dropLast(1) }
                TvKey("✕", Modifier.width(44.dp)) { q = "" }
            }
        }
        Spacer(Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            Text(if (q.isBlank()) "Populer hari ini" else "${res.size} hasil", color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            if (res.isEmpty()) Text("Tidak ada judul yang cocok.", color = C.Muted, fontSize = 16.sp, modifier = Modifier.padding(top = 20.dp))
            else LazyVerticalGrid(
                GridCells.Adaptive(120.dp), modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(end = SAFE_X, top = 12.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
            ) { itemsIndexed(res, key = { _, f -> f.id }) { _, f -> TvCard(f, "search:${f.id}", nav, s, width = 120.dp) { open(f) } } }
        }
    }
}

@Composable
private fun TvKey(label: String, modifier: Modifier, req: FocusRequester? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val foc by src.collectIsFocusedAsState()
    Box(
        modifier.height(44.dp).then(if (req != null) Modifier.focusRequester(req) else Modifier).clip(RoundedCornerShape(10.dp))
            .focBg(foc, C.Surface).clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = if (label.length > 1) 13.sp else 17.sp, fontWeight = FontWeight.Bold) }
}

/* ---------------- Detail ---------------- */
@Composable
private fun TvDetail(f: Film, s: AppState, nav: TvNav, onPlay: () -> Unit, onEp: (Int) -> Unit) {
    val playReq = remember { FocusRequester() }
    DefaultFocus(nav, playReq)
    val pr = s.lastProg(f)
    val resume = pr != null && pr.frac in 0.02f..0.95f
    Box(Modifier.fillMaxSize()) {
        TvBackdrop(f)
        Column(Modifier.fillMaxSize().padding(start = SAFE_X, end = SAFE_X, top = 44.dp)) {
            Text(f.kind.uppercase(), color = C.Aqua, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            Text(f.name, fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(0.62f).padding(top = 4.dp))
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (f.rating > 0) { Icon(Ic.Star, null, tint = C.Gold, modifier = Modifier.size(18.dp)); Text(" %.1f   ".format(f.rating), fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                Text(meta(f) + if (f.isSeries) "  •  ${f.episodes.size} episode" else "", color = C.Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (f.synopsis.isNotBlank()) Text(f.synopsis, color = Color.White.copy(alpha = .85f), fontSize = 16.sp, lineHeight = 24.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(0.55f).padding(top = 14.dp))
            Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                TvButton(if (resume) "Lanjutkan ${fmtTime(pr!!.pos)}" else if (f.isSeries) "Putar Ep ${f.episodes.getOrNull(s.resumeEp(f).coerceAtLeast(0))?.n ?: 1}" else "Putar", Ic.PlayFill, Modifier.focusRequester(playReq), primary = true) { onPlay() }
                TvButton(if (f.id in s.favs) "Di Daftarku" else "Daftarku", if (f.id in s.favs) Ic.Check else Ic.Plus) { s.toggleFav(f.id) }
            }
            if (resume) Box(Modifier.padding(top = 14.dp).width(260.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .2f))) {
                Box(Modifier.fillMaxWidth(pr!!.frac).fillMaxHeight().background(C.Aqua))
            }
            if (f.isSeries && f.episodes.isNotEmpty()) {
                Text("Episode", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 26.dp, bottom = 8.dp))
                LazyRow(state = nav.row("ep:" + f.id), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(f.episodes) { i, e -> TvEpisode(e, i, s.progress[s.epFilm(f, i).id], "ep:${f.id}:$i", nav) { onEp(i) } }
                }
            }
        }
    }
}

@Composable
private fun TvEpisode(e: Episode, i: Int, p: Prog?, key: String, nav: TvNav, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val foc by src.collectIsFocusedAsState()
    val fr = remember { FocusRequester() }
    val sc by animateFloatAsState(if (foc) 1.06f else 1f, label = "e")
    LaunchedEffect(Unit) { if (nav.restore == key) { withFrameNanos { }; if (runCatching { fr.requestFocus() }.isSuccess) nav.restore = null } }
    Column(
        Modifier.width(196.dp).height(92.dp).scale(sc).focusRequester(fr).clip(RoundedCornerShape(12.dp))
            .focBg(foc, C.Surface.copy(alpha = .92f))
            .clickable(interactionSource = src, indication = null) { nav.clicked = key; onClick() }.padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${e.n}", fontSize = 24.sp, fontWeight = FontWeight.Black, color = if (foc) Color.White else C.Aqua)
            Spacer(Modifier.width(10.dp))
            Text(e.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (p != null && p.frac > 0.02f) Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (foc) Color.White.copy(alpha = .25f) else Color.White.copy(alpha = .15f))) {
            Box(Modifier.fillMaxWidth(p.frac).fillMaxHeight().background(C.Aqua))
        }
    }
}

/* ---------------- Pengaturan ---------------- */
@Composable
private fun TvSettings(s: AppState, nav: TvNav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val firstReq = remember { FocusRequester() }
    DefaultFocus(nav, firstReq)
    var progress by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(start = SAFE_X - 16.dp, top = 28.dp, end = SAFE_X)) {
        Text("Pengaturan", fontSize = 30.sp, fontWeight = FontWeight.Black)
        Text("Pembaruan", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 26.dp, bottom = 6.dp))
        val u = s.update
        Text(if (u != null) "Versi ${u.version} tersedia (terpasang ${BuildConfig.VERSION_NAME})." else "Aphodius ${BuildConfig.VERSION_NAME}" + if (msg.isEmpty()) " — sudah versi terbaru." else "", color = C.Muted, fontSize = 15.sp)
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (u != null) TvButton(progress?.let { "Mengunduh ${(it * 100).toInt()}%" } ?: "Perbarui sekarang", Ic.Check, Modifier.focusRequester(firstReq), primary = true) {
                if (progress != null) return@TvButton
                scope.launch {
                    msg = ""; progress = 0f
                    try {
                        val file = Updater.download(ctx, u) { progress = it }
                        progress = null
                        if (!Updater.install(ctx, file)) msg = "Izinkan Aphodius memasang aplikasi (Setelan TV), lalu tekan Perbarui lagi."
                    } catch (e: Exception) { progress = null; msg = "Gagal mengunduh: ${e.message}" }
                }
            } else TvButton(if (checking) "Memeriksa…" else "Periksa pembaruan", Ic.Refresh, Modifier.focusRequester(firstReq)) {
                if (checking) return@TvButton
                scope.launch { checking = true; val r = Updater.check(); s.update = r; msg = if (r == null) "Sudah versi terbaru." else ""; checking = false }
            }
            TvButton(if (s.refreshing) "Memuat…" else "Muat ulang daftar film", Ic.Refresh) { scope.launch { s.refresh() } }
        }
        if (msg.isNotEmpty()) Text(msg, color = C.Gold, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
        Text("Tema", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 30.dp, bottom = 12.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            itemsIndexed(THEMES.entries.toList()) { _, (k, p) ->
                val src = remember { MutableInteractionSource() }
                val foc by src.collectIsFocusedAsState()
                val on = s.theme == k
                val sc by animateFloatAsState(if (foc) 1.08f else 1f, label = "t")
                Column(
                    Modifier.width(120.dp).scale(sc).clip(RoundedCornerShape(16.dp)).background(p.surface)
                        .then(if (foc) Modifier.border(3.dp, FocusGrad, RoundedCornerShape(16.dp)) else Modifier.border(if (on) 2.dp else 1.dp, if (on) p.aqua else p.outline, RoundedCornerShape(16.dp)))
                        .clickable(interactionSource = src, indication = null) { s.setThemePref(k) }.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(10.dp)).background(Brush.horizontalGradient(listOf(p.ocean, p.aqua))), contentAlignment = Alignment.Center) {
                        if (on) Icon(Ic.Check, "Aktif", tint = p.onAqua, modifier = Modifier.size(24.dp))
                    }
                    Text(p.name.substringBefore(" ("), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        Text("Tombol remote saat menonton:  OK = jeda/putar  •  ◀ ▶ = mundur/maju 10 detik (tahan untuk lebih cepat)  •  ▲ ▼ = info  •  Kembali = keluar",
            color = C.Subtle, fontSize = 13.sp, modifier = Modifier.padding(top = 30.dp))
    }
}

/* ---------------- Pemutar ---------------- */
@Composable
internal fun TvPlayer(film: Film, series: Film, hasNext: Boolean, s: AppState, onBack: () -> Unit, onNext: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(MC.USAGE_MEDIA).setContentType(MC.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        }
    }
    var phase by remember { mutableIntStateOf(0) }       // 0 memuat, 1 main, 2 galat
    var stage by remember { mutableStateOf("Mencari sumber video…") }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var osdUntil by remember { mutableLongStateOf(System.currentTimeMillis() + 4000) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var seekTarget by remember { mutableLongStateOf(-1L) }
    var nextIn by remember { mutableIntStateOf(-1) }
    var ended by remember { mutableStateOf(false) }

    fun save() { val d = player.duration; if (d > 0) s.saveProgress(film.id, if (player.playbackState == Player.STATE_ENDED) d else player.currentPosition, d) }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(st: Int) {
                buffering = st == Player.STATE_BUFFERING
                if (st == Player.STATE_ENDED) { save(); ended = true; if (hasNext) nextIn = 8 }
            }
            override fun onPlayerError(e: PlaybackException) { error = friendlyError(e.message ?: e.errorCodeName); phase = 2 }
        }
        player.addListener(l)
        onDispose { save(); player.removeListener(l); player.release() }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { player.pause(); save() } }
        lifecycle.addObserver(o); onDispose { lifecycle.removeObserver(o) }
    }

    LaunchedEffect(attempt) {
        phase = 0; error = ""; stage = "Mencari sumber video…"
        Extractor.extract(film.link) { i, n -> stage = "Mencari sumber $i dari $n…" }.onSuccess { v ->
            val pick = chooseVariant(v, s.quality)
            if (pick == null) { error = "Video tidak ditemukan."; phase = 2; return@onSuccess }
            stage = "Memulai pemutaran…"
            player.setMediaItem(MediaItem.fromUri(Uri.parse(pick.url)))
            player.prepare()
            val pr = s.progress[film.id]
            if (pr != null && pr.frac in 0.02f..0.95f) player.seekTo((pr.pos - 2000).coerceAtLeast(0))
            player.playWhenReady = true
            phase = 1
        }.onFailure { error = friendlyError(it.message ?: ""); phase = 2 }
    }
    LaunchedEffect(player) {
        var t = 0
        while (true) {
            now = System.currentTimeMillis(); pos = player.currentPosition.coerceAtLeast(0); dur = player.duration.coerceAtLeast(0)
            if (++t % 20 == 0 && player.isPlaying) save()
            delay(250)
        }
    }
    // tahan ◀/▶: target dikumpulkan dulu, baru dilompati setelah tombol dilepas sebentar
    LaunchedEffect(seekTarget) { if (seekTarget >= 0) { delay(650); player.seekTo(seekTarget); seekTarget = -1 } }
    LaunchedEffect(nextIn) { if (nextIn > 0) { delay(1000); nextIn-- } else if (nextIn == 0) onNext() }

    DisposableEffect(Unit) {
        val ok = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE)
        val mine = ok + setOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,
        )
        val showOsd = { osdUntil = System.currentTimeMillis() + 4000 }
        TvKeys.hook = hook@{ e ->
            val k = e.keyCode
            if (k !in mine) return@hook false
            if (e.action != KeyEvent.ACTION_DOWN) return@hook true
            when {
                phase == 2 -> if (k in ok) attempt++
                phase == 0 -> {}
                nextIn >= 0 -> if (k in ok) onNext() else nextIn = -1
                else -> when (k) {
                    in ok, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (e.repeatCount == 0) {
                        if (ended) { ended = false; player.seekTo(0); player.play() } else if (player.isPlaying) player.pause() else player.play()
                        showOsd()
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); showOsd() }
                    KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> { player.pause(); showOsd() }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                    KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> {
                        val back = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_MEDIA_REWIND || k == KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD
                        val step = when { e.repeatCount > 20 -> 60_000L; e.repeatCount > 6 -> 30_000L; else -> 10_000L }
                        val from = if (seekTarget >= 0) seekTarget else player.currentPosition
                        val max = if (player.duration > 0) player.duration - 1000 else Long.MAX_VALUE
                        seekTarget = (from + if (back) -step else step).coerceIn(0L, max.coerceAtLeast(0L))
                        ended = false; showOsd()
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> if (hasNext) onNext()
                    else -> showOsd()
                }
            }
            true
        }
        onDispose { TvKeys.hook = null }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { c ->
            PlayerView(c).apply {
                useController = false; isFocusable = false; keepScreenOn = true
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                this.player = player
            }
        }, modifier = Modifier.fillMaxSize())

        when (phase) {
            0 -> Box(Modifier.fillMaxSize()) {
                TvBackdrop(series)
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = C.Aqua, strokeWidth = 4.dp, modifier = Modifier.size(54.dp))
                    Text(film.name, fontSize = 26.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 22.dp))
                    Text(stage, color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            2 -> Column(Modifier.align(Alignment.Center).padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Video tidak bisa diputar", fontSize = 28.sp, fontWeight = FontWeight.Black)
                Text(error, color = C.Muted, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
                Text("OK = coba lagi   •   Kembali = keluar", color = C.Aqua, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 24.dp))
            }
            else -> {
                if (buffering && seekTarget < 0) CircularProgressIndicator(color = Color.White, strokeWidth = 4.dp, modifier = Modifier.size(54.dp).align(Alignment.Center))
                val osd = now < osdUntil || !playing || seekTarget >= 0
                if (osd && nextIn < 0) {
                    Box(Modifier.fillMaxWidth().height(140.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .75f), Color.Transparent))))
                    Text(film.name, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = SAFE_X, top = 32.dp, end = SAFE_X))
                    if (!playing && !buffering && seekTarget < 0) Box(Modifier.align(Alignment.Center).size(96.dp).clip(CircleShape).background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.Center) {
                        Icon(Ic.PlayFill, "Jeda", tint = Color.White, modifier = Modifier.size(46.dp))
                    }
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))).padding(start = SAFE_X, end = SAFE_X, top = 60.dp, bottom = 36.dp)) {
                        val shown = if (seekTarget >= 0) seekTarget else pos
                        val frac = if (dur > 0) (shown.toFloat() / dur).coerceIn(0f, 1f) else 0f
                        val buf = if (dur > 0) (player.bufferedPosition.toFloat() / dur).coerceIn(0f, 1f) else 0f
                        Box(Modifier.fillMaxWidth().height(if (seekTarget >= 0) 8.dp else 5.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = .22f))) {
                            Box(Modifier.fillMaxWidth(buf).fillMaxHeight().background(Color.White.copy(alpha = .3f)))
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(C.Aqua))
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (playing) Ic.PauseFill else Ic.PlayFill, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(fmtTime(shown), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            if (seekTarget >= 0) Text(
                                "  " + (if (seekTarget >= pos) "+" else "−") + fmtTime(kotlin.math.abs(seekTarget - pos)),
                                color = C.Aqua, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.weight(1f))
                            Text("◀ ▶ geser   •   OK jeda", color = Color.White.copy(alpha = .55f), fontSize = 13.sp)
                            Spacer(Modifier.width(24.dp))
                            Text(fmtTime(dur), fontSize = 16.sp, color = Color.White.copy(alpha = .8f))
                        }
                    }
                }
                if (nextIn >= 0) Column(
                    Modifier.align(Alignment.BottomEnd).padding(end = SAFE_X, bottom = 48.dp).width(340.dp).clip(RoundedCornerShape(16.dp))
                        .background(C.Surface.copy(alpha = .95f)).border(1.dp, C.Outline, RoundedCornerShape(16.dp)).padding(20.dp)
                ) {
                    Text("Episode berikutnya dalam $nextIn", color = C.Muted, fontSize = 14.sp)
                    Text(series.name, fontSize = 18.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    Text("OK = putar sekarang   •   tombol lain = batal", color = C.Aqua, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}
