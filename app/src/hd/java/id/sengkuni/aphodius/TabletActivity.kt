package id.sengkuni.aphodius

/* Aphodius HD (tablet & Android TV, landscape): antarmuka versi PC (windows/renderer) di WebView.
   Pengganti "preload" Electron ada di assets/android.js; pekerjaan native (buka link, unduhan, pembaruan,
   layar penuh, izin kamera/mikrofon, tombol Kembali) dikerjakan kelas ini lewat AphNative.call(). */

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.UiModeManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

class TabletActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var custom: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var pendingPerm: PermissionRequest? = null
    private val logs = ArrayDeque<String>()
    private val cancel = ConcurrentHashMap<String, Boolean>()
    private var updateApk: File? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        web = WebView(this).apply {
            setBackgroundColor(0xFF050D16.toInt())
            isFocusable = true; isFocusableInTouchMode = true
            with(settings) {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = true
                // Setara webSecurity:false di Electron: halaman lokal boleh memanggil API mana pun (fxtwitter, Firebase, GitHub)
                @Suppress("DEPRECATION") allowFileAccessFromFileURLs = true
                @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                userAgentString = "$userAgentString AphodiusHD/${BuildConfig.VERSION_NAME}"
            }
            addJavascriptInterface(Bridge(), "AphNative")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (r.url.scheme == "file") return false
                    openExternal(r.url.toString()); return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                    if (custom != null) { cb.onCustomViewHidden(); return }
                    custom = view; customCb = cb
                    root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    immersive()
                }
                override fun onHideCustomView() {
                    custom?.let { root.removeView(it) }
                    custom = null; customCb?.onCustomViewHidden(); customCb = null
                    immersive()
                }
                override fun onPermissionRequest(r: PermissionRequest) {
                    runOnUiThread {
                        val need = mutableListOf<String>()
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in r.resources) need += Manifest.permission.RECORD_AUDIO
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in r.resources) need += Manifest.permission.CAMERA
                        val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                        if (missing.isEmpty()) r.grant(r.resources) else { pendingPerm = r; requestPermissions(missing.toTypedArray(), 7) }
                    }
                }
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) addLog("JS " + m.message() + " @" + m.sourceId().substringAfterLast('/') + ":" + m.lineNumber())
                    return true
                }
            }
        }
        root.addView(web)
        setContentView(root)
        HdPlay.emitFn = { ch, d -> emit(ch, d) }
        immersive()
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code != 7) return
        val r = pendingPerm ?: return
        pendingPerm = null
        if (res.isNotEmpty() && res.all { it == PackageManager.PERMISSION_GRANTED }) r.grant(r.resources) else r.deny()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (custom != null) { web.evaluateJavascript("document.exitFullscreen&&document.exitFullscreen()", null); return }
        web.evaluateJavascript("window.aphBack?aphBack():false") { r -> if (r != "true") finish() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) immersive() }
    override fun onPause() {
        if (HdPlay.req != null) { super.onPause(); return }   // pemutar native di depan: web tetap aktif untuk menerima progres & episode berikutnya
        web.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){v.pause()})", null)
        web.onPause(); super.onPause()
    }
    override fun onResume() { super.onResume(); web.onResume() }
    override fun onDestroy() { HdPlay.emitFn = null; web.destroy(); super.onDestroy() }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    private fun isTv() = (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    private fun addLog(l: String) { synchronized(logs) { logs.addLast(l.take(600)); while (logs.size > 300) logs.removeFirst() }; Log.i("AphodiusHD", l) }

    private fun openExternal(u: String) {
        if (!u.startsWith("http://") && !u.startsWith("https://")) return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { addLog("tidak ada aplikasi untuk membuka $u") }
    }

    private fun js(code: String) = runOnUiThread { if (!isDestroyed) web.evaluateJavascript(code, null) }
    private fun emit(ch: String, data: JSONObject) = js("aphEmit(${JSONObject.quote(ch)},$data)")
    private fun ok(extra: JSONObject.() -> Unit = {}) = JSONObject().put("ok", true).apply(extra)
    private fun fail(msg: String?) = JSONObject().put("ok", false).put("error", msg ?: "tidak diketahui")

    /** Unduh [url] ke [dest] lewat berkas .part; [onProg] dipanggil paling sering tiap 300 ms. */
    private fun download(url: String, dest: File, key: String?, onProg: (Long, Long) -> Unit): Long {
        var u = url
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 20000; c.readTimeout = 30000; c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "AphodiusHD")
            val code = c.responseCode
            if (code in 300..399 && hops++ < 6) { u = URL(URL(u), c.getHeaderField("Location")).toString(); c.disconnect(); continue }
            if (code != 200) { c.disconnect(); throw java.io.IOException("HTTP $code") }
            break
        }
        val total = c.contentLengthLong.coerceAtLeast(0)
        val part = File(dest.path + ".part")
        try {
            var got = 0L; var last = 0L
            c.inputStream.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (key != null && cancel.remove(key) == true) throw java.io.IOException("dibatalkan")
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); got += n
                        val now = System.currentTimeMillis(); if (now - last > 300) { last = now; onProg(got, total) }
                    }
                }
            }
            onProg(got, if (total > 0) total else got)
            if (!part.renameTo(dest)) { dest.delete(); if (!part.renameTo(dest)) throw java.io.IOException("gagal menyimpan berkas") }
            return got
        } catch (e: Exception) { part.delete(); throw e } finally { c.disconnect() }
    }

    private val dlDir by lazy { File(filesDir, "downloads").also { it.mkdirs() } }
    private fun dlFile(id: String) = File(dlDir, id.replace(Regex("[^A-Za-z0-9_#.-]"), "_") + ".mp4")

    inner class Bridge {
        /** Satu pintu untuk semua panggilan dari android.js. id 0 = tanpa balasan. */
        @JavascriptInterface
        fun call(name: String, id: Int, arg: String) {
            thread(name = "aph-$name") {
                val a: Any? = runCatching { if (arg == "null") null else org.json.JSONTokener(arg).nextValue() }.getOrNull()
                val res: Any? = try { handle(name, a) } catch (e: Exception) { addLog("$name gagal: ${e.message}"); fail(e.message) }
                if (id != 0) js("aphResolve($id," + when (res) { null -> "null"; is String -> JSONObject.quote(res); else -> res.toString() } + ")")
            }
        }
    }

    private fun handle(name: String, a: Any?): Any? = when (name) {
        "play" -> { HdPlay.start(this, a as JSONObject); null }
        "open" -> { openExternal(a as? String ?: ""); null }
        "meta" -> JSONObject().put("version", BuildConfig.VERSION_NAME).put("portable", false).put("installed", true)
            .put("canUpdate", true).put("platform", "android").put("tv", isTv())
        "log" -> { addLog("R " + (a as? String ?: "")); null }
        "log:read" -> synchronized(logs) { logs.joinToString("\n") }
        "cache:clear" -> { runOnUiThread { web.clearCache(false) }; null }
        "state" -> {
            val playing = (a as? JSONObject)?.optBoolean("playing") == true
            runOnUiThread { if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            null
        }
        "dl:start" -> {
            val o = a as JSONObject; val id = o.getString("id"); val url = o.getString("url")
            try {
                cancel.remove(id)
                val size = download(url, dlFile(id), id) { got, total -> emit("dl:progress", JSONObject().put("id", id).put("got", got).put("total", total)) }
                ok { put("size", size) }
            } catch (e: Exception) { fail(e.message) }
        }
        "dl:cancel" -> { cancel[a as String] = true; null }
        "dl:remove" -> { dlFile(a as String).delete(); true }
        "dl:exists" -> dlFile(a as String).takeIf { it.isFile && it.length() > 0 }?.let { JSONObject().put("path", it.absolutePath.removePrefix("/")).put("size", it.length()) }
        "upd:prepare" -> try {
            val rel = JSONObject(httpText("https://api.github.com/repos/efendiyhy/Aphodius/releases/latest"))
            val assets = rel.optJSONArray("assets")
            val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }.firstOrNull { Regex("hd.*\\.apk$", RegexOption.IGNORE_CASE).containsMatchIn(it.optString("name")) }
                ?: throw java.io.IOException("berkas APK HD tidak ada di rilis terbaru")
            val dir = File(cacheDir, "updates").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }
            val out = File(dir, "aphodius-hd.apk")
            download(apk.getString("browser_download_url"), out, null) { got, total -> emit("upd:progress", JSONObject().put("got", got).put("total", total)) }
            updateApk = out; ok()
        } catch (e: Exception) { fail(e.message) }
        "upd:apply" -> {
            val f = updateApk
            when {
                f == null || !f.isFile -> fail("pembaruan belum diunduh")
                !packageManager.canRequestPackageInstalls() -> {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    fail("izinkan Aphodius HD memasang aplikasi, lalu tekan Perbarui lagi")
                }
                else -> {
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                    ok()
                }
            }
        }
        else -> null  // fitur khusus Windows (baki, protokol, zoom, folder) tidak berlaku di sini
    }

    private fun httpText(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 15000
            c.setRequestProperty("User-Agent", "AphodiusHD"); c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }
}
