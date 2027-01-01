package com.nuvio.app.remote

import nuvio.composeapp.generated.resources.kids_pin_enter
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import com.nuvio.one.link.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

/** Opens the TV remote. From a kids profile only after the parent's PIN: the TV may be in a grown-up's profile. */
internal fun remoteAction(context: Context, colors: ColorScheme): () -> Unit = {
    val kids = com.nuvio.app.features.kids.KidsProfiles
    val open = openRemote(context, colors)
    if (!kids.on || kids.parentHere.value) open()
    else com.nuvio.app.features.kids.KidsGate.pin(nuvio.composeapp.generated.resources.Res.string.kids_pin_enter, then = open)
}

private fun openRemote(context: Context, colors: ColorScheme): () -> Unit = {
    val palette = listOf(colors.primary, colors.onPrimary, colors.background,
        colors.surface, colors.surfaceVariant).map { "#%06x".format(it.toArgb() and 0xffffff) }
    context.startActivity(Intent(context, RemoteActivity::class.java).putExtra("colors", palette.toTypedArray()))
}

private const val ROOT = "https://remote.invalid/"
/** What the page asks for. */
/** Steps of the TV setup after which more follows. */
private val GOING_ON = setOf("wait", "allow", "code", "wrong", "work")
private val PICTURES = setOf(960, 480, 240)
private const val FONTS = "composeResources/"

class RemoteActivity : ComponentActivity() {
    private lateinit var page: WebView
    private val store by lazy { RemoteStore.get(this) }
    private val storage get() = store.json
    private fun persist() = store.persist()

