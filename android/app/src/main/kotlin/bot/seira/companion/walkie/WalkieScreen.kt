package bot.seira.companion.walkie

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import bot.seira.companion.R
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Walkie
import bot.seira.companion.ui.CharacterMood
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.UpdateKind
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.localizedMobileCopy
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.ControlCircleButton
import bot.seira.companion.ui.theme.IdentityAvatar
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType

/** The bots, one button to talk to them, and their answers read aloud. */
@Composable
internal fun WalkieScreen(
    onBack: () -> Unit,
    onOpenChat: (Chat) -> Unit,
    /** Null reads with the text-to-speech engine of the phone. */
    speaker: WalkieSpeaker? = null,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val owner = LocalLifecycleOwner.current
    val haptics = rememberHaptics()
    val copy = walkieCopy()
    val controller = rememberWalkieController(
        session, environment.dictation, environment.liveCalls.state, environment.chatPreferences, copy, speaker,
    )

    val fleet by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val epoch by session.runtimeEpoch.collectAsState()
    val runtime = remember(connection, epoch, fleet) { session.runtimeBinding() }
    val state by controller.state.collectAsState()
    val detail by environment.chatPreferences.activityDetail.collectAsState()
    val voice by environment.chatPreferences.walkieVoice.collectAsState()
    val liveCall by environment.liveCalls.state.collectAsState()
    val inCall = liveCall.holdsMedia
    val roster = remember(fleet, detail) { fleet.walkieRoster(detail) }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    var micDenied by remember { mutableStateOf(false) }
    // Words that the person speaks or checks keep their bot, also when the list changes.
    val addressed = state.phase in WalkieController.ADDRESSED || state.phase == WalkiePhase.SENDING
    val picked = roster.firstOrNull { it.bot.id == targetId }?.bot
    val target = if (addressed) state.target?.on(runtime, fleet) else picked

    LaunchedEffect(roster, picked == null, addressed) {
        if (picked == null && !addressed) targetId = roster.firstOrNull()?.bot?.id
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && environment.permissions.recordAudioGranted()) micDenied = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { if (!inCall) environment.mic.ensure { granted -> micDenied = !granted } }

    val colors = Seira.colors
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val bots: @Composable (Modifier) -> Unit = { modifier ->
        BotList(roster, target?.id, enabled = state.phase != WalkiePhase.SENDING, modifier) { id ->
            haptics.play(HapticCue.SELECT)
            targetId = id
            controller.choose(WalkieTarget.of(runtime, fleet.bot(id)))
        }
    }
    val panel: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LiveCard(
                state = state,
                targetName = target?.name,
                blocked = when {
                    addressed && target == null -> targetGone(state.target)
                    inCall -> stringResource(R.string.walkie_live_call)
                    micDenied -> stringResource(R.string.walkie_mic_needed)
                    else -> null
                },
                copy = copy,
                onEdit = controller::edit,
                onAllowNetwork = {
                    environment.chatPreferences.setNetworkSpeech(true)
                    controller.clearNote()
                },
                modifier = if (wide) Modifier.weight(1f) else Modifier,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key(SeiraIcons.Play, R.string.walkie_replay, state.reply.isNotEmpty() && !inCall && state.phase in RESTING, Modifier.weight(1f), controller::replay)
                // The card names the bot that has the message, so Stop stops that one and not the selected one.
                val running = if (state.phase == WalkiePhase.WAITING) state.waitingFor?.on(runtime, fleet) else target
                Key(
                    SeiraIcons.X,
                    R.string.walkie_stop,
                    state.phase == WalkiePhase.SPEAKING || (state.phase in RESTING && running != null && WalkieController.isBusy(running)),
                    Modifier.weight(1f),
                ) { controller.stop(running, runtime) }
                Key(SeiraIcons.Volume2, if (voice) R.string.walkie_voice_on else R.string.walkie_voice_off, true, Modifier.weight(1f), dim = !voice) {
                    environment.chatPreferences.setWalkieVoice(!voice)
                    if (voice) controller.silence()
                }
                Key(SeiraIcons.MessageCircle, R.string.walkie_open_chat, target != null, Modifier.weight(1f)) {
                    target?.let { onOpenChat(Chat.BotChat(it)) }
                }
            }
            if (state.phase == WalkiePhase.REVIEW || state.phase == WalkiePhase.SENDING) {
                ReviewBar(state, target?.name, canSend = target != null, onDiscard = controller::discard) {
                    haptics.play(HapticCue.SEND)
                    controller.send()
                }
            } else {
                TalkBar(
                    listening = state.phase == WalkiePhase.LISTENING,
                    enabled = (target != null || state.phase == WalkiePhase.LISTENING) && !inCall && state.phase != WalkiePhase.TRANSCRIBING,
                    label = when {
                        state.phase == WalkiePhase.LISTENING -> stringResource(R.string.walkie_let_go)
                        state.phase == WalkiePhase.TRANSCRIBING -> stringResource(R.string.walkie_transcribing)
                        target != null -> stringResource(R.string.walkie_hold_to_talk, target.name)
                        else -> stringResource(R.string.walkie_no_target)
                    },
                    onPress = {
                        haptics.play(HapticCue.SELECT)
                        controller.pressBegan(WalkieTarget.of(runtime, target))
                    },
                    onRelease = controller::pressEnded,
                )
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(colors.app).navigationBarsPadding().imePadding().testTag("walkie-screen"),
    ) {
        PageTopBar(title = stringResource(R.string.walkie_title), onBack = onBack)
        if (wide) {
            Row(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                bots(Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            bots(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
            panel(Modifier.fillMaxWidth().padding(16.dp))
        }
    }
}

/** Why the words cannot go out: their bot is not there, or they have none yet. */
@Composable
internal fun targetGone(target: WalkieTarget?): String =
    target?.let { stringResource(R.string.walkie_target_gone, it.name) } ?: stringResource(R.string.walkie_pick_first)

private val RESTING = setOf(WalkiePhase.IDLE, WalkiePhase.WAITING)

@Composable
private fun BotList(roster: List<WalkieBot>, selectedId: String?, enabled: Boolean, modifier: Modifier, onPick: (String) -> Unit) {
    val colors = Seira.colors
    val shape = RoundedCornerShape(24.dp)
    if (roster.isEmpty()) {
        Box(modifier.background(colors.s1, shape), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.walkie_empty), style = SeiraType.body, color = colors.ink3)
        }
        return
    }
    LazyColumn(
        modifier = modifier.clip(shape).background(colors.s1),
        contentPadding = PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(roster, key = { it.bot.id }) { row ->
            val selected = row.bot.id == selectedId
            val rowShape = RoundedCornerShape(16.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(rowShape)
                    .then(if (selected) Modifier.background(colors.accentSoft).border(1.5.dp, colors.accent, rowShape) else Modifier)
                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { onPick(row.bot.id) }
                    .testTag("walkie-bot.${row.bot.id}")
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IdentityAvatar(
                    bot = row.bot,
                    size = 36.dp,
                    state = if (row.status == UpdateKind.WORKING) CharacterMood.WORKING else CharacterMood.IDLE,
                    animated = false,
                )
                Column(Modifier.weight(1f)) {
                    Text(row.bot.name, style = SeiraType.bodyMedium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = if (row.status == null) row.line else localizedMobileCopy(row.line)
                    if (line.isNotBlank()) {
                        Text(line, style = SeiraType.callout, color = colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    text = stringResource(
                        when (row.status) {
                            UpdateKind.NEEDS_YOU -> R.string.walkie_needs_you
                            UpdateKind.WORKING -> R.string.walkie_working
                            UpdateKind.TO_REVIEW -> R.string.walkie_done
                            null -> R.string.walkie_idle
                        },
                    ),
                    style = SeiraType.caption,
                    color = when (row.status) {
                        UpdateKind.NEEDS_YOU -> colors.danger
                        UpdateKind.WORKING -> colors.accentText
                        else -> colors.ink3
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

/** What the person says and hears. [hint] and [notHeard] tell how the buttons of the screen work. */
@Composable
internal fun LiveCard(
    state: WalkieState,
    targetName: String?,
    blocked: String?,
    copy: Walkie.Copy,
    onEdit: (String) -> Unit,
    onAllowNetwork: () -> Unit,
    modifier: Modifier,
    @StringRes hint: Int = R.string.walkie_hint,
    @StringRes notHeard: Int = R.string.walkie_not_heard,
) {
    val colors = Seira.colors
    val name = targetName.orEmpty()
    val note = state.note?.let { note ->
        when {
            note.id == null -> localizedMobileCopy(note.error.orEmpty()).ifEmpty { null }
            note.id == R.string.walkie_not_heard -> stringResource(notHeard)
            note.name == null -> stringResource(note.id)
            else -> stringResource(note.id, note.name)
        }
    } ?: blocked
    val reviewing = state.phase == WalkiePhase.REVIEW || state.phase == WalkiePhase.SENDING
    val quiet = state.phase == WalkiePhase.IDLE || state.phase == WalkiePhase.WAITING
    val title = when {
        state.phase == WalkiePhase.REVIEW && targetName == null -> stringResource(R.string.walkie_attention)
        state.phase == WalkiePhase.REVIEW -> stringResource(R.string.walkie_check, name)
        state.phase == WalkiePhase.SENDING -> stringResource(R.string.walkie_sending, name)
        quiet && note != null -> stringResource(R.string.walkie_attention)
        state.phase == WalkiePhase.LISTENING -> stringResource(R.string.walkie_listening)
        state.phase == WalkiePhase.TRANSCRIBING -> stringResource(R.string.walkie_transcribing)
        state.phase == WalkiePhase.WAITING -> stringResource(R.string.walkie_waiting, state.waitingFor?.name ?: name)
        state.reply.isNotEmpty() -> state.replyFrom
        targetName == null -> stringResource(R.string.walkie_no_target)
        else -> stringResource(R.string.walkie_target, name)
    }
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 112.dp, max = 240.dp)
            .background(colors.s1, RoundedCornerShape(24.dp))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            style = SeiraType.callout,
            color = if (state.phase == WalkiePhase.LISTENING) colors.danger else colors.ink3,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (reviewing) {
            val label = stringResource(R.string.walkie_draft_label)
            BasicTextField(
                value = state.draft,
                onValueChange = onEdit,
                enabled = state.phase == WalkiePhase.REVIEW,
                textStyle = SeiraType.body.copy(color = colors.ink),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("walkie-draft").semantics { contentDescription = label },
            )
            if (note != null) Text(note, style = SeiraType.callout, color = colors.warningText)
        } else {
            Text(
                text = when {
                    quiet && note != null -> note
                    state.phase == WalkiePhase.LISTENING || state.phase == WalkiePhase.TRANSCRIBING ->
                        state.heard.ifEmpty { stringResource(R.string.walkie_go_ahead) }
                    state.phase == WalkiePhase.WAITING -> state.heard
                    state.reply.isNotEmpty() -> remember(state.reply, copy) { Walkie.speakable(state.reply, copy = copy) }
                    else -> stringResource(hint)
                },
                style = SeiraType.body,
                color = if (quiet && note != null) colors.warningText else colors.ink,
                modifier = Modifier.testTag("walkie-text"),
            )
            if (quiet && state.note?.id == R.string.walkie_network_ask) {
                Text(
                    stringResource(R.string.walkie_network_allow),
                    style = SeiraType.headline,
                    color = colors.onPrimary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.primary)
                        .clickable(role = Role.Button, onClick = onAllowNetwork)
                        .testTag("walkie-allow-network")
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun Key(icon: ImageVector, label: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Key(icon, label, enabled, modifier, dim = false, onClick = onClick)

@Composable
private fun Key(icon: ImageVector, label: Int, enabled: Boolean, modifier: Modifier, dim: Boolean, onClick: () -> Unit) {
    val colors = Seira.colors
    Column(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.control)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = if (dim) colors.ink3 else colors.ink, modifier = Modifier.size(20.dp))
        Text(stringResource(label), style = SeiraType.micro, color = colors.ink2, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

/** Discard the words, or send them to [targetName]. With [other] the person must first choose that bot for them. */
@Composable
internal fun ReviewBar(
    state: WalkieState,
    targetName: String?,
    canSend: Boolean,
    onDiscard: () -> Unit,
    other: WalkieTarget? = null,
    onChoose: (WalkieTarget) -> Unit = {},
    onSend: () -> Unit,
) {
    val sending = state.phase == WalkiePhase.SENDING
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlCircleButton(
            icon = SeiraIcons.X,
            contentDescription = stringResource(R.string.walkie_discard),
            onClick = onDiscard,
            size = 56.dp,
            enabled = !sending,
            modifier = Modifier.testTag("walkie-discard"),
        )
        if (other != null) {
            SendBar(
                text = stringResource(R.string.walkie_choose, other.name),
                enabled = true,
                modifier = Modifier.weight(1f).testTag("walkie-choose"),
                onClick = { onChoose(other) },
            )
            return@Row
        }
        SendBar(
            text = targetName?.let { stringResource(R.string.walkie_send_to, it) } ?: stringResource(R.string.walkie_no_target),
            enabled = !sending && canSend && state.draft.isNotBlank(),
            modifier = Modifier.weight(1f).testTag("walkie-send"),
            onClick = onSend,
        )
    }
}

@Composable
private fun SendBar(text: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Seira.colors
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(colors.primary)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = SeiraType.headline, color = colors.onPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Hold to talk with a finger. A click action, as TalkBack sends it, starts and stops instead. */
@Composable
private fun TalkBar(listening: Boolean, enabled: Boolean, label: String, onPress: () -> Unit, onRelease: () -> Unit) {
    val colors = Seira.colors
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val canPress by rememberUpdatedState(enabled)
    val action = stringResource(if (listening) R.string.walkie_stop_listening else R.string.walkie_start_listening)
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 72.dp)
            .background(if (listening) colors.danger else colors.primary, CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (!canPress) return@awaitEachGesture
                    press()
                    try {
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        release()
                    }
                }
            }
            .testTag("walkie-talk")
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                if (enabled) {
                    onClick(action) {
                        if (listening) release() else press()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (listening) colors.onAccent else colors.onPrimary
        Icon(if (listening) SeiraIcons.AudioLines else SeiraIcons.Mic, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Text(label, style = SeiraType.headline, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
