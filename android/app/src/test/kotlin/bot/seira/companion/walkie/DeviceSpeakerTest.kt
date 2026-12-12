package bot.seira.companion.walkie

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import android.app.Application
import bot.seira.companion.audio.PreviewAudioFocus
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceSpeakerTest {
    private class Focus(override val heldByLiveCall: Boolean = false) : PreviewAudioFocus {
        var lost: (() -> Unit)? = null
        var abandons = 0
        override fun request(onInterrupted: () -> Unit): Boolean {
            lost = onInterrupted
            return true
        }
        override fun abandon() {
            abandons += 1
        }
    }

    private fun speaker(focus: Focus) =
        DeviceSpeaker(ApplicationProvider.getApplicationContext<Application>(), focus) { Locale.forLanguageTag("id-ID") }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `it waits for the engine, reads, and gives the audio back`() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.forLanguageTag("id-ID"))
        val focus = Focus()
        val ends = mutableListOf<Boolean>()
        speaker(focus).speak("Halo.") { ends += it }
        val engine = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertTrue(engine.spokenTextList.isEmpty())
        engine.onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        idle()
        assertEquals(listOf("Halo."), engine.spokenTextList)
        assertEquals(Locale.forLanguageTag("id-ID"), engine.currentLanguage)
        assertEquals(listOf(true), ends)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `a phone without an engine says so`() {
        val ends = mutableListOf<Boolean>()
        speaker(Focus()).speak("Halo.") { ends += it }
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(android.speech.tts.TextToSpeech.ERROR)
        idle()
        assertEquals(listOf(false), ends)
    }

    @Test
    fun `a live call and a lost focus keep the phone quiet`() {
        val ends = mutableListOf<Boolean>()
        speaker(Focus(heldByLiveCall = true)).speak("Halo.") { ends += it }
        assertEquals(listOf(false), ends)

        val focus = Focus()
        speaker(focus).speak("Halo.") { ends += it }
        focus.lost!!()
        idle()
        assertEquals(listOf(false, true), ends)
        assertEquals(1, focus.abandons)
    }
}