    private var session: TvSession? = null
    private var attempt: Job? = null
    private var search: Job? = null
    private var setup: Job? = null
    private var ready = false
    private var host = ""
    private var id = ""
    private var title = ""
    /** From the TV, for sealing one thing. Kept from the page, like the key itself. */
    private var once = ""
    private var field = Field(false)
    private val found = mutableMapOf<String, Hello>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = WebView(this)
        val container = android.widget.FrameLayout(this)
        paint(intent.getStringArrayExtra("colors")?.getOrNull(2).orEmpty(), container)
        container.addView(page)
        setContentView(container)
        container.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        page.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            textZoom = 100
        }
        page.isSaveEnabled = false
        page.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // Android took the page's memory back. Without this it closes the whole app.
                ready = false
                finish()
                return true
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val name = request.url.toString().removePrefix(ROOT)
                val type = when (name) {
                    "index.html" -> "text/html"
                    "layout.css", "screen.css", "sections.css", "colors.css" -> "text/css"
                    "icons.js", "sections.js", "colors.js", "screen.js" -> "application/javascript"
                    "font/jetbrains_sans_regular.ttf", "font/jetbrains_sans_bold.ttf",
                    "font/jetbrains_sans_semibold.ttf" -> "font/ttf"
                    else -> return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                }
                val data = if (type == "font/ttf") {
                    assets.list(FONTS.trimEnd('/'))?.firstNotNullOfOrNull {
                        runCatching { assets.open("$FONTS$it/$name") }.getOrNull()
                    }
                } else assets.open("remote/$name")
                return WebResourceResponse(type, "UTF-8", data)
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (url != ROOT + "index.html" || ready) return
                ready = true
                val options = storage.optJSONObject("options") ?: JSONObject()
                page.keepScreenOn = options.optBoolean("awake")
                event("init", JSONObject().put("options", options)
                    .put("scale", resources.configuration.fontScale)
                    .put("colors", org.json.JSONArray(intent.getStringArrayExtra("colors")?.toList().orEmpty())))
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) resumeRemote()
            }
        }
        page.addJavascriptInterface(object {
            @JavascriptInterface fun action(value: String) {
                page.post { if (ready && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) handle(value) }
            }
        }, "Phone")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (ready) page.evaluateJavascript("back()", null) else finish()
            }
        })
        page.loadUrl(ROOT + "index.html")
    }

    /** The strips behind the system bars and the page before it has loaded. */
    private fun paint(color: String, container: android.view.View = page.parent as android.view.View) {
        val value = runCatching { android.graphics.Color.parseColor(color) }.getOrNull() ?: return
        container.setBackgroundColor(value)
        page.setBackgroundColor(value)
    }

    private fun event(type: String, value: JSONObject = JSONObject()) {
        page.evaluateJavascript("update('$type',$value)", null)
    }

    override fun onStart() {
        super.onStart()
        TvShare.screen(true)
        if (ready) resumeRemote()
    }

    private fun resumeRemote() {
        val last = storage.optString("last")
        if (last.isNotEmpty()) connect(storage.optString("host"), last) else find()
    }

    override fun onStop() {
        attempt?.cancel()
        search?.cancel()
        session = null
        TvShare.screen(false)
        super.onStop()
    }

    override fun onDestroy() {
        ready = false
        page.removeJavascriptInterface("Phone")
        page.destroy()
        super.onDestroy()
    }

    private fun find() {
        attempt?.cancel()
        session = null
        event("find")
        scan()
    }

    private fun scan(recover: Boolean = false) {
        search?.cancel()
        found.clear()
        event("clear")
        fun step(name: String) = event("scan", JSONObject().put("step", name))
        val network = homeNetwork(this) ?: return step("wifi").also { RemoteLog.note("can't search: no Wi-Fi") }
        step("on")
        search = lifecycleScope.launch {
            sweep(this@RemoteActivity, network) { address, tv ->
                if (found.values.none { it.id == tv.id }) {
                    found[address] = tv
                    event("found", JSONObject().put("host", address).put("name", tv.name.ifBlank { address })
                        .put("current", tv.id == id && session != null))
                    if (recover && tv.id == id && session == null && attempt?.isActive != true)
                        connect(address, tv.id, retry = false)
                }
            }
            step("done")
        }
    }

    /** The TV sets up its own Home button when asked. Older versions don't say what TV they are on, and this phone does it then. */
    private var tvDoesSetup = false
    private var tvSettingUp = false

    private fun told(text: String) {
        val m = runCatching { JSONObject(text) }.getOrNull() ?: return
        runOnUiThread {
            if (!ready) return@runOnUiThread
            when (m.optString("t")) {
                "webTv" -> {
                    tvDoesSetup = !m.optBoolean("fire")
                    event("tvKind", JSONObject().put("fire", m.optBoolean("fire")))
                }
                "webSetup" -> if (tvSettingUp) m.optString("step").let {
                    event("setup", JSONObject().put("step", it))
                    if (it !in GOING_ON) tvSettingUp = false
                }
            }
        }
    }

    /** Lets a TV's Home button open Nuvio One. Only after the person asked for it here and allowed it on the TV. */
    private fun setUpHome(undo: Boolean) {
        if (!validHost(host)) return
        setup?.cancel()
        if (tvDoesSetup) {
            tvSettingUp = session?.tell(JSONObject().put("t", "webSetup").put("undo", undo).toString()) == true
            return event("setup", JSONObject().put("step", if (tvSettingUp) "wait" else "away"))
        }
        fun step(name: String) = runOnUiThread { if (ready && setup?.isActive == true) event("setup", JSONObject().put("step", name)) }
        setup = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            step("wait")
            var busy = false
            val end = try {
                val sockets = socketsTo(this@RemoteActivity, host) ?: throw java.io.IOException("No Wi-Fi")
                val key = withContext(Dispatchers.IO) { AdbKey.load(File(noBackupFilesDir, "tv_adb.key")) }
                TvAdb.use(host, key, sockets, asking = { step("allow") }) { adb ->
                    step("work")
                    if (undo) HomeSetup.undo(adb::shell) else HomeSetup.run(adb::shell)
                }
            } catch (e: java.io.IOException) { busy = e is TvBusy; null }
            step(when (end) {
                HomeSetup.End.DONE -> "done"
                HomeSetup.End.DONE_SLOWER -> "slower"
                HomeSetup.End.UNDONE -> "undone"
                HomeSetup.End.NO_APP -> "old"
                HomeSetup.End.NOT_CHOSEN -> "off"
                HomeSetup.End.NOT_KEPT -> "kept"
                null -> if (busy) "busy" else "fail"
            })
            // The step above is shown by the main thread's next turn, while this still counts as running.
            yield()
        }.also { it.start() }
    }

    private fun connect(address: String, expected: String, retry: Boolean = true) {
        if (!validHost(address)) return
        search?.cancel()
        attempt?.cancel()
        session = null
        once = ""
        field = Field(false)
        host = address
        id = expected
        title = found[address]?.name ?: if (expected.isNotEmpty() && expected == storage.optString("last")) storage.optString("name", host) else host
        event("connecting", JSONObject().put("name", title))
        val which = "connect (${if (storage.has("tv:$expected")) "saved TV" else if (expected.isNotEmpty()) "TV from the search" else "typed address"})"
        RemoteLog.note("$which: started, ${RemoteLog.whereIs(this, address)}")
        attempt = lifecycleScope.launch {
            var terminal = false
            var connected = false
            var off = false
            var shared: ((Msg) -> Boolean)? = null
            try {
                val sockets = socketsTo(this@RemoteActivity, address) ?: return@launch RemoteLog.note("$which: no network to reach it")
                val client = tvClient.newBuilder().socketFactory(sockets).build()
                val tv = hello(client, address, { RemoteLog.note("$which: " + when (it) {
                    RemoteLog.Miss.REFUSED -> "something is there, but Nuvio One isn't taking remotes"
                    RemoteLog.Miss.BLOCKED -> "blocked on this phone"
                    RemoteLog.Miss.SILENT -> "no answer"
                }) }) { off = true } ?: return@launch
                if (expected.isNotEmpty() && expected != tv.id) return@launch RemoteLog.note("$which: another TV has that address now")
                RemoteLog.note("$which: the TV answered")
                id = tv.id
                title = tv.name.ifBlank { address }
                val slot = "tv:" + id
                val link = TvSession(store.installId(), android.os.Build.MODEL)
                session = link
                link.run(client, address, tv, storage.optString(slot).ifEmpty { null }, {
                    storage.put(slot, it)
                    persist()
                }, { wrong ->
                    RemoteLog.note(if (wrong) "$which: wrong code" else "$which: waiting for the TV's code")
                    event("code", JSONObject().put("name", title).put("wrong", wrong))
                }, ::told) { msg ->
                    if (msg is State && shared == null) shared = link::send.also { TvShare.line.value = it }
                    TvShare.news.tryEmit(msg)
                    when (msg) {
                        Denied -> {
                            terminal = true
                            RemoteLog.note("$which: the TV said no")
                            val removed = storage.has(slot)
                            store.forget(id)
                            event(if (removed) "removed" else "denied")
                        }
                        is PairNo -> { terminal = true; RemoteLog.note("$which: too many wrong codes"); event("exhausted") }
                        is State -> {
                            if (!connected) RemoteLog.note("$which: connected")
                            connected = true
                            store.used(id, address, msg.name)
                            event("state", JSONObject(Wire.write(msg)).put("low", msg.sound.low))
                        }
                        is Notice -> event("message", JSONObject(Wire.write(msg)))
                        is Can -> {
                            once = msg.once
                            event("message", JSONObject(Wire.write(msg.copy(once = "+"))))
                        }
                        is Field -> {
                            field = msg
                            event("message", JSONObject(Wire.write(msg)))
                        }
                        is Page, is Details, is Pinned -> event("message", JSONObject(Wire.write(msg)))
                        // The watch asks for other sizes over the same line.
                        is Picture -> if (msg.px in PICTURES) event("message", JSONObject(Wire.write(msg)))
                        else -> Unit
                    }
                }
            } catch (_: java.io.IOException) {
                terminal = false
            } finally {
                shared?.let { TvShare.line.compareAndSet(it, null) }
                if (isActive) {
                    session = null
                    tvDoesSetup = false
                    if (tvSettingUp) {
                        tvSettingUp = false
                        event("setup", JSONObject().put("step", "away"))
                    }
                    if (!terminal) {
                        RemoteLog.note(if (connected) "$which: connection lost" else "$which: didn't work")
                        event("lost", JSONObject().put("name", title).put("off", off))
                        if ((connected || retry) && storage.optString("last") == id && id.isNotEmpty()) {
                            scan(recover = true)
                        }
                    }
                }
            }
        }
    }

    private fun sealed(words: String): String? {
        val key = storage.optString("tv:$id")
        val use = once
        once = ""
        return if (key.isEmpty() || use.isEmpty()) null else Keys.seal(key, use, words)
    }

    private fun handle(value: String) {
        val data = runCatching { JSONObject(value) }.getOrNull() ?: return
        when (data.optString("t")) {
            "exit" -> finish()
            "paint" -> paint(data.optString("color"))
            "find" -> find()
            "scan" -> scan()
            "retry" -> connect(host, id)
            "setup" -> setUpHome(data.optBoolean("undo"))
            "setupStop" -> {
                setup?.cancel()
                if (tvSettingUp) session?.tell("{\"t\":\"webSetupStop\"}")
                tvSettingUp = false
            }
            "setupCode" -> data.optString("code").takeIf { tvSettingUp && it.matches(Regex("[0-9]{6}")) }
                ?.let { session?.tell(JSONObject().put("t", "webSetupCode").put("code", it).toString()) }
            "connect" -> data.optString("host").let { connect(it, found[it]?.id.orEmpty()) }
            "pin" -> data.optString("value").takeIf { it.matches(Regex("[0-9]{4}")) }?.let { session?.type(it) }
            "buzz" -> page.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            "options" -> {
                page.keepScreenOn = data.optBoolean("awake")
                storage.put("options", data)
                runCatching { persist() }
            }
            "disconnect" -> {
                storage.remove("last")
                runCatching { persist() }
                find()
            }
            "keyboard" -> {
                page.requestFocus()
                page.post {
                    (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(page, 0)
                }
            }
            // Only a search goes as it is. Anything else can be a password or an address with a key in it.
            "type" -> (Wire.read(value) as? Type)?.let { typed ->
                if (field.live) session?.send(typed.copy(sealed = ""))
                else if (typed.done) sealed(typed.text)?.let { session?.send(Type(sealed = it, done = true)) }
            }
            "watchas" -> (Wire.read(value) as? WatchAs)?.let { who ->
                if (who.pin.isEmpty()) session?.send(who)
                else sealed(who.pin)?.let { session?.send(who.copy(pin = it)) }
            }
            "key", "volume", "song", "channel", "next", "stop", "track", "art", "seek", "golive", "browse", "do", "about" ->
                Wire.read(value)?.let { session?.send(it) }
        }
    }
}

internal fun validHost(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4 || parts.any { it.toIntOrNull()?.toString() != it || it.toInt() !in 0..255 }) return false
    return inTailnet(host) || java.net.InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray()).isSiteLocalAddress
}
