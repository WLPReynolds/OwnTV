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
