package tv.own.owntv.features.doorbell

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.Color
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
        AlertWindow(activity) { DoorbellCard(shown, monitor) }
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

@Composable
private fun DoorbellCard(alert: DoorbellAlert, monitor: DoorbellMonitor) {
    val shape = RoundedCornerShape(24.mpx)
    Column(
        Modifier
            .padding(top = 40.mpx, end = 40.mpx)
            .width(CARD_WIDTH.mpx)
            .clip(shape)
            .background(LocalStagePalette.current.page)
            .border(2.mpx, stageAccent.accent, shape),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 26.mpx, vertical = 22.mpx),
            horizontalArrangement = Arrangement.spacedBy(18.mpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OwnTVIcon(OwnTVIcon.BELL, stageAccent.accent, Modifier.size(38.mpx))
            Text(
                stringResource(R.string.fork_doorbell_alert),
                style = stageText(26, 700), color = StageColors.Text,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (alert.picture != DoorbellPicture.NONE) {
            // The picture's own shape, kept within what fits beside a programme.
            val height = CARD_WIDTH / alert.aspect.coerceIn(0.9f, 2f)
            Box(Modifier.fillMaxWidth().height(height.mpx).background(Color.Black), contentAlignment = Alignment.Center) {
                DoorbellPictureView(alert.id, monitor)
                if (alert.picture == DoorbellPicture.WAITING) {
                    Text(
                        stringResource(R.string.fork_doorbell_connecting),
                        style = stageText(19, 600), color = Color.White.copy(alpha = 0.75f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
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
                    onPlaying = { aspect -> monitor.onPicturePlaying(id, aspect) },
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

/** In design pixels, of the screen's 1920: about a third. */
private const val CARD_WIDTH = 600
