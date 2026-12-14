package bot.seira.companion.walkie

import androidx.annotation.StringRes
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Session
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class WalkiePhase { IDLE, LISTENING, TRANSCRIBING, REVIEW, SENDING, WAITING, SPEAKING }

/** One line that needs attention: a string of this app with an optional bot name, or an error from the session. */
internal data class WalkieNote(@param:StringRes val id: Int? = null, val name: String? = null, val error: String? = null)

/** The conversation that the words are for. It is fixed when the person starts to talk, and only the person changes it. */
internal data class WalkieTarget(
    val connectionId: String,
    val botId: String,
    val threadId: String,
    val name: String,
    /** Null while the phone knows this conversation only from the last run. */
    val runtime: Session.RuntimeBinding? = null,
) {
    /** The bot in exactly this conversation, or null when the words cannot go there now. */
    fun on(runtime: Session.RuntimeBinding?, fleet: CompanionState): Bot? =
        if (!isOn(runtime)) null else fleet.bot(botId)?.takeIf { it.hidden != true }?.forTask(threadId)

    fun isOn(runtime: Session.RuntimeBinding?): Boolean =
        runtime?.connectionId == connectionId && (this.runtime == null || this.runtime == runtime)

    companion object {
        fun of(runtime: Session.RuntimeBinding?, bot: Bot?): WalkieTarget? {
            val connectionId = runtime?.connectionId ?: return null
            return bot?.let { WalkieTarget(connectionId, it.id, it.threadId, it.name, runtime) }
        }
    }
}

/** What became of a Send: an [error], a computer that is [gone], or the message when the computer names it. */
internal data class WalkieDelivery(val error: String? = null, val sent: Walkie.Sent? = null, val gone: Boolean = false)

