package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.BriefingAction
import bot.seira.companion.core.BriefingCard
import bot.seira.companion.core.BriefingPrimary
import bot.seira.companion.core.BriefingRules
import bot.seira.companion.core.BriefingThread
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Session
import bot.seira.companion.briefing.ShownDeck
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.SheetButton
import bot.seira.companion.ui.settings.SheetTextButton
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val BRIEFING_CARD_TAG = "briefing-card"
internal const val BRIEFING_SKIP_TAG = "briefing-skip"
internal const val BRIEFING_LATER_TAG = "briefing-later"
internal const val BRIEFING_PRIMARY_TAG = "briefing-primary"
internal const val BRIEFING_DONE_TAG = "briefing-done"
internal const val BRIEFING_OPEN_BRIEF_TAG = "briefing-open-brief"

private class PendingUndo(val cardId: String, val messageRes: Int, val binding: Session.AccessBinding)

/** The morning deck of the paired computer, one decision card at a time. */
@Composable
internal fun BriefingScreen(onBack: () -> Unit, onOpenChat: (BriefingThread) -> Unit) {
    val observer = LocalCompanion.current.briefing
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val deck by (observer?.deck ?: remember { kotlinx.coroutines.flow.MutableStateFlow<ShownDeck?>(null) }).collectAsState()
    val view = deck?.view
    val shownBinding = deck?.binding
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var undo by remember { mutableStateOf<PendingUndo?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val undoLabel = stringResource(R.string.briefing_undo)
    val skippedText = stringResource(R.string.briefing_skipped)
    val laterText = stringResource(R.string.briefing_later_done)

    LaunchedEffect(observer) {
        observer?.refresh()
        loaded = true
    }

    LaunchedEffect(shownBinding) {
        undo = null
        busy = false
        failed = false
        snackbar.currentSnackbarData?.dismiss()
    }

    LaunchedEffect(undo) {
        val pending = undo ?: return@LaunchedEffect
        val message = if (pending.messageRes == R.string.briefing_skipped) skippedText else laterText
        val result = withTimeoutOrNull(BriefingRules.UNDO_WINDOW_MS) {
            snackbar.showSnackbar(message, actionLabel = undoLabel, duration = SnackbarDuration.Indefinite)
        }
        val deckObserver = observer
        if (result == SnackbarResult.ActionPerformed && deckObserver != null && deckObserver.serves(pending.binding)) {
            busy = true
            deckObserver.perform(pending.binding, pending.cardId, BriefingAction.UNDO)
            if (deckObserver.serves(pending.binding)) {
                busy = false
                attempt++
            }
        }
        if (undo === pending) undo = null
    }

    fun decide(card: BriefingCard, action: BriefingAction) {
        val deckObserver = observer ?: return
        val bound = shownBinding ?: return
        scope.launch {
            busy = true
            failed = false
            val result = deckObserver.perform(bound, card.id, action)
            if (!deckObserver.serves(bound)) return@launch
            result.onSuccess { answer ->
                when (action) {
                    BriefingAction.SKIP -> undo = PendingUndo(card.id, R.string.briefing_skipped, bound)
                    BriefingAction.LATER -> undo = PendingUndo(card.id, R.string.briefing_later_done, bound)
                    else -> undo = null
                }
                answer.open?.takeIf { action == BriefingAction.ACCEPT }?.let(onOpenChat)
            }.onFailure { failed = true }
            attempt++
            busy = false
        }
    }

    fun openChat(thread: BriefingThread) {
        val bound = shownBinding ?: return
        val deckObserver = observer ?: return
        if (deckObserver.serves(bound)) onOpenChat(thread)
    }

    fun primary(card: BriefingCard) {
        when (val step = BriefingRules.primary(card)) {
            is BriefingPrimary.Accept -> decide(card, BriefingAction.ACCEPT)
            is BriefingPrimary.OpenChat -> { openChat(step.thread); attempt++ }
            is BriefingPrimary.OpenPage -> { runCatching { uriHandler.openUri(step.url) }; attempt++ }
            BriefingPrimary.Nothing -> attempt++
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        BriefingDeckContent(
            view = view,
            loaded = loaded,
            busy = busy,
            failed = failed,
            attempt = attempt,
            onBack = onBack,
            onSkip = { decide(it, BriefingAction.SKIP) },
            onLater = { decide(it, BriefingAction.LATER) },
            onPrimary = ::primary,
            onOpenBrief = { view?.home?.let(::openChat) },
        )
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
        )
    }
}

/** The deck without its wiring: what is on screen for a deck, a busy call or an empty hand. */
@Composable
internal fun BriefingDeckContent(
    view: BriefingView?,
    loaded: Boolean,
    busy: Boolean,
    failed: Boolean,
    attempt: Int,
    onBack: () -> Unit,
    onSkip: (BriefingCard) -> Unit,
    onLater: (BriefingCard) -> Unit,
    onPrimary: (BriefingCard) -> Unit,
    onOpenBrief: () -> Unit,
) {
    val colors = Seira.colors
    val haptics = rememberHaptics()
    val card = view?.cards?.firstOrNull()
    Column(modifier = Modifier.fillMaxSize().background(colors.app)) {
        PageTopBar(title = stringResource(R.string.briefing_title), onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            view?.summary?.forEach { line ->
                Text(text = line, style = SeiraType.callout, color = colors.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            when {
                card != null -> {
                    val label = BriefingRules.primaryLabel(card, stringResource(R.string.briefing_open))
                    key(card.id, attempt) {
                        SwipeableCardFrame(
                            enabled = !busy,
                            shape = CARD_SHAPE,
                            onThreshold = { haptics.play(HapticCue.SELECT) },
                            onDecision = { side -> if (side == SwipeSide.ALLOW) onPrimary(card) else onSkip(card) },
                            leaves = true,
                            rightLabel = label,
                            leftLabel = stringResource(R.string.briefing_skip),
                            modifier = Modifier.fillMaxWidth().testTag(BRIEFING_CARD_TAG),
                        ) {
                            BriefingCardBody(card)
                        }
                    }
                    if (failed) {
                        Text(
                            text = stringResource(R.string.briefing_failed),
                            style = SeiraType.callout,
                            color = colors.danger,
                        )
                    }
                }
                !loaded -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 3.dp)
                }
                else -> Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp).testTag(BRIEFING_DONE_TAG),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.briefing_done),
                        style = SeiraType.title3,
                        color = colors.ink,
                        textAlign = TextAlign.Center,
                    )
                    if (view?.home != null) {
                        Box(Modifier.testTag(BRIEFING_OPEN_BRIEF_TAG)) {
                            SheetButton(text = stringResource(R.string.briefing_open_brief), onClick = onOpenBrief)
                        }
                    }
                }
            }
        }
        if (card != null) {
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.testTag(BRIEFING_PRIMARY_TAG)) {
                    SheetButton(
                        text = BriefingRules.primaryLabel(card, stringResource(R.string.briefing_open)),
                        onClick = { if (!busy) onPrimary(card) },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).testTag(BRIEFING_SKIP_TAG)) {
                        SheetTextButton(text = stringResource(R.string.briefing_skip), onClick = { if (!busy) onSkip(card) })
                    }
                    Box(Modifier.weight(1f).testTag(BRIEFING_LATER_TAG)) {
                        SheetTextButton(text = stringResource(R.string.briefing_later), onClick = { if (!busy) onLater(card) })
                    }
                }
            }
        }
    }
}

private val CARD_SHAPE = RoundedCornerShape(24.dp)

/** Plain text only: the title and text can come from a mail or an invite. */
@Composable
private fun BriefingCardBody(card: BriefingCard) {
    val colors = Seira.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.tint, CARD_SHAPE)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = card.title,
            style = SeiraType.title3,
            color = colors.ink,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (card.text.isNotBlank()) {
            Text(text = card.text, style = SeiraType.body, color = colors.ink2, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        card.why?.takeIf { it.isNotBlank() }?.let {
            Text(text = it, style = SeiraType.caption, color = colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
