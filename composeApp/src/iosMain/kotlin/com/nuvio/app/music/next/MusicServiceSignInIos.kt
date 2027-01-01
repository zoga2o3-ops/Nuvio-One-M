@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import java.net.URI
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.UIAction
import platform.UIKit.UIButton
import platform.UIKit.UIButtonTypeSystem
import platform.UIKit.UIColor
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIControlStateNormal
import platform.UIKit.UIFont
import platform.UIKit.UILabel
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UINavigationController
import platform.UIKit.UIScreen
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private const val SERVICE_LOGIN_WAITING = "Sign in to your account. This window closes by itself when you're signed in."
private const val SERVICE_LOGIN_CHECKING = "Checking the sign-in..."
private const val SERVICE_LOGIN_TIMEOUT = "Sign-in timed out. Close this window and try again."

private const val CAPTURE_SCRIPT = """
(function(){
 if (window.__nuvioCaptureInstalled) return;
 window.__nuvioCaptureInstalled = true;
 var box = window.__nuvioCapture = { reqs: [] };
 function add(url, headers) {
   try {
     var list = [];
     for (var k in headers) { if (Object.prototype.hasOwnProperty.call(headers,k)) list.push([String(k), String(headers[k])]); }
     box.reqs.push([String(url||''), list]);
     if (box.reqs.length > 80) box.reqs.shift();
   } catch(e) {}
 }
 function headersOf(h) {
   var out = {};
   if (!h) return out;
   try {
     if (typeof Headers !== 'undefined' && h instanceof Headers) { h.forEach(function(v,k){ out[k]=v; }); }
     else if (Array.isArray(h)) { h.forEach(function(p){ if (p && p.length >= 2) out[p[0]] = p[1]; }); }
     else { for (var k in h) { if (Object.prototype.hasOwnProperty.call(h,k)) out[k] = h[k]; } }
   } catch(e) {}
   return out;
 }
 var origFetch = window.fetch;
 if (origFetch) {
   window.fetch = function(input, init) {
     try {
       var url = typeof input === 'string' ? input : (input && input.url) || '';
       var headers = {};
       if (input && input.headers) headers = headersOf(input.headers);
       if (init && init.headers) { var extra = headersOf(init.headers); for (var k in extra) headers[k] = extra[k]; }
       add(url, headers);
     } catch(e) {}
     return origFetch.apply(this, arguments);
   };
 }
 var OrigXHR = window.XMLHttpRequest;
 if (OrigXHR) {
   var open = OrigXHR.prototype.open;
   var setHeader = OrigXHR.prototype.setRequestHeader;
   var send = OrigXHR.prototype.send;
   OrigXHR.prototype.open = function(method, url) {
     try { this.__nuvioUrl = url; this.__nuvioHeaders = {}; } catch(e) {}
     return open.apply(this, arguments);
   };
   OrigXHR.prototype.setRequestHeader = function(k, v) {
     try { if (!this.__nuvioHeaders) this.__nuvioHeaders = {}; this.__nuvioHeaders[k] = v; } catch(e) {}
     return setHeader.apply(this, arguments);
   };
   OrigXHR.prototype.send = function() {
     try { add(this.__nuvioUrl || '', this.__nuvioHeaders || {}); } catch(e) {}
     return send.apply(this, arguments);
   };
 }
 window.open = function(url) {
   try { if (url && String(url).indexOf('http') === 0) window.location.href = String(url); } catch(e) {}
   return window;
 };
 document.addEventListener('click', function(e) {
   try {
     var a = e.target && e.target.closest ? e.target.closest('a[target=_blank]') : null;
     if (a && a.href) { e.preventDefault(); window.location.href = a.href; }
   } catch(err) {}
 }, true);
})();
"""

@Composable
internal fun MusicServiceSignInSheet(
    service: MusicService,
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val host = LocalUIViewController.current
    val context = musicAppContext()
    val latestResult = rememberUpdatedState<(Boolean) -> Unit> { ok ->
        if (ok) onSignedIn() else onDismiss()
    }
    val holder = remember(service, host) {
        MusicServiceLoginHolder(host, context, service) { ok -> latestResult.value(ok) }
    }
    LaunchedEffect(holder) { holder.launch() }
    DisposableEffect(holder) {
        onDispose { holder.dispose() }
    }
}

