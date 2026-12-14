package bot.seira.companion.ui

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.allViews
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowVideoView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFilePreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val file = File("cache/clip #1.mp4").absoluteFile

    @Test
    fun localPlaybackStopsOnPauseAndDisposal() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val visible = mutableStateOf(true)
        val expanded = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (visible.value) {
                    VideoFilePreview(file, expanded.value, { expanded.value = !expanded.value }, { error("Unexpected failure") })
                }
            }
        }
        val first = currentVideo()
        val firstState = Shadow.extract<ShadowVideoView>(first)
        assertEquals(Uri.fromFile(file).toString(), firstState.videoURIString)
        compose.runOnIdle { first.start() }
        compose.onNodeWithText("Expand").performClick()
        compose.onNodeWithText("Collapse").assertExists()
        assertSame(first, currentVideo())
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.waitForIdle()
        assertEquals(ShadowVideoView.STOP, firstState.currentVideoState)
        assertNull(firstState.onPreparedListener)
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val next = currentVideo()
        compose.runOnIdle {
            next.start()
            visible.value = false
        }
        compose.waitForIdle()
        assertEquals(ShadowVideoView.STOP, Shadow.extract<ShadowVideoView>(next).currentVideoState)
    }

    @Test
    fun aDecoderErrorIsHandledAndAReleasedPlayerCannotReportItAgain() {
        compose.runOnIdle {
            val view = VideoView(compose.activity)
            var failures = 0
            val session = VideoPreviewSession(file, null) { failures++ }
            session.attach(view)
            val state = Shadow.extract<ShadowVideoView>(view)
            val listener = requireNotNull(state.onErrorListener)
            val media = MediaPlayer()
            try {
                assertTrue(listener.onError(media, MediaPlayer.MEDIA_ERROR_UNKNOWN, 0))
                assertEquals(1, failures)
                view.seekTo(3200)
                assertEquals(3200, session.release())
                assertTrue(listener.onError(media, MediaPlayer.MEDIA_ERROR_UNKNOWN, 0))
                assertEquals(1, failures)
                assertNull(state.onErrorListener)
            } finally {
                media.release()
            }
        }
    }

    @Test
    fun emptyVideoKeepsTheGenericPreviewAndFileActions() {
        val actions = mutableListOf<String>()
        compose.setContent {
            FilePreviewSheet(
                item = FilePreviewItem(file, file.name, "video/mp4", byteArrayOf()),
                onDismiss = { actions += "Done" },
                onShare = { actions += "Share"; null },
                onOpen = { actions += "Open"; null },
            )
        }
        compose.onNodeWithText("Use Open to view this file in a compatible app.").assertExists()
        compose.onNodeWithText("Open").performClick()
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf("Open", "Share", "Done"), actions)
    }

    private fun currentVideo(): VideoView = compose.runOnIdle {
        compose.activity.window.decorView.allViews.filterIsInstance<VideoView>().single()
    }
}
