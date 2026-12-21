package tv.own.owntv.player

import android.content.Context
import android.media.tv.TvView
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The TV's own tuner on screen. There is ONE [TvView] for the app, moved between the guide's preview
 * pane and the full-screen player: a TvView keeps its session with the TV input while it moves (only
 * its surface is swapped), so going full screen or back to the pane shows the picture at once instead
 * of tuning the channel again. The input is let go when no player box holds the view any more.
 */
@Composable
fun TunerVideoSurface(engine: TunerEngine, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx -> FrameLayout(ctx) },
        update = { box -> SharedTunerView.claim(box, engine) },
        onRelease = { box -> SharedTunerView.release(box, engine) },
        modifier = modifier.background(Color.Black),
    )
}

/** The app's one TvView, and which player box shows it. */
private object SharedTunerView {
    /** How long the view may sit in no player box before the input is let go. */
    private const val RELEASE_GRACE_MS = 1_500L

    private var view: AppKeysTvView? = null

    fun claim(box: FrameLayout, engine: TunerEngine) {
        val tv = view?.takeIf { it.context === box.context } ?: AppKeysTvView(box.context).also { view = it }
        if (tv.parent !== box) {
            (tv.parent as? ViewGroup)?.removeView(tv)
            box.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        engine.attach(tv) // the same view: nothing to do; a new one (a new activity): tunes it
    }

    fun release(box: FrameLayout, engine: TunerEngine) {
        val tv = view ?: return
        if (tv.parent !== box) return // already taken by the next player box
        box.removeView(tv)
        // The next box (full screen ↔ pane) claims it a frame or two later: the two player states
        // arrive separately, so the old box can go a frame before the new one comes. Letting the input
        // go at once would tune the channel again; it is let go only when no box has claimed it after
        // a moment.
        box.postDelayed({ if (tv.parent == null) engine.detach(tv) }, RELEASE_GRACE_MS)
    }
}

/**
 * A [TvView] that leaves the remote to the app. A plain one passes every key it sees to the TV input,
 * which takes them (the number keys tuned the Philips' own channel list instead of the app's), so this
 * one never takes focus and never forwards a key.
 */
private class AppKeysTvView(context: Context) : TvView(context) {
    init {
        keepScreenOn = true
        isFocusable = false
        isFocusableInTouchMode = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = false
}

/**
 * Temporary: the satellite diagnostics lines, newest first, in a small panel over everything for five
 * minutes after a satellite tune, so one photo shows what the TV input and the app did.
 */
@Composable
fun TunerDiagnosticsPanel(engine: TunerEngine, modifier: Modifier = Modifier) {
    val lines by engine.diagLines.collectAsStateWithLifecycle()
    if (lines.isEmpty()) return
    androidx.compose.foundation.layout.Column(
        modifier
            .padding(16.dp)
            .widthIn(max = 560.dp)
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(10.dp),
    ) {
        lines.forEach { line ->
            androidx.tv.material3.Text(line, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}
