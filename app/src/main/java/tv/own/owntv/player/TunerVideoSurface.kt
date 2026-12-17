package tv.own.owntv.player

import android.media.tv.TvView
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
    val tvView = remember(context) { TvView(context).apply { keepScreenOn = true } }
    DisposableEffect(engine, tvView) {
        engine.attach(tvView)
        onDispose { engine.detach(tvView) }
    }
    AndroidView(factory = { tvView }, modifier = modifier.background(Color.Black))
}
