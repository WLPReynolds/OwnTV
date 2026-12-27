package tv.own.owntv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import tv.own.owntv.ui.theme.mpx
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import tv.own.owntv.R
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background

/**
 * A small in-app toast: a transient, themed message pinned to the bottom-center of the screen — nicer than a
 * system [android.widget.Toast] on a TV (legible app font, OwnTV colors). Auto-dismisses after ~2.2s, or
 * after the duration [InAppToastState.show] was given for a message too long to read in that time.
 *
 * Usage: `val toast = rememberInAppToast()` near the top of a screen; call `toast.show("…")` from a click
 * lambda; render [InAppToast] once as a sibling overlay (it stacks like the long-press menus). Emits nothing
 * while idle, so it costs nothing and never intercepts D-pad focus when there's no message.
 */
@Stable
class InAppToastState {
    internal var message by mutableStateOf<String?>(null)
        private set
    internal var tick by mutableLongStateOf(0L)
        private set
    internal var durationMs by mutableLongStateOf(DEFAULT_DURATION_MS)
        private set

    fun show(text: String, durationMs: Long = DEFAULT_DURATION_MS) {
        message = text
        this.durationMs = durationMs
        tick++
    }

    internal fun clear() {
        message = null
    }

    companion object {
        const val DEFAULT_DURATION_MS = 2_200L
    }
}

@Composable
fun rememberInAppToast(): InAppToastState = remember { InAppToastState() }

@Composable
fun InAppToast(state: InAppToastState, accent: Boolean = false) {
    val msg = state.message ?: return
    // Re-run the timer every time show() bumps the tick (so repeated identical messages re-trigger).
    LaunchedEffect(state.tick) {
        delay(state.durationMs)
        state.clear()
    }
    // A pill at the bottom centre in the logo's amber with ink text: the glass pill it replaced was dark on
    // the guide's dark background and hard to see from the sofa. [accent] uses the app's accent instead
    // (the "Press Back again to exit" toast), with the accent's own text colour.
    val background = if (accent) tv.own.owntv.ui.theme.stageAccent.accent else colorResource(R.color.slightlygood_icon_bg)
    val ink = if (accent) tv.own.owntv.ui.theme.stageAccent.onAccent else ToastInk
    Box(
        modifier = Modifier.fillMaxSize().wrapContentSize(Alignment.BottomCenter).padding(bottom = 90.mpx),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            msg,
            modifier = Modifier
                .shadow(12.mpx, RoundedCornerShape(30.mpx))
                .background(background, RoundedCornerShape(30.mpx))
                .padding(horizontal = 30.mpx, vertical = 16.mpx),
            style = tv.own.owntv.ui.theme.stageText(19, 700),
            color = ink,
        )
    }
}

/** The logo's near-black ink, for text on the amber toast. */
private val ToastInk = androidx.compose.ui.graphics.Color(0xFF14110C)
