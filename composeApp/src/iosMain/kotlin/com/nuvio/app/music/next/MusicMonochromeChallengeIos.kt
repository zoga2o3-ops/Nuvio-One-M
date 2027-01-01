@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import android.content.Context
import androidx.compose.runtime.Composable
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSError
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.UIAction
import platform.UIKit.UIApplication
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
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Compose entry point kept for callers that show an inline Monochrome check. The iOS check is presented modally. */
@Composable
internal fun MusicWebCheckCard() = Unit

/** Presents Monochrome's bot check in a WKWebView and returns the token it puts in the hidden field. */
internal object MusicWebCheck {
    @Volatile
    private var active: MonochromeChallengeController? = null

    fun challengeFor(context: Context): MonochromeChallenge = object : MonochromeChallenge {
        override suspend fun token(pageUrl: String, tokenField: String): String? =
            suspendCancellableCoroutine { continuation ->
                dispatch_async(dispatch_get_main_queue()) {
                    if (active != null) {
                        if (continuation.isActive) continuation.resume(null)
                        return@dispatch_async
                    }
                    val presenter = topController()
                    if (presenter == null) {
                        if (continuation.isActive) continuation.resume(null)
                        return@dispatch_async
                    }
                    val controller = runCatching {
                        MonochromeChallengeController(pageUrl, tokenField) { token ->
                            if (active === activeController) active = null
                            if (continuation.isActive) continuation.resume(token)
                        }
                    }.getOrNull()
                    if (controller == null) {
                        if (continuation.isActive) continuation.resume(null)
                        return@dispatch_async
                    }
                    active = controller
                    activeController = controller
                    continuation.invokeOnCancellation {
                        dispatch_async(dispatch_get_main_queue()) {
                            if (active === controller) active = null
                            controller.dispose()
                        }
                    }
                    runCatching {
                        presenter.presentViewController(controller.navigation, animated = true, completion = null)
                        controller.begin()
                    }.onFailure {
                        if (active === controller) active = null
                        controller.dispose()
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
    }

    private var activeController: MonochromeChallengeController? = null

    private fun topController(): UIViewController? {
        val window = UIApplication.sharedApplication.keyWindow ?: return null
        var controller = window.rootViewController ?: return null
        while (true) {
            controller = controller.presentedViewController ?: break
        }
        return controller
    }
}

private class MonochromeChallengeController(
    private val pageUrl: String,
    private val tokenField: String,
    private val onFinished: (String?) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val delegate = ChallengeNavigationDelegate(
        onLoaded = { poll() },
        onFailed = { error -> if (error.code.toInt() != -999 && !finished) statusLabel.text = "Couldn't load the check." },
    )

    private lateinit var webView: WKWebView
    private lateinit var statusLabel: UILabel
    lateinit var navigation: UINavigationController
        private set

    private var finished = false

    init {
        val (width, height) = UIScreen.mainScreen.bounds.useContents { size.width to size.height }
        val headerHeight = 56.0

        val config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore.defaultDataStore()
        val web = WKWebView(
            frame = CGRectMake(0.0, headerHeight, width, (height - headerHeight).coerceAtLeast(1.0)),
            configuration = config,
        )
        web.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        web.navigationDelegate = delegate
        webView = web

        val label = UILabel()
        label.setFrame(CGRectMake(16.0, 6.0, (width - 108.0).coerceAtLeast(1.0), 44.0))
        label.autoresizingMask = UIViewAutoresizingFlexibleWidth
        label.numberOfLines = 2
        label.textAlignment = NSTextAlignmentCenter
        label.font = UIFont.systemFontOfSize(13.0)
        label.textColor = UIColor.darkGrayColor
        label.text = "Complete the check to play from Monochrome."
        statusLabel = label

        val container = UIView(frame = CGRectMake(0.0, 0.0, width, height))
        container.backgroundColor = UIColor.whiteColor
        container.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        container.addSubview(label)
        container.addSubview(web)

        val root = UIViewController(nibName = null, bundle = null)
        root.view = container
        root.title = "Monochrome check"

        val cancelButton = UIButton.buttonWithType(UIButtonTypeSystem)
        cancelButton.setTitle("Cancel", forState = UIControlStateNormal)
        cancelButton.titleLabel?.font = UIFont.systemFontOfSize(16.0)
        cancelButton.addAction(
            UIAction.actionWithHandler { _ -> finish(null) },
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
        val request = NSMutableURLRequest(
            uRL = NSURL(string = pageUrl),
            cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
            timeoutInterval = 60.0,
        )
        webView.loadRequest(request)
        scope.launch {
            while (isActive && !finished) {
                delay(1_000L)
                poll()
            }
        }
        scope.launch {
            delay(180_000L)
            if (!finished) finish(null)
        }
    }

    private fun poll() {
        if (finished) return
        val field = tokenField.replace("\"", "\\\"")
        val js = "(function(){var e=document.querySelector('input[name=\"$field\"]')||document.querySelector('textarea[name=\"$field\"]');return e&&e.value?String(e.value):'';})()"
        webView.evaluateJavaScript(js, completionHandler = { result, _ ->
            if (finished) return@evaluateJavaScript
            val token = (result as? String)?.trim().orEmpty()
            if (token.isNotEmpty()) finish(token)
        })
    }

    fun finish(token: String?) {
        if (finished) return
        finished = true
        scope.cancel()
        webView.stopLoading()
        val callback = onFinished
        if (navigation.presentingViewController != null) {
            navigation.dismissViewControllerAnimated(flag = true, completion = { callback(token) })
        } else {
            callback(token)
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

private class ChallengeNavigationDelegate(
    private val onLoaded: () -> Unit,
    private val onFailed: (NSError) -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        onLoaded()
    }

    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        onFailed(withError)
    }
}
