package tv.own.owntv.player

import android.view.InputDevice
import android.view.KeyEvent

/** How long Back must be held on the box's own remote (or the TV's, for an app on the TV itself). */
const val BACK_HOLD_MS = 600L

/**
 * The same for Back sent over HDMI by the television's remote (HDMI-CEC). Android lets go of such a key
 * by itself 550 ms after the last message from the TV (HdmiCecLocalDevice.FOLLOWER_SAFETY_TIMEOUT), so on
 * a TV that doesn't repeat a held key, a 600 ms hold can never be reached.
 */
const val BACK_HOLD_HDMI_MS = 450L

/** After a hold over HDMI has acted, further Backs closer together than this belong to the same hold. */
const val BACK_HOLD_HDMI_TAIL_MS = 700L

/** Whether [event] came from the television's remote over HDMI rather than from this device's own. */
fun isHdmiKey(event: KeyEvent): Boolean = event.isFromSource(InputDevice.SOURCE_HDMI)

/** What to do with one Back key event. */
enum class BackHoldResult {
    /** Not ours: Back goes on as usual. */
    PASS,

    /** A press begins: act if it is still down after the hold time. */
    START,

    /** Part of a hold that has acted already. */
    SWALLOW,

    /** Released, and held long enough, before the timer got to run: act now. */
    FIRE,
}

/**
 * Follows one held Back. A TV may send a held Back over HDMI as one press, as repeats, or as separate
 * presses (Samsung's Return becomes Exit after a second, and Android makes both of them Back), so once
 * the hold has acted, Backs that follow at once are dropped: they would leave full screen again.
 */
class BackHoldTracker {
    private var downAt = NONE
    private var fired = false
    private var firedOverHdmi = false
    private var lastAt = NONE
    private var pressSwallowed = false

    fun holdMs(hdmi: Boolean): Long = if (hdmi) BACK_HOLD_HDMI_MS else BACK_HOLD_MS

    /** The timer ran out with the key still down. */
    fun onHeld(hdmi: Boolean) {
        fired = true
        firedOverHdmi = hdmi
    }

    fun onDown(hdmi: Boolean, armed: Boolean, atMs: Long): BackHoldResult {
        val tail = hdmi && firedOverHdmi && lastAt != NONE && atMs - lastAt < BACK_HOLD_HDMI_TAIL_MS
        lastAt = atMs
        if (pressSwallowed || (downAt == NONE && !fired && tail)) {
            pressSwallowed = true
            return BackHoldResult.SWALLOW
        }
        if (downAt != NONE || fired) return BackHoldResult.PASS
        firedOverHdmi = false
        if (!armed) return BackHoldResult.PASS
        downAt = atMs
        return BackHoldResult.START
    }

    fun onUp(hdmi: Boolean, atMs: Long): BackHoldResult {
        lastAt = atMs
        val from = downAt
        val acted = fired
        val swallowed = pressSwallowed
        downAt = NONE
        fired = false
        pressSwallowed = false
        return when {
            acted || swallowed -> BackHoldResult.SWALLOW
            hdmi && from != NONE && atMs - from >= BACK_HOLD_HDMI_MS -> {
                firedOverHdmi = true
                BackHoldResult.FIRE
            }
            else -> BackHoldResult.PASS
        }
    }

    private companion object {
        const val NONE = -1L
    }
}
