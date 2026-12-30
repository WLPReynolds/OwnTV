package tv.own.owntv.features.doorbell

import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.Text
import org.koin.compose.koinInject
import tv.own.owntv.R
import tv.own.owntv.features.pip.PictureInPicture
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText

/**
 * The doorbell alert, top right over whatever the app is showing. Composed once, beside the shell, so it
 * also covers the profile gate and set-up.
 */
@Composable
fun DoorbellOverlay(activity: ComponentActivity) {
    val monitor = koinInject<DoorbellMonitor>()
    val pip = koinInject<PictureInPicture>()
    val alert by monitor.alert.collectAsStateWithLifecycle()
    val inPip by pip.inWindow.collectAsStateWithLifecycle()
    val shown = alert ?: return
    // The small picture-in-picture window has no room for it.
    if (inPip) return
    // Where Back does not arrive as a key (Android 16's back gesture); otherwise MainActivity takes the key.
    BackHandler { monitor.dismiss() }
    key(shown.id) {
        AlertWindow(activity) { DoorbellCard(shown, monitor, activity.resources.displayMetrics) }
    }
}

/**
 * A window of its own above the activity's: the app's popups are windows too, and anything drawn in the
 * shell would be under them. It takes neither focus nor touches, so the remote keeps working on what is
 * below. A popup opened while the alert is up comes on top of it.
 */
@Composable
private fun AlertWindow(activity: ComponentActivity, content: @Composable () -> Unit) {
    val parent = rememberCompositionContext()
    // A new window starts from the screen's own density; the app's carries the user's zoom.
    val density by rememberUpdatedState(LocalDensity.current)
    val current by rememberUpdatedState(content)
    DisposableEffect(activity) {
        val view = ComposeView(activity).apply {
            id = View.generateViewId()
            setViewTreeLifecycleOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            setParentCompositionContext(parent)
            setContent { CompositionLocalProvider(LocalDensity provides density) { current() } }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.RIGHT
            title = "DoorbellAlert"
        }
        // An activity on its way out refuses new windows; there is then nobody to alert.
        runCatching { activity.windowManager.addView(view, params) }
        onDispose {
            view.disposeComposition()
            runCatching { activity.windowManager.removeViewImmediate(view) }
        }
    }
}

/**
 * Fills the top right square of a screen cut four across and three down, gap to the edges included. The
 * square is measured on the screen itself, so the app's zoom changes the text in it but not its size.
 */
@Composable
private fun DoorbellCard(alert: DoorbellAlert, monitor: DoorbellMonitor, screen: DisplayMetrics) {
    val shape = RoundedCornerShape(20.mpx)
    val gap = 24.mpx
    val width = with(LocalDensity.current) { (screen.widthPixels / SQUARES_ACROSS).toDp() } - gap
    val height = with(LocalDensity.current) { (screen.heightPixels / SQUARES_DOWN).toDp() } - gap
    Box(
        Modifier
            .padding(top = gap, end = gap)
            .width(width)
            .clip(shape)
            .background(LocalStagePalette.current.page)
            .border(2.mpx, stageAccent.accent, shape),
    ) {
        if (alert.picture == DoorbellPicture.NONE) {
            Caption(StageColors.Text)
        } else {
            // One size from the first moment, whatever shape the picture turns out to be: it is shown whole,
            // with black where it does not reach, and the words lie over its top.
            Box(Modifier.fillMaxWidth().height(height).background(Color.Black)) {
                DoorbellPictureView(alert.id, monitor)
                if (alert.picture == DoorbellPicture.WAITING) Connecting()
                Caption(Color.White, Modifier.background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent))))
            }
        }
    }
}

@Composable
private fun Caption(color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 20.mpx, vertical = 18.mpx),
        horizontalArrangement = Arrangement.spacedBy(14.mpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OwnTVIcon(OwnTVIcon.BELL, stageAccent.accent, Modifier.size(32.mpx))
        Text(
            stringResource(R.string.fork_doorbell_alert),
            style = stageText(24, 700), color = color,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Covers the picture's place, web view and all, until the first real frame: a camera that slowly pulses, and the words. */
@Composable
private fun Connecting() {
    val pulse = rememberInfiniteTransition()
    val alpha by pulse.animateFloat(1f, 0.3f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
    Column(
        Modifier.fillMaxSize().background(Color.Black),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.mpx, Alignment.CenterVertically),
    ) {
        OwnTVIcon(OwnTVIcon.VIDEO, stageAccent.accent, Modifier.size(56.mpx).graphicsLayer { this.alpha = alpha })
        Text(
            stringResource(R.string.fork_doorbell_connecting),
            style = stageText(22, 600), color = Color.White,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DoorbellPictureView(id: Long, monitor: DoorbellMonitor) {
    val activity = androidx.compose.ui.platform.LocalContext.current
    val camera = remember(id) {
        monitor.socket?.let { socket ->
            runCatching {
                DoorbellCamera(
                    activity, socket, monitor.cameraId,
                    onPlaying = { monitor.onPicturePlaying(id) },
                    onFailed = { why -> monitor.onPictureFailed(id, why) },
                )
            }.getOrNull()
        }
    }
    if (camera == null) {
        LaunchedEffect(id) { monitor.onPictureFailed(id, "no web view or connection") }
        return
    }
    AndroidView(factory = { camera.view }, modifier = Modifier.fillMaxSize(), onRelease = { camera.release() })
}

private const val SQUARES_ACROSS = 4
private const val SQUARES_DOWN = 3
