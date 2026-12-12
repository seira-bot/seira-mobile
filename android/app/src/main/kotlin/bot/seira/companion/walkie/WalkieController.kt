package bot.seira.companion.walkie

import androidx.annotation.StringRes
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Walkie
import bot.seira.companion.core.forTask
import bot.seira.companion.dictation.SpeechDictation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class WalkiePhase { IDLE, LISTENING, TRANSCRIBING, REVIEW, SENDING, WAITING, SPEAKING }

/** One line that needs attention: a string of this app with an optional bot name, or an error from the session. */
internal data class WalkieNote(@param:StringRes val id: Int? = null, val name: String? = null, val error: String? = null)

internal data class WalkieState(
    val phase: WalkiePhase = WalkiePhase.IDLE,
    val heard: String = "",
    val draft: String = "",
    val reply: String = "",
    val replyFrom: String = "",
    val note: WalkieNote? = null,
)

/**
 * Hold to talk, check the words, send, hear the answer. Port of `WalkieController.swift`, with the recognizer and the
 * text-to-speech engine of the phone.
 *
 * The spoken words stay in memory and leave the phone only through [send].
 */
internal class WalkieController(
    private val scope: CoroutineScope,
    private val dictation: SpeechDictation,
    private val speaker: WalkieSpeaker,
    private val copy: () -> Walkie.Copy,
    private val fleet: () -> CompanionState,
    /** Sends the words to the thread of the bot. Returns the error, or null when the computer has them. */
    private val deliver: suspend (String, Bot) -> String?,
    private val interrupt: suspend (Bot) -> Unit,
    private val speaks: () -> Boolean,
) {
    private data class Pending(val threadId: String, val name: String, val baseline: Set<String>)

    private val _state = MutableStateFlow(WalkieState())
    val state: StateFlow<WalkieState> = _state.asStateFlow()
    private val phase get() = _state.value.phase

    private var pending: Pending? = null
    private var patience: Job? = null
    private var hearing: Job? = null
    private var inFront = true

    /** Listen without a held button: the first pause after words ends it, or [pressEnded]. */
    fun listen() = begin(untilPause = true)

    fun pressBegan() = begin(untilPause = false)

    private fun begin(untilPause: Boolean) {
        if (phase !in TALKABLE) return
        speaker.stop()
        _state.update { it.copy(phase = WalkiePhase.LISTENING, heard = "", note = null) }
        hearing?.cancel()
        dictation.hold(untilPause)
        hearing = scope.launch {
            if (untilPause) {
                launch {
                    awaitSilence()
                    pressEnded()
                }
            }
            dictation.transcript.collect { words ->
                if (phase == WalkiePhase.LISTENING || phase == WalkiePhase.TRANSCRIBING) _state.update { it.copy(heard = words) }
            }
        }
    }

    fun pressEnded() {
        if (phase != WalkiePhase.LISTENING) return
        _state.update { it.copy(phase = WalkiePhase.TRANSCRIBING) }
        dictation.release()
        scope.launch {
            withTimeoutOrNull(FINAL_WORDS_MS) { awaitSilence() }
            dictation.stop()
            hearing?.cancel()
            if (phase != WalkiePhase.TRANSCRIBING) return@launch
            val words = dictation.transcript.value.trim()
            if (words.isEmpty()) {
                val error = dictation.error.value
                rest(if (error != null) WalkieNote(error = error) else WalkieNote(R.string.walkie_not_heard))
            } else {
                _state.update { it.copy(phase = WalkiePhase.REVIEW, heard = words, draft = words) }
            }
        }
    }

    private suspend fun awaitSilence() {
        combine(dictation.isListening, dictation.isStarting) { listening, starting -> listening || starting }.first { !it }
    }

    fun edit(draft: String) {
        if (phase == WalkiePhase.REVIEW) _state.update { it.copy(draft = draft) }
    }

    fun discard() {
        if (phase == WalkiePhase.REVIEW) rest(null)
    }

    fun send(target: Bot?) {
        if (phase != WalkiePhase.REVIEW) return
        val words = _state.value.draft.trim()
        if (words.isEmpty()) return discard()
        if (target == null) {
            _state.update { it.copy(note = WalkieNote(R.string.walkie_pick_first)) }
            return
        }
        _state.update { it.copy(phase = WalkiePhase.SENDING, heard = words, note = null) }
        scope.launch {
            val baseline = fleet().transcript(target.threadId).mapTo(mutableSetOf()) { it.id }
            // The person can leave the screen while the words are on their way.
            val error = withContext(NonCancellable) { deliver(words, target) }
            if (phase != WalkiePhase.SENDING) return@launch
            if (error != null) {
                _state.update { it.copy(phase = WalkiePhase.REVIEW, note = WalkieNote(error = error)) }
                return@launch
            }
            pending = Pending(target.threadId, target.name, baseline)
            _state.update { it.copy(phase = WalkiePhase.WAITING, draft = "", reply = "", replyFrom = "") }
            patience?.cancel()
            patience = launch {
                delay(PATIENCE_MS)
                val late = pending ?: return@launch
                pending = null
                if (phase == WalkiePhase.WAITING) rest(WalkieNote(R.string.walkie_still_working, late.name))
            }
            observe(fleet())
        }
    }

    /** Call this for every new [fleet]: it reads the answer when the turn ends. */
    fun observe(fleet: CompanionState) {
        val waiting = pending ?: return
        if (phase != WalkiePhase.WAITING) return
        val busy = fleet.botForThread(waiting.threadId)?.forTask(waiting.threadId)?.busy == true
        val answer = Walkie.settledReply(fleet.transcript(waiting.threadId), waiting.baseline, busy, copy()) ?: return
        forgetPending()
        _state.update { it.copy(phase = WalkiePhase.IDLE, reply = answer, replyFrom = waiting.name, note = null) }
        if (inFront && speaks()) replay()
    }

    fun replay() {
        val text = Walkie.speakable(_state.value.reply, copy = copy())
        if (text.isEmpty() || phase !in TALKABLE) return
        _state.update { it.copy(phase = WalkiePhase.SPEAKING, note = null) }
        speaker.speak(text) { ok ->
            if (phase == WalkiePhase.SPEAKING) rest(if (ok) null else WalkieNote(R.string.walkie_cannot_speak))
        }
    }

    /** Silence the phone when it speaks. Otherwise stop the turn of [target]. */
    fun stop(target: Bot?) {
        if (phase == WalkiePhase.SPEAKING) return silence()
        if (target == null || !isBusy(target) || phase !in TALKABLE) return
        scope.launch {
            interrupt(target)
            if (pending?.threadId == target.threadId) forgetPending()
            if (phase in TALKABLE) rest(WalkieNote(R.string.walkie_stopped, target.name))
        }
    }

    fun silence() {
        speaker.stop()
        if (phase == WalkiePhase.SPEAKING) rest(null)
    }

    /** The app left the screen, or a Live call took the microphone. */
    fun suspend() {
        inFront = false
        if (phase == WalkiePhase.LISTENING || phase == WalkiePhase.TRANSCRIBING) {
            dictation.stop()
            hearing?.cancel()
            rest(null)
        }
        silence()
    }

    fun resume() {
        inFront = true
    }

    fun close() {
        suspend()
        forgetPending()
        speaker.release()
    }

    /** Back to the bottom state. An answer that is still due keeps the phone waiting. */
    private fun rest(note: WalkieNote?) {
        val phase = if (pending != null) WalkiePhase.WAITING else WalkiePhase.IDLE
        _state.update { it.copy(phase = phase, draft = "", note = note) }
        observe(fleet())
    }

    private fun forgetPending() {
        pending = null
        patience?.cancel()
        patience = null
    }

    companion object {
        private const val FINAL_WORDS_MS = 1_200L
        private const val PATIENCE_MS = 10 * 60 * 1_000L
        private val TALKABLE = setOf(WalkiePhase.IDLE, WalkiePhase.WAITING, WalkiePhase.SPEAKING)

        fun isBusy(bot: Bot): Boolean = bot.forTask(bot.threadId)?.busy == true
    }
}