private class MusicServiceLoginHolder(
    private val host: UIViewController,
    private val context: Context,
    private val service: MusicService,
    private val onResult: (Boolean) -> Unit,
) {
    private var active: MusicServiceLoginController? = null

    fun launch() {
        dispatch_async(dispatch_get_main_queue()) {
            if (active != null) {
                onResult(false)
                return@dispatch_async
            }
            var top: UIViewController = host
            while (true) {
                top = top.presentedViewController ?: break
            }
            if (top !== host) {
                onResult(false)
                return@dispatch_async
            }
            val controller = runCatching { MusicServiceLoginController(context, service) }.getOrNull()
            if (controller == null) {
                onResult(false)
                return@dispatch_async
            }
            active = controller
            controller.onFinished = { connected ->
                if (active === controller) active = null
                onResult(connected)
            }
            runCatching {
                host.presentViewController(controller.navigation, animated = true, completion = null)
                controller.begin()
            }.onFailure {
                active = null
                controller.dispose()
                onResult(false)
            }
        }
    }

    fun dispose() {
        dispatch_async(dispatch_get_main_queue()) {
            val controller = active
            active = null
            controller?.dispose()
        }
    }
}

private class MusicServiceTokenCapture(private val service: MusicService) {
    private var bearer = ""
    private var userToken = ""
    private var cookieUserToken = ""

    fun onJson(raw: String) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val reqs: JSONArray = root.optJSONArray("reqs") ?: return
        for (i in 0 until reqs.length()) {
            val row = reqs.optJSONArray(i) ?: continue
            val url = row.optString(0)
            val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: continue
            if (service.tokenHosts.none { host == it || host.endsWith(".$it") }) continue
            val headers = row.optJSONArray(1) ?: continue
            for (j in 0 until headers.length()) {
                val pair = headers.optJSONArray(j) ?: continue
                val name = pair.optString(0).lowercase()
                val value = pair.optString(1)
                when (name) {
                    "authorization" -> if (value.startsWith("Bearer ", ignoreCase = true)) {
                        val token = value.substring(7).trim()
                        val apiHost = when (service) {
                            MusicService.APPLE -> host == "amp-api.music.apple.com"
                            MusicService.TIDAL -> host.endsWith("tidal.com")
                        }
                        if (apiHost && token.isNotBlank()) bearer = token
                    }
                    "media-user-token" -> if (service == MusicService.APPLE && value.isNotBlank()) {
                        userToken = value.trim()
                    }
                }
            }
        }
    }

    fun setCookieUserToken(token: String) {
        if (token.isNotBlank()) cookieUserToken = token.trim()
    }

    fun snapshot(): Pair<String, String> {
        val user = if (service == MusicService.APPLE) userToken.ifBlank { cookieUserToken } else userToken
        return bearer to user
    }

    fun ready(bearer: String, user: String): Boolean = when (service) {
        MusicService.APPLE -> user.isNotBlank()
        MusicService.TIDAL -> bearer.isNotBlank()
    }
}

