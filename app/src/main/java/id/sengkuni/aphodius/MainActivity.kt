package id.sengkuni.aphodius

import android.graphics.Color as AColor
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface Route {
    data class Detail(val id: String) : Route
    data class Play(val id: String, val ep: Int = -1) : Route
    data object Search : Route
    data object Profile : Route
    data class Nobar(val filmId: String? = null) : Route
    data object History : Route
    data class Chat(val uid: String) : Route
    data object Inbox : Route
}

class MainActivity : FragmentActivity() {
    override fun onStart() { super.onStart(); AppFg.on = true }
    override fun onStop() { super.onStop(); AppFg.on = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        CrashLog.install(applicationContext)
        val state = AppState(applicationContext)
        state.crashInfo = CrashLog.take(applicationContext)
        appState = state
        readInvite(intent)
        setContent { AphodiusTheme { androidx.compose.runtime.CompositionLocalProvider(LocalApp provides state) { App(state) } } }
    }

    private var appState: AppState? = null

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readInvite(intent)
    }

    /** Link undangan: aphodius://join/ABC123 (atau ?c=ABC123). Hanya 6 huruf/angka yang diterima. */
    private fun readInvite(i: android.content.Intent?) {
        val u = i?.data ?: return
        if (u.scheme != "aphodius" || u.host != "join") return
        val raw = u.lastPathSegment ?: u.getQueryParameter("c") ?: return
        val code = raw.uppercase().filter { it.isLetterOrDigit() }
        if (code.length == 6) appState?.pendingJoin = code
    }
}

