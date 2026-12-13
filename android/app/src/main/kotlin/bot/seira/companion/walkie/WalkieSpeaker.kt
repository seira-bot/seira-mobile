package bot.seira.companion.walkie

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import bot.seira.companion.audio.PreviewAudioFocus
import java.util.Locale

internal interface WalkieSpeaker {
    /** Read [text] aloud in place of what it reads now. [onEnd] gets false when the phone could not read it. */
    fun speak(text: String, onEnd: (Boolean) -> Unit)

    /** Silence, without [speak]'s callback. */
    fun stop()
    fun release()
}

/** The offline voices of the text-to-speech engine that the person chose in Android Settings. Main thread only. */
internal class DeviceSpeaker(
    context: Context,
    private val focus: PreviewAudioFocus,
    private val language: () -> Locale?,
) : WalkieSpeaker {
    private class Reading(val id: String, val text: String, val onEnd: (Boolean) -> Unit)

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var reading: Reading? = null
    private var count = 0

    override fun speak(text: String, onEnd: (Boolean) -> Unit) {
        stop()
        val next = Reading("walkie-${count++}", text, onEnd)
        if (focus.heldByLiveCall || !focus.request { main.post { if (reading === next) interrupted() } }) {
            onEnd(false)
            return
        }
        reading = next
        when {
            engine == null -> connect()
            ready -> start(next)
        }
    }

    private fun connect() {
        var created: TextToSpeech? = null
        created = TextToSpeech(app) { status ->
            // The engine can answer before its constructor returns.
            main.post {
                if (engine !== created) return@post
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    reading?.let(::start)
                } else {
                    shutdownEngine()
                    end(reading?.id, ok = false)
                }
            }
        }
        created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                main.post { end(utteranceId, ok = true) }
            }

            @Deprecated("The platform calls the other overload from API 21.")
            override fun onError(utteranceId: String?) {
                main.post { end(utteranceId, ok = false) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                main.post { end(utteranceId, ok = false) }
            }
        })
        engine = created
    }

    private fun start(next: Reading) {
        val tts = engine ?: return
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        val voice = offlineVoice(tts)
        if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) return end(next.id, ok = false)
        if (tts.speak(next.text, TextToSpeech.QUEUE_FLUSH, null, next.id) != TextToSpeech.SUCCESS) end(next.id, ok = false)
    }

    /** A voice that works without the network. An engine that does not say how its voices work gets no text. */
    private fun offlineVoice(tts: TextToSpeech): Voice? {
        val current = runCatching { tts.voice }.getOrNull()
        val wanted = language() ?: current?.locale ?: Locale.getDefault()
        val voices = runCatching { tts.voices }.getOrNull().orEmpty().filter {
            !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() &&
                sameLanguage(it.locale, wanted)
        }
        return voices.firstOrNull { it.name == current?.name }
            ?: voices.maxWithOrNull(compareBy({ it.locale.country == wanted.country }, { it.quality }))
    }

    /** Some engines name a language with three letters. */
    private fun sameLanguage(a: Locale, b: Locale): Boolean =
        a.language == b.language || runCatching { a.isO3Language == b.isO3Language }.getOrDefault(false)

    private fun interrupted() {
        val id = reading?.id
        engine?.stop()
        end(id, ok = true)
    }

    private fun end(id: String?, ok: Boolean) {
        val done = reading?.takeIf { it.id == id } ?: return
        reading = null
        focus.abandon()
        done.onEnd(ok)
    }

    override fun stop() {
        if (reading == null) return
        reading = null
        engine?.stop()
        focus.abandon()
    }

    private fun shutdownEngine() {
        ready = false
        engine?.shutdown()
        engine = null
    }

    override fun release() {
        stop()
        shutdownEngine()
    }
}