private class MusicServiceLoginController(
    private val context: Context,
    private val service: MusicService,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val capture = MusicServiceTokenCapture(service)
    private val webDelegate = MusicServiceWebDelegate(
        onPageLoaded = { poll() },
        onFailed = { error ->
            if (error.code.toInt() != -999 && !finished) {
                statusLabel.text = "The sign-in page couldn't be loaded."
            }
        },
    )

    private lateinit var webView: WKWebView
    private lateinit var statusLabel: UILabel
    lateinit var navigation: UINavigationController
        private set

    var onFinished: (Boolean) -> Unit = {}

    private var finished = false
    private var validating = false
    private var lastTried = ""
    private var retryAt = 0L

    init {
        val (width, height) = UIScreen.mainScreen.bounds.useContents { size.width to size.height }
        val headerHeight = 56.0

        val config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore.defaultDataStore()
        val content = WKUserContentController()
        content.addUserScript(
            WKUserScript(
                source = CAPTURE_SCRIPT,
                injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                forMainFrameOnly = false,
            )
        )
        config.userContentController = content
        val web = WKWebView(
            frame = CGRectMake(0.0, headerHeight, width, (height - headerHeight).coerceAtLeast(1.0)),
            configuration = config,
        )
        web.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        web.navigationDelegate = webDelegate
        webView = web

        val label = UILabel()
        label.setFrame(CGRectMake(16.0, 6.0, (width - 108.0).coerceAtLeast(1.0), 44.0))
        label.autoresizingMask = UIViewAutoresizingFlexibleWidth
        label.numberOfLines = 2
        label.textAlignment = NSTextAlignmentCenter
        label.font = UIFont.systemFontOfSize(13.0)
        label.textColor = UIColor.darkGrayColor
        label.text = SERVICE_LOGIN_WAITING
        statusLabel = label

        val container = UIView(frame = CGRectMake(0.0, 0.0, width, height))
        container.backgroundColor = UIColor.whiteColor
        container.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        container.addSubview(label)
        container.addSubview(web)

        val root = UIViewController(nibName = null, bundle = null)
        root.view = container
        root.title = service.label

        val cancelButton = UIButton.buttonWithType(UIButtonTypeSystem)
        cancelButton.setTitle("Cancel", forState = UIControlStateNormal)
        cancelButton.titleLabel?.font = UIFont.systemFontOfSize(16.0)
        cancelButton.addAction(
            UIAction.actionWithHandler { _ -> finish(false) },
            forControlEvents = UIControlEventTouchUpInside,
        )
        cancelButton.sizeToFit()
        cancelButton.setFrame(CGRectMake((width - 86.0).coerceAtLeast(0.0), 8.0, 70.0, 36.0))
        container.addSubview(cancelButton)

        val nav = UINavigationController(rootViewController = root)
        nav.modalPresentationStyle = UIModalPresentationFullScreen
        navigation = nav
    }

    fun begin() {
        statusLabel.text = SERVICE_LOGIN_WAITING
        val request = NSMutableURLRequest(
            uRL = NSURL(string = service.loginUrl),
            cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
            timeoutInterval = 60.0,
        )
        webView.loadRequest(request)
        scope.launch {
            while (isActive && !finished) {
                delay(1_500L)
                poll()
            }
        }
        scope.launch {
            delay(5 * 60 * 1000L)
            if (!finished) statusLabel.text = SERVICE_LOGIN_TIMEOUT
        }
    }

    private fun poll() {
        if (finished) return
        webView.evaluateJavaScript(
            "JSON.stringify(window.__nuvioCapture || {reqs: []})",
            completionHandler = { result, _ ->
                if (!finished) {
                    val raw = result as? String
                    if (!raw.isNullOrBlank()) capture.onJson(raw)
                    maybeValidate()
                }
            },
        )
        if (service == MusicService.APPLE) checkCookies()
    }

    private fun checkCookies() {
        WKWebsiteDataStore.defaultDataStore().httpCookieStore.getAllCookies { cookies ->
            val media = cookies.orEmpty()
                .filterIsInstance<NSHTTPCookie>()
                .firstOrNull { cookie ->
                    cookie.name == "media-user-token" &&
                        cookie.domain.orEmpty().endsWith("apple.com", ignoreCase = true) &&
                        !cookie.value.isNullOrBlank()
                }
                ?.value
            if (!media.isNullOrBlank()) {
                dispatch_async(dispatch_get_main_queue()) {
                    if (!finished) {
                        capture.setCookieUserToken(media)
                        maybeValidate()
                    }
                }
            }
        }
    }

    private fun maybeValidate() {
        if (finished || validating) return
        val (bearer, user) = capture.snapshot()
        if (!capture.ready(bearer, user)) return
        val key = "$bearer|$user"
        if (key == lastTried) return
        if (System.currentTimeMillis() < retryAt) return
        lastTried = key
        validating = true
        statusLabel.text = SERVICE_LOGIN_CHECKING
        scope.launch {
            val result = withContext(Dispatchers.IO) { MusicServiceConnector.connect(service, bearer, user) }
            validating = false
            if (finished) return@launch
            val library = result.getOrNull()
            if (library != null) {
                MusicServiceSession.save(context, service, bearer, user, library.accountName)
                finish(true)
            } else {
                val message = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                statusLabel.text = message ?: SERVICE_LOGIN_WAITING
                lastTried = ""
                retryAt = System.currentTimeMillis() + 8_000L
            }
        }
    }

    fun finish(success: Boolean) {
        if (finished) return
        finished = true
        scope.cancel()
        webView.stopLoading()
        val callback = onFinished
        if (navigation.presentingViewController != null) {
            navigation.dismissViewControllerAnimated(flag = true, completion = { callback(success) })
        } else {
            callback(success)
        }
    }

    fun dispose() {
        if (finished) return
        finished = true
        scope.cancel()
        webView.stopLoading()
        webView.navigationDelegate = null
        if (navigation.presentingViewController != null) {
            navigation.dismissViewControllerAnimated(flag = false, completion = null)
        }
    }
}

private class MusicServiceWebDelegate(
    private val onPageLoaded: () -> Unit,
    private val onFailed: (NSError) -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        onPageLoaded()
    }

    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        onFailed(withError)
    }
}
