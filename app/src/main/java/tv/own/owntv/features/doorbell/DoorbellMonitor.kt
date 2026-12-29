package tv.own.owntv.features.doorbell

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How the connection to Home Assistant is doing, for the settings page. */
enum class DoorbellLink { OFF, CONNECTING, CONNECTED, REFUSED, UNREACHABLE }

enum class DoorbellPicture { NONE, WAITING, PLAYING }

/** The alert on screen. [aspect] is the camera picture's shape, once it is known. */
data class DoorbellAlert(val id: Long, val picture: DoorbellPicture, val aspect: Float = 16f / 9f)

/**
 * Listens for the doorbell while the app is on screen, and runs the alert: how long it stays, and what
 * happens when the camera's picture is slow or never comes. Everything here runs on the main thread.
 */
class DoorbellMonitor(private val store: DoorbellStore, private val client: HomeAssistantClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null
    private var showing: Job? = null
    private var lastRingAt = -REPEAT_MS

    private val _link = MutableStateFlow(DoorbellLink.OFF)
    val link: StateFlow<DoorbellLink> = _link.asStateFlow()

    private val _alert = MutableStateFlow<DoorbellAlert?>(null)
    val alert: StateFlow<DoorbellAlert?> = _alert.asStateFlow()

    /** The live connection, for the camera; null while there is none. */
    var socket: HaSocket? = null
        private set

    val cameraId: String get() = store.config.value.cameraId

    private data class Target(val session: HaSession, val doorbellId: String)

    /** The app came on screen. */
    fun start() {
        if (listening?.isActive == true) return
        listening = scope.launch {
            store.config
                .map { c -> c.session?.takeIf { c.mode != DoorbellMode.OFF && c.doorbellId.isNotEmpty() }?.let { Target(it, c.doorbellId) } }
                .distinctUntilChanged()
                .collectLatest { target -> if (target == null) _link.value = DoorbellLink.OFF else stayConnected(target) }
        }
    }

    /** The app left the screen: no connection is kept, and an alert does not wait for the return. */
    fun stop() {
        listening?.cancel()
        listening = null
        _link.value = DoorbellLink.OFF
        dismiss()
    }

    private suspend fun stayConnected(target: Target) {
        val detector = DoorbellPressDetector(target.doorbellId)
        var wait = FIRST_RETRY_MS
        while (true) {
            _link.value = DoorbellLink.CONNECTING
            var mine: HaSocket? = null
            try {
                val opened = client.connect(target.session)
                mine = opened
                opened.subscribe("subscribe_entities", { put("entity_ids", org.json.JSONArray().put(target.doorbellId)) }) { event ->
                    scope.launch { if (detector.isPress(event) && listening?.isActive == true) onPress() }
                }
                socket = opened
                _link.value = DoorbellLink.CONNECTED
                wait = FIRST_RETRY_MS
                opened.awaitEnd()
            } catch (e: HaFailure.Refused) {
                // Asking again with a token Home Assistant turned down could get this device banned there.
                _link.value = DoorbellLink.REFUSED
                awaitCancellation()
            } catch (e: HaFailure) {
                Log.i(TAG, "no connection: ${e.message}")
            } finally {
                socket = null
                mine?.close()
            }
            _link.value = DoorbellLink.UNREACHABLE
            delay(wait)
            wait = (wait * 2).coerceAtMost(LAST_RETRY_MS)
        }
    }

    private fun onPress() {
        // Some Ring models report one press twice.
        val now = SystemClock.elapsedRealtime()
        val repeat = now - lastRingAt < REPEAT_MS
        lastRingAt = now
        if (!repeat) show()
    }

    /** Settings › Doorbell › Test alert: as a press would look on this device now. */
    fun test() = show()

    private fun show() {
        val config = store.config.value
        val camera = config.mode == DoorbellMode.CAMERA && config.cameraId.isNotEmpty() && socket != null
        val id = SystemClock.elapsedRealtimeNanos()
        showing?.cancel()
        _alert.value = DoorbellAlert(id, if (camera) DoorbellPicture.WAITING else DoorbellPicture.NONE)
        if (config.chime) DoorbellChime.play()
        showing = scope.launch {
            val shownAt = SystemClock.elapsedRealtime()
            if (camera) {
                val settled = withTimeoutOrNull(PICTURE_WAIT_MS) { _alert.first { it?.id != id || it.picture != DoorbellPicture.WAITING } }
                if (settled?.picture == DoorbellPicture.PLAYING) {
                    // Until its time is up, or the picture stops.
                    withTimeoutOrNull(config.cameraSeconds * 1000L) { _alert.first { it?.picture != DoorbellPicture.PLAYING } }
                    _alert.value = null
                    return@launch
                }
                _alert.value = _alert.value?.copy(picture = DoorbellPicture.NONE)
            }
            // The banner alone: whatever is left of its normal time.
            delay((config.bannerSeconds * 1000L - (SystemClock.elapsedRealtime() - shownAt)).coerceAtLeast(0))
            _alert.value = null
        }
    }

    fun dismiss() {
        showing?.cancel()
        showing = null
        _alert.value = null
    }

    fun onPicturePlaying(id: Long, aspect: Float) {
        _alert.value = _alert.value?.takeIf { it.id == id }?.copy(picture = DoorbellPicture.PLAYING, aspect = aspect) ?: _alert.value
    }

    fun onPictureFailed(id: Long, why: String) {
        Log.i(TAG, "camera: $why")
        _alert.value = _alert.value?.takeIf { it.id == id }?.copy(picture = DoorbellPicture.NONE) ?: _alert.value
    }

    private companion object {
        const val TAG = "Doorbell"
        const val FIRST_RETRY_MS = 2_000L
        const val LAST_RETRY_MS = 60_000L
        const val REPEAT_MS = 5_000L
        /** Ring's picture comes through its cloud, and a battery doorbell has to wake up first. */
        const val PICTURE_WAIT_MS = 15_000L
    }
}
