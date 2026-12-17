package tv.own.owntv.player

import android.content.Context
import android.media.tv.TvView
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The TV's own tuner on screen: a [TvView] handed to [engine], which tunes it. The TV input draws the
 * picture on its own video layer; the HUD is drawn over it like any other surface. Leaving the
 * composition releases the input.
 */
@Composable
fun TunerVideoSurface(engine: TunerEngine, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val tvView = remember(context) { AppKeysTvView(context) }
    DisposableEffect(engine, tvView) {
        engine.attach(tvView)
        onDispose { engine.detach(tvView) }
    }
    AndroidView(factory = { tvView }, modifier = modifier.background(Color.Black))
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
            androidx.tv.material3.Text(line, color = Color.White, fontSize = 12.sp, maxLines = 1)
        }
    }
}