internal data class WalkieState(
    val phase: WalkiePhase = WalkiePhase.IDLE,
    val target: WalkieTarget? = null,
    /** The conversation whose answer is still due. */
    val waitingFor: WalkieTarget? = null,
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
 * The spoken words stay in memory and reach a bot only through [send]. A speech service hears the voice over the network
 * only when [network] allows it.
 */
internal class WalkieController(
    private val scope: CoroutineScope,
    private val dictation: SpeechDictation,
    private val speaker: WalkieSpeaker,
    private val copy: () -> Walkie.Copy,
    private val fleet: () -> CompanionState,
    private val runtime: () -> Session.RuntimeBinding?,
    /** Sends the words to the thread of the bot, and only to the computer of the binding. */
    private val deliver: suspend (String, Bot, Session.RuntimeBinding) -> WalkieDelivery,
    private val interrupt: suspend (Bot, Session.RuntimeBinding) -> Unit,
    private val speaks: () -> Boolean,
    private val network: () -> Boolean,
) {
    private data class Pending(val target: WalkieTarget, val sent: Walkie.Sent)

    private val _state = MutableStateFlow(WalkieState())
    val state: StateFlow<WalkieState> = _state.asStateFlow()
    private val phase get() = _state.value.phase

    private var pending: Pending? = null
    private var patience: Job? = null
    private var hearing: Job? = null
    private var inFront = true

    /** Listen without a held button: the first pause after words ends it, or [pressEnded]. */
    fun listen(target: WalkieTarget?) = begin(target, untilPause = true)

    fun pressBegan(target: WalkieTarget?) = begin(target, untilPause = false)

    private fun begin(target: WalkieTarget?, untilPause: Boolean) {
        if (phase !in TALKABLE) return
        speaker.stop()
        _state.update { it.copy(phase = WalkiePhase.LISTENING, target = target, heard = "", note = null) }
        hearing?.cancel()
        dictation.hold(untilPause, network = network())
        hearing = scope.launch {
            if (untilPause) {
                launch {
                    awaitSilence()
                    pressEnded()
                }
            }
            launch {
                dictation.error.filterNotNull().first()
                pressEnded()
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
                rest(
                    when (error) {
                        null -> WalkieNote(R.string.walkie_not_heard)
                        SpeechDictation.NETWORK_NEEDED_MESSAGE -> WalkieNote(R.string.walkie_network_ask)
                        else -> WalkieNote(error = error)
                    },
                )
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

    /** The person picks who gets the words that are not sent yet. */
    fun choose(target: WalkieTarget?) {
        if (target != null && phase in ADDRESSED) _state.update { it.copy(target = target, note = null) }
    }

    fun clearNote() {
        _state.update { it.copy(note = null) }
    }

    fun discard() {
        if (phase == WalkiePhase.REVIEW) rest(null)
    }

    fun send() {
        if (phase != WalkiePhase.REVIEW) return
        val words = _state.value.draft.trim()
        if (words.isEmpty()) return discard()
        val runtime = runtime()
        val target = _state.value.target?.let { if (it.isOn(runtime)) it.copy(runtime = runtime) else it }
        val bot = target?.on(runtime, fleet())
        if (target == null || bot == null || runtime == null) {
            val note = if (target == null) WalkieNote(R.string.walkie_pick_first) else WalkieNote(R.string.walkie_target_gone, target.name)
            _state.update { it.copy(note = note) }
            return
        }
        _state.update { it.copy(phase = WalkiePhase.SENDING, target = target, heard = words, note = null) }
        scope.launch {
            // The person can leave the screen while the words are on their way.
            val delivery = withContext(NonCancellable) { deliver(words, bot, runtime) }
            if (phase != WalkiePhase.SENDING) return@launch
            if (delivery.gone || delivery.error != null) {
                val note = if (delivery.gone) WalkieNote(R.string.walkie_target_gone, target.name) else WalkieNote(error = delivery.error)
                _state.update { it.copy(phase = WalkiePhase.REVIEW, note = note) }
                return@launch
            }
            forgetPending()
            _state.update { it.copy(draft = "", reply = "", replyFrom = "") }
            // Without a message that starts its own turn, an answer of another turn looks the same.
            if (delivery.sent == null) return@launch rest(WalkieNote(R.string.walkie_still_working, target.name))
            pending = Pending(target, delivery.sent)
            _state.update { it.copy(phase = WalkiePhase.WAITING, waitingFor = target) }
            patience = launch {
                delay(PATIENCE_MS)
                giveUp()
            }
            observe(fleet())
        }
    }

    /** Call this for every new [fleet]: it reads the answer when the turn ends. */
    fun observe(fleet: CompanionState) {
        val waiting = pending ?: return
        if (!waiting.target.isOn(runtime())) return giveUp()
        if (phase != WalkiePhase.WAITING) return
        val threadId = waiting.target.threadId
        if (Walkie.joinedRunningTurn(fleet.transcript(threadId), waiting.sent)) return giveUp()
        val busy = fleet.botForThread(threadId)?.busy == true
        val answer = Walkie.settledReply(fleet.transcript(threadId), waiting.sent, busy, copy()) ?: return
        forgetPending()
        _state.update { it.copy(phase = WalkiePhase.IDLE, reply = answer, replyFrom = waiting.target.name, note = null) }
        if (inFront && speaks()) replay()
    }

    private fun giveUp() {
        val late = pending ?: return
        forgetPending()
        if (phase == WalkiePhase.WAITING) rest(WalkieNote(R.string.walkie_still_working, late.target.name))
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
    fun stop(target: Bot?, runtime: Session.RuntimeBinding?) {
        if (phase == WalkiePhase.SPEAKING) return silence()
        if (target == null || runtime == null || !isBusy(target) || phase !in TALKABLE) return
        scope.launch {
            interrupt(target, runtime)
            if (pending?.target?.threadId == target.threadId) forgetPending()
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
        _state.update { it.copy(waitingFor = null) }
    }

    companion object {
        private const val FINAL_WORDS_MS = 1_200L
        private const val PATIENCE_MS = 10 * 60 * 1_000L
        /** The words of these phases belong to [WalkieState.target]. */
        val ADDRESSED = setOf(WalkiePhase.LISTENING, WalkiePhase.TRANSCRIBING, WalkiePhase.REVIEW)
        private val TALKABLE = setOf(WalkiePhase.IDLE, WalkiePhase.WAITING, WalkiePhase.SPEAKING)

        fun isBusy(bot: Bot): Boolean = bot.forTask(bot.threadId)?.busy == true
    }
}
