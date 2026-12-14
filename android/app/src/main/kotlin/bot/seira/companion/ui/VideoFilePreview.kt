package bot.seira.companion.ui

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import bot.seira.companion.R
import java.io.File

@Composable
internal fun VideoFilePreview(file: File, expanded: Boolean, onToggle: () -> Unit, onFailure: () -> Unit) {
    var position by remember(file) { mutableStateOf<Int?>(null) }
    var session by remember(file) { mutableStateOf<VideoPreviewSession?>(null) }
    LifecycleResumeEffect(file) {
        val current = VideoPreviewSession(file, position, onFailure)
        session = current
        onPauseOrDispose {
            position = current.release()
            session = null
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        session?.let { current ->
            key(current) {
                AndroidView(factory = { context -> VideoView(context).also(current::attach) })
            }
        }
        TextButton(
            onClick = onToggle,
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.65f)),
        ) {
            Text(
                stringResource(if (expanded) R.string.mobile_collapse_9cf188d3 else R.string.mobile_expand_9869e506),
                color = Color.White,
            )
        }
    }
}

internal class VideoPreviewSession(
    private val file: File,
    private val resumeAt: Int?,
    private val onFailure: () -> Unit,
) {
    private var player: VideoView? = null
    private var controls: MediaController? = null

    fun attach(view: VideoView) {
        player = view
        val controller = MediaController(view.context)
        controls = controller
        view.setMediaController(controller)
        view.setOnErrorListener { _, _, _ ->
            if (player === view) onFailure()
            true
        }
        view.setOnPreparedListener { media ->
            if (player !== view) return@setOnPreparedListener
            if (media.videoWidth <= 0 || media.videoHeight <= 0) {
                onFailure()
                return@setOnPreparedListener
            }
            if (resumeAt == null) view.start() else view.seekTo(resumeAt)
            view.post {
                if (player === view && view.isAttachedToWindow) {
                    if (resumeAt == null) controller.show() else controller.show(0)
                }
            }
        }
        // Only the authenticated download can supply the local file. Never pass a message URL to the player.
        view.setVideoURI(Uri.fromFile(file))
    }

    fun release(): Int {
        val view = player ?: return resumeAt ?: 0
        player = null
        controls?.hide()
        controls = null
        view.setOnPreparedListener(null)
        view.setOnErrorListener(null)
        val position = view.currentPosition
        view.stopPlayback()
        return position
    }
}
