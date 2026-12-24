package bot.seira.companion.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.audio.LiveCallSnapshot
import bot.seira.companion.avatar.AvatarImageStore
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Session
import bot.seira.companion.dictation.SpeechDictation
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.storage.ChatPreferences
import bot.seira.companion.ui.BotAvatar
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.computerStatusPhrase
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.ControlCircleButton
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import bot.seira.companion.walkie.LiveCard
import bot.seira.companion.walkie.ReviewBar
import bot.seira.companion.walkie.WalkieController
import bot.seira.companion.walkie.WalkiePhase
import bot.seira.companion.walkie.WalkieSpeaker
import bot.seira.companion.walkie.WalkieTarget
import bot.seira.companion.walkie.rememberWalkieController
import bot.seira.companion.walkie.targetGone
import bot.seira.companion.walkie.walkieCopy
import kotlinx.coroutines.flow.StateFlow

/**
 * The Walkie turn in a panel at the bottom of the screen. A pause ends the listen.
 *
 * Any app can open this panel, so the microphone starts only when the person taps Talk.
 */
@Composable
internal fun AssistPanel(
    session: Session,
    dictation: SpeechDictation,
    calls: StateFlow<LiveCallSnapshot>,
    preferences: ChatPreferences,
    avatars: AvatarImageStore,
    /** The conversation with the chief of staff, while the computer is not connected yet. */
    saved: WalkieTarget?,
    onOpenChat: (Chat.BotChat) -> Unit,
    onClose: () -> Unit,
    speaker: WalkieSpeaker? = null,
) {
    val colors = Seira.colors
    val haptics = rememberHaptics()
    val copy = walkieCopy()
    val controller = rememberWalkieController(session, dictation, calls, preferences, copy, speaker)
    val state by controller.state.collectAsState()
    val fleet by session.state.collectAsState()
    val status by session.status.collectAsState()
    val computerNotVerified by session.computerNotVerified.collectAsState()
    val inCall = calls.collectAsState().value.holdsMedia
    val connection by session.connection.collectAsState()
    val epoch by session.runtimeEpoch.collectAsState()
    val runtime = remember(connection, epoch, fleet) { session.runtimeBinding() }
    val voice by preferences.walkieVoice.collectAsState()
    val chief = fleet.talkChief()
    val next = WalkieTarget.of(runtime, chief) ?: saved
    // Words that the person speaks or checks keep their bot, also when the chief of staff changes.
    val addressed = state.phase in WalkieController.ADDRESSED || state.phase == WalkiePhase.SENDING
    val target = if (addressed) state.target?.on(runtime, fleet) else chief
    val lost = addressed && target == null && fleet.bots.isNotEmpty()
    val name = if (lost) null else target?.name ?: state.target?.name?.takeIf { addressed } ?: saved?.name

    Box(Modifier.fillMaxSize()) {
        val close = stringResource(R.string.assistant_panel_close)
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = 0.32f))
                .clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = close,
                    role = Role.Button,
                    onClick = onClose,
                )
                .testTag("assist-scrim"),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(12.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                // A tap on the panel must not reach the scrim.
                .pointerInput(Unit) {}
                .background(colors.app, RoundedCornerShape(32.dp))
                .padding(12.dp)
                .testTag("assist-panel"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (target != null) BotAvatar(target, 32.dp, animated = false, store = avatars)
                Column(Modifier.weight(1f)) {
                    Text(
                        name ?: stringResource(R.string.app_name),
                        style = SeiraType.headline,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (status !is Session.Status.Live) {
                        Text(computerStatusPhrase(status, computerNotVerified), style = SeiraType.caption, color = colors.ink3, modifier = Modifier.testTag("assist-status"))
                    }
                }
                ControlCircleButton(
                    icon = if (voice) SeiraIcons.Volume2 else SeiraIcons.VolumeOff,
                    contentDescription = stringResource(if (voice) R.string.walkie_voice_on else R.string.walkie_voice_off),
                    onClick = {
                        preferences.setWalkieVoice(!voice)
                        if (voice) controller.silence()
                    },
                    modifier = Modifier.testTag("assist-voice"),
                )
                ControlCircleButton(SeiraIcons.X, close, onClick = onClose, modifier = Modifier.testTag("assist-close"))
            }
            LiveCard(
                state = state,
                targetName = name,
                blocked = when {
                    lost -> targetGone(state.target)
                    inCall -> stringResource(R.string.assistant_panel_live_call)
                    else -> null
                },
                copy = copy,
                onEdit = controller::edit,
                onAllowNetwork = {
                    preferences.setNetworkSpeech(true)
                    controller.clearNote()
                },
                modifier = Modifier.weight(1f, fill = false),
                hint = R.string.assistant_panel_hint,
                notHeard = R.string.assistant_panel_not_heard,
            )
            if (state.phase == WalkiePhase.REVIEW || state.phase == WalkiePhase.SENDING) {
                val other = if (lost && state.phase == WalkiePhase.REVIEW) WalkieTarget.of(runtime, chief) else null
                ReviewBar(state, name, canSend = target != null, onDiscard = controller::discard, other = other, onChoose = controller::choose) {
                    haptics.play(HapticCue.SEND)
                    controller.send()
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 72.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ControlCircleButton(
                        icon = SeiraIcons.MessageCircle,
                        contentDescription = stringResource(R.string.walkie_open_chat),
                        onClick = { target?.let { onOpenChat(Chat.BotChat(it)) } },
                        size = 56.dp,
                        enabled = target != null,
                        modifier = Modifier.testTag("assist-open"),
                    )
                    TapToTalk(
                        listening = state.phase == WalkiePhase.LISTENING,
                        enabled = !inCall && state.phase != WalkiePhase.TRANSCRIBING,
                        modifier = Modifier.weight(1f),
                    ) {
                        haptics.play(HapticCue.SELECT)
                        if (state.phase == WalkiePhase.LISTENING) controller.pressEnded() else controller.listen(next)
                    }
                }
            }
        }
    }
}

@Composable
private fun TapToTalk(listening: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Seira.colors
    val ink = if (listening) colors.onAccent else colors.onPrimary
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(if (listening) colors.danger else colors.primary)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp)
            .testTag("assist-talk"),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (listening) SeiraIcons.AudioLines else SeiraIcons.Mic, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Text(
            stringResource(if (listening) R.string.assistant_panel_done else R.string.assistant_panel_talk),
            style = SeiraType.headline,
            color = ink,
        )
    }
}
