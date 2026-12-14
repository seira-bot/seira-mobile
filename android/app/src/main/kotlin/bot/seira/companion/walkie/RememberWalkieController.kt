package bot.seira.companion.walkie

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import bot.seira.companion.R
import bot.seira.companion.audio.AudioFocusGate
import bot.seira.companion.audio.LiveCallSnapshot
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Dictation
import bot.seira.companion.core.Session
import bot.seira.companion.core.Walkie
import bot.seira.companion.dictation.SpeechDictation
import bot.seira.companion.storage.ChatPreferences
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun walkieCopy() = Walkie.Copy(
    secret = stringResource(R.string.walkie_spoken_secret),
    code = stringResource(R.string.walkie_spoken_code),
    link = stringResource(R.string.walkie_spoken_link),
    rest = stringResource(R.string.walkie_spoken_rest),
)

/** Sends [words] only while [runtime], the computer that the person confirmed, is the one that the phone serves. */
internal suspend fun Session.deliver(words: String, bot: Bot, runtime: Session.RuntimeBinding): WalkieDelivery {
    val receipt = sendForReceipt(words, emptyList(), Chat.BotChat(bot), expected = runtime)
    if (receipt != null) return WalkieDelivery(sent = Walkie.sent(receipt))
    if (!isCurrent(runtime)) return WalkieDelivery(gone = true)
    val error = actionError
    // The screen shows the error itself.
    actionError = null
    return WalkieDelivery(error = error.orEmpty())
}

/**
 * The controller for the life of this screen. It follows the fleet, and it is silent while the screen is not visible or
 * a Live call holds the microphone.
 */
@Composable
internal fun rememberWalkieController(
    session: Session,
    dictation: SpeechDictation,
    calls: StateFlow<LiveCallSnapshot>,
    preferences: ChatPreferences,
    copy: Walkie.Copy,
    /** Null reads with the text-to-speech engine of the phone. */
    speaker: WalkieSpeaker?,
): WalkieController {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val currentCopy by rememberUpdatedState(copy)
    val controller = remember {
        WalkieController(
            scope = scope,
            dictation = dictation,
            speaker = speaker ?: DeviceSpeaker(
                context = context,
                focus = AudioFocusGate(context.applicationContext) { calls.value.holdsMedia },
                language = { preferences.voiceLanguage.value?.let(Dictation::localeFromTag) },
            ),
            copy = { currentCopy },
            fleet = { session.state.value },
            runtime = session::runtimeBinding,
            deliver = session::deliver,
            interrupt = session::interrupt,
            speaks = { preferences.walkieVoice.value },
            network = { preferences.networkSpeech.value },
        )
    }
    val fleet by session.state.collectAsState()
    val inCall = calls.collectAsState().value.holdsMedia
    LaunchedEffect(fleet) { controller.observe(fleet) }
    LaunchedEffect(inCall) {
        if (inCall) {
            controller.suspend()
        } else if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            controller.resume()
        }
    }
    DisposableEffect(owner) {
        dictation.bind(owner)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!calls.value.holdsMedia) controller.resume()
                Lifecycle.Event.ON_STOP -> controller.suspend()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.close()
            dictation.unbind(owner)
        }
    }
    return controller
}
