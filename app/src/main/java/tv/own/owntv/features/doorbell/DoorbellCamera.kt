package tv.own.owntv.features.doorbell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The doorbell camera's live picture: Home Assistant hands out Ring's only as WebRTC, which Android's web
 * view can play, so a small page of the app's own (assets/doorbell_camera.html) shows it and this class
 * carries its messages to Home Assistant and back. Cameras Home Assistant streams itself (a ring-mqtt one)
 * come the same way. Nothing from the network is ever loaded into the page.
 *
 * Main thread only. [release] ends the session, so Ring's camera does not stay on.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class DoorbellCamera(
    context: Context,
    private val socket: HaSocket,
    private val cameraId: String,
    private val onPlaying: () -> Unit,
    private val onFailed: (why: String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var subscription: Int? = null
    private var sessionId: String? = null
    /** The page's candidates that came before Home Assistant named the session. */
    private val early = mutableListOf<JSONObject>()
    private var released = false
    private var begun = false
    /** The web view's process is gone: the view may only be destroyed now. */
    private var crashed = false

    /** Throws where the device has no usable web view; the caller then shows the banner alone. */
    val view: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(android.graphics.Color.BLACK)
        isFocusable = false
        settings.javaScriptEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        addJavascriptInterface(Bridge(), "app")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) = begin()

            // Without this, a crash of the web view's own process would take the whole app with it.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                crashed = true
                fail("web view gone")
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            // Otherwise the web view draws a big grey play symbol where the video is still to come.
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        loadUrl("file:///android_asset/doorbell_camera.html")
    }

    private fun begin() {
        if (begun || released) return
        begun = true
        scope.launch {
            try {
                val config = socket.call("camera/webrtc/get_client_config") { put("entity_id", cameraId) } as? JSONObject
                js("begin(${config ?: JSONObject()})")
            } catch (e: HaFailure) {
                fail(e.message.orEmpty())
            }
        }
    }

    private fun offer(sdp: String) {
        scope.launch {
            try {
                val id = socket.subscribe(
                    "camera/webrtc/offer",
                    { put("entity_id", cameraId).put("offer", sdp) },
                ) { event -> scope.launch { onSignal(event) } }
                if (released) socket.unsubscribe(id) else subscription = id
            } catch (e: HaFailure) {
                fail(e.message.orEmpty())
            }
        }
    }

    private fun onSignal(event: JSONObject) {
        when (event.optString("type")) {
            "session" -> {
                sessionId = event.optString("session_id")
                early.forEach(::sendCandidate)
                early.clear()
            }
            "answer" -> js("answer(${JSONObject.quote(event.optString("answer"))})")
            "candidate" -> event.optJSONObject("candidate")?.let { js("candidate($it)") }
            "error" -> fail(event.optString("code"))
        }
    }

    private fun sendCandidate(candidate: JSONObject) {
        val session = sessionId
        if (session == null) {
            early += candidate
            return
        }
        scope.launch {
            // One candidate turned down is not the end: another usually works.
            runCatching {
                socket.call("camera/webrtc/candidate") {
                    put("entity_id", cameraId).put("session_id", session).put("candidate", candidate)
                }
            }
        }
    }

    private fun js(script: String) {
        if (!released && !crashed) view.evaluateJavascript(script, null)
    }

    private fun fail(why: String) {
        if (!released) onFailed(why)
    }

    /** After the view has left the screen. */
    fun release() {
        if (released) return
        js("finish()")
        released = true
        subscription?.let(socket::unsubscribe)
        scope.cancel()
        runCatching { view.destroy() }
    }

    /** What the page may call; these arrive on the web view's own thread. */
    private inner class Bridge {
        @JavascriptInterface
        fun offer(sdp: String) { scope.launch { this@DoorbellCamera.offer(sdp) } }

        @JavascriptInterface
        fun candidate(json: String) { scope.launch { sendCandidate(JSONObject(json)) } }

        @JavascriptInterface
        fun playing(width: Int, height: Int) {
            scope.launch { if (!released && width > 0 && height > 0) onPlaying() }
        }

        @JavascriptInterface
        fun failed(why: String) { scope.launch { fail(why) } }
    }
}