@Composable
fun App(s: AppState) {
    var splash by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf(Tab.Home) }
    var stack by remember { mutableStateOf(listOf<Route>()) }
    var stopAt by remember { mutableLongStateOf(0L) }
    var locked by remember { mutableStateOf(s.lockEnabled) }  // Adults aktif => kunci wajib (lockEnabled dijamin true)
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        s.loadCache()
        launch { s.refresh() }
        launch {
            // Terus ikuti perubahan dari web: cek ulang setiap 30 detik selama aplikasi terbuka
            while (true) { delay(30_000); s.refresh() }
        }
        launch {
            // Cek pembaruan aplikasi: saat dibuka, lalu tiap 6 jam
            while (true) {
                Updater.check()?.let { s.update = it }
                delay(6 * 3600_000L)
            }
        }
        delay(1300)
        if (!s.loaded) withTimeoutOrNull(6000) { snapshotFlow { s.loaded || s.netError }.first { it } }
        splash = false
    }

    // Perbarui data otomatis saat aplikasi dibuka kembali
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) stopAt = System.currentTimeMillis()
            if (e == Lifecycle.Event.ON_START && s.lockEnabled && stopAt > 0L) {
                // Jeda tenggang: tidak terkunci bila kembali dalam 45 detik (mis. setelah Bagikan / Buka di X)
                val now = System.currentTimeMillis()
                if (now - stopAt > 45_000L && now > s.graceUntil) { locked = true; s.extraOpen = false }
                stopAt = 0L
            }
            if (e == Lifecycle.Event.ON_RESUME && System.currentTimeMillis() - s.lastRefresh > 5_000) {
                scope.launch { s.refresh() }
            }
        }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }

    if (splash) { SplashScreen(); return }

    if (s.nickname.isBlank()) { OnboardingScreen { s.saveNickname(it) }; return }
    if (locked && s.lockEnabled) { LockScreen(s) { locked = false }; return }

    s.crashInfo?.let { info ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { s.crashInfo = null },
            containerColor = C.Surface,
            title = { androidx.compose.material3.Text("Aplikasi sempat tertutup", color = androidx.compose.ui.graphics.Color.White) },
            text = { androidx.compose.material3.Text(info, color = C.Muted, fontSize = 12.sp) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { s.crashInfo = null }) { androidx.compose.material3.Text("Tutup", color = C.Aqua) } },
        )
    }
    // Link undangan: buka menu Nobar, lalu otomatis gabung (NobarScreen yang menjalankan)
    LaunchedEffect(s.pendingJoin) { if (s.pendingJoin != null) stack = listOf(Route.Nobar()) }
    val top = stack.lastOrNull()
    BackHandler(enabled = top == null && tab != Tab.Home) { s.extraOpen = false; tab = Tab.Home }
    BackHandler(enabled = top is Route.Detail || top is Route.Search || top is Route.Chat || top is Route.Inbox) { stack = stack.dropLast(1) }
    // inbox: permintaan teman + pesan baru tiap 15 detik, dan panggilan masuk tiap 3 detik, selama aplikasi hidup
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33) notifPerm.launch("android.permission.POST_NOTIFICATIONS")
        runCatching { s.friends.ensureId() }
        while (true) {
            val t = stack.lastOrNull()
            s.friends.check((t as? Route.Chat)?.uid) { title, body -> Notify.show(appCtx, title, body) }
            kotlinx.coroutines.delay(15_000)
        }
    }
    LaunchedEffect(Unit) { s.calls.watch() }

    fun open(f: Film) { stack = stack + Route.Detail(f.id) }
    fun play(f: Film) { stack = stack + Route.Play(f.id, if (f.isSeries) s.resumeEp(f) else -1) }

    Box(Modifier.fillMaxSize().background(C.Navy)) {
        when (top) {
            is Route.Play -> {
                val f = s.find(top.id)
                if (f == null) { stack = stack.dropLast(1) } else if (f.isSeries && top.ep in f.episodes.indices) {
                    val cur = s.epFilm(f, top.ep)
                    val next = if (top.ep + 1 < f.episodes.size) s.epFilm(f, top.ep + 1) else null
                    key(cur.id) {
                        PlayerScreen(cur, next, s, onBack = { stack = stack.dropLast(1) }, onNext = { stack = stack.dropLast(1) + Route.Play(f.id, top.ep + 1) })
                    }
                } else {
                    val next = s.nextFor(f)
                    key(f.id) {
                        PlayerScreen(f, next, s, onBack = { stack = stack.dropLast(1) }, onNext = { n -> stack = stack.dropLast(1) + Route.Play(n.id) }, room = s.nobar.room)
                    }
                }
            }
            is Route.Detail -> {
                val f = s.find(top.id)
                if (f == null) { stack = stack.dropLast(1) } else DetailScreen(f, s, onBack = { stack = stack.dropLast(1) }, onPlay = { play(f) }, onPlayEp = { i -> stack = stack + Route.Play(f.id, i) }, onNobar = { stack = stack + Route.Nobar(f.id) })
            }
            Route.Search -> SearchScreen(s, onBack = { stack = stack.dropLast(1) }, onOpen = ::open, onPlay = ::play)
            Route.Profile -> ProfileScreen(s, onBack = { stack = stack.dropLast(1) }, onHistory = { stack = stack + Route.History }, onChat = { stack = stack + Route.Chat(it) })
            is Route.Chat -> DmScreen(s, top.uid, onBack = { stack = stack.dropLast(1) })
            Route.Inbox -> InboxScreen(s, onBack = { stack = stack.dropLast(1) }, onChat = { stack = stack + Route.Chat(it) })
            Route.History -> HistoryScreen(s, onBack = { stack = stack.dropLast(1) }, onOpen = ::open)
            is Route.Nobar -> NobarScreen(s, top.filmId, onBack = { stack = stack.dropLast(1) }, onWatch = { f -> stack = stack + Route.Play(f.id) })
            null -> Column(Modifier.fillMaxSize()) {
                if (s.netError && s.films.isNotEmpty()) OfflineBanner()
                s.update?.let { u -> UpdateBanner(u) { stack = stack + Route.Profile } }
                Box(Modifier.weight(1f)) {
                    when (if (tab == Tab.MyList || tab == Tab.Extra) (if (s.extra) Tab.Extra else Tab.MyList) else tab) {
                        Tab.Home -> HomeScreen(s, ::open, ::play, onSearch = { stack = stack + Route.Search }, onProfile = { stack = stack + Route.Profile }, onInbox = { stack = stack + Route.Inbox }, onNobar = { stack = stack + Route.Nobar() })
                        Tab.New -> NewScreen(s, ::open, ::play)
                        Tab.Movie -> BrowseScreen(s, false, ::open, onSearch = { stack = stack + Route.Search })
                        Tab.Series -> BrowseScreen(s, true, ::open, onSearch = { stack = stack + Route.Search })
                        Tab.MyList -> MyListScreen(s, ::open)
                        Tab.Extra -> ExtraScreen(s, ::open)
                    }
                }
                val shown = if (s.extra) Tab.Extra else Tab.MyList
                val cur = if (tab == Tab.MyList || tab == Tab.Extra) shown else tab
                BottomNav(cur, s.extra) { if (it != Tab.Extra) s.extraOpen = false; tab = it }
            }
        }
        CallOverlay(s)
    }
}
