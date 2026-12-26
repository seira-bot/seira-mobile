package bot.seira.companion.ui.home.inbox

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.AskResult
import bot.seira.companion.core.OptionCard
import bot.seira.companion.ui.CardSwipe
import bot.seira.companion.ui.ChatUpdate
import bot.seira.companion.ui.SwipeConfirmRow
import bot.seira.companion.ui.SwipeSide
import bot.seira.companion.ui.SwipeableCardFrame
import bot.seira.companion.ui.TactileAction
import bot.seira.companion.ui.play
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import bot.seira.companion.ui.theme.rememberReducedMotion
import bot.seira.companion.ui.theme.seiraTween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val DECISION_DECK_TAG = "decision-deck"

private data class AskedSwipe(val key: String)

/** An answer that did not arrive: what the person chose, and why it failed. */
private data class Unsent(val choice: String, val reason: String)

/**
 * The decisions as a stack, one card at a time (seira-bot/seira#602). To the right answers, to the left puts off.
 *
 * Security invariant: a swipe takes the card off the stack and asks; the answer
 * goes out only from "Confirm", and only while the same request still waits.
 */
@Composable
internal fun DecisionDeck(
    decisions: List<ChatUpdate>,
    /** The keys of the cards the person put off. The caller holds them, so they outlive this screen. */
    later: List<String>,
    onLater: (List<String>) -> Unit,
    onAnswer: suspend (ChatUpdate, OptionCard, String) -> AskResult,
    onOpenChat: (ChatUpdate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Seira.colors
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val reduced = rememberReducedMotion()
    var asked by remember { mutableStateOf<AskedSwipe?>(null) }
    var sending by remember { mutableStateOf<String?>(null) }
    var unsent by remember { mutableStateOf(emptyMap<String, Unsent>()) }
    // Brings back a card that left to the right and was not answered there.
    var returns by remember { mutableIntStateOf(0) }
    var firstKey by remember { mutableStateOf<String?>(null) }

    val askedUpdate = InboxDeck.asked(decisions, asked?.key)
    LaunchedEffect(asked, askedUpdate == null) {
        if (askedUpdate == null) asked = null
    }
    val stack = InboxDeck.stack(decisions, later, unsent.keys)
    val queue = stack.filter { it !== askedUpdate }
    val top = queue.firstOrNull()
    val putOff = InboxDeck.putOff(decisions, later)

    fun send(update: ChatUpdate, card: OptionCard, choice: String) {
        if (sending != null) return
        val key = InboxDeck.key(update)
        sending = key
        unsent = unsent - key
        scope.launch {
            when (val result = onAnswer(update, card, choice)) {
                is AskResult.Failed -> unsent = unsent + (key to Unsent(choice, result.message))
                // The next card takes this place: a second tap must not land on its buttons.
                is AskResult.Taken -> delay(NEXT_CARD_PAUSE_MILLIS)
            }
            sending = null
            if (asked?.key == key) asked = null
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag(DECISION_DECK_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (top != null) {
            val topKey = InboxDeck.key(top)
            val behind = (queue.size - 1).coerceAtMost(MAX_BEHIND)
            val allows = InboxDeck.isSwipeable(top)
            val rightLabel = when {
                allows -> stringResource(R.string.mobile_card_swipe_allow)
                top.card != null -> stringResource(R.string.inbox_swipe_answer)
                else -> stringResource(R.string.inbox_open_in_chat)
            }
            val leftLabel = stringResource(R.string.briefing_later)
            val putTopOff = { onLater(later.filterNot { it == topKey } + topKey) }
            Box(modifier = Modifier.fillMaxWidth().padding(bottom = EDGE * behind)) {
                for (depth in behind downTo 1) {
                    CardEdge(depth, Modifier.matchParentSize())
                }
                key(topKey, returns) {
                    val rise = remember { Animatable(if (firstKey == null || reduced) 1f else RISE_FROM) }
                    LaunchedEffect(Unit) {
                        firstKey = topKey
                        rise.animateTo(1f, seiraTween(RISE_MILLIS, reduced))
                    }
                    SwipeableCardFrame(
                        enabled = sending == null,
                        shape = CARD_SHAPE,
                        onThreshold = { haptics.play(TactileAction.SWIPE_THRESHOLD) },
                        onDecision = { side ->
                            when {
                                side == SwipeSide.DENY -> putTopOff()
                                allows -> asked = AskedSwipe(topKey)
                                else -> {
                                    returns++
                                    onOpenChat(top)
                                }
                            }
                        },
                        modifier = Modifier.graphicsLayer {
                            scaleX = rise.value
                            scaleY = rise.value
                        },
                        leaves = true,
                        rightLabel = rightLabel,
                        leftLabel = leftLabel,
                        rightIcon = if (allows) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward,
                        leftIcon = SeiraIcons.Clock,
                    ) {
                        val failure = unsent[topKey]
                        DecisionCard(
                            update = top,
                            onAnswer = { card, choice -> send(top, card, choice) },
                            onOpenChat = { onOpenChat(top) },
                            onLater = putTopOff,
                            sending = sending == topKey,
                            failure = failure?.reason,
                            onRetry = {
                                val card = top.card
                                if (card != null && failure != null) send(top, card, failure.choice)
                            },
                            position = if (decisions.size > 1) {
                                stringResource(R.string.inbox_position, decisions.size - queue.size + 1, decisions.size)
                            } else {
                                null
                            },
                        )
                    }
                }
            }
            // The swipe has the same two actions for a screen reader, so the hint stays out of its way.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .clearAndSetSemantics { testTag = "decision-hint" },
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(text = "\u2190 $leftLabel", style = SeiraType.caption, color = colors.ink3)
                Text(text = "$rightLabel \u2192", style = SeiraType.caption, color = colors.ink3)
            }
        } else if (askedUpdate == null && putOff > 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, colors.hairline, CARD_SHAPE)
                    .padding(horizontal = 16.dp, vertical = 22.dp)
                    .testTag("decision-all-later"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.inbox_all_later_title),
                    style = SeiraType.headline,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.inbox_all_later_body),
                    style = SeiraType.caption,
                    color = colors.ink2,
                    textAlign = TextAlign.Center,
                )
            }
        }

        val askedCard = askedUpdate?.card
        val choice = askedCard?.let { CardSwipe.choiceFor(it, SwipeSide.ALLOW) }
        if (askedUpdate != null && askedCard != null && choice != null) {
            SwipeConfirmRow(
                side = SwipeSide.ALLOW,
                enabled = sending == null,
                onConfirm = {
                    haptics.play(TactileAction.CHOOSE_APPROVAL)
                    send(askedUpdate, askedCard, choice)
                },
                onCancel = { asked = null },
                subject = "${askedUpdate.chat.name} · ${InboxDecisions.title(askedUpdate)}",
            )
        }

        if (putOff > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.s2, RoundedCornerShape(16.dp))
                    .padding(start = 14.dp, end = 4.dp)
                    .testTag("decision-later-tray"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.inbox_later_waiting, putOff),
                    style = SeiraType.caption,
                    color = colors.ink2,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onLater(emptyList()) }, modifier = Modifier.testTag("decision-later-show")) {
                    Text(stringResource(R.string.inbox_later_show))
                }
            }
        }
    }
}

/** The lower edge of a card that waits behind the top one. */
@Composable
private fun CardEdge(depth: Int, modifier: Modifier) {
    val colors = Seira.colors
    Box(
        modifier = modifier
            .offset(y = EDGE * depth)
            .padding(start = EDGE_INSET * depth, end = EDGE_INSET * depth)
            .background(if (depth == 1) colors.s2 else colors.s3, CARD_SHAPE)
            .border(1.dp, colors.hairline, CARD_SHAPE),
    )
}

private val CARD_SHAPE = RoundedCornerShape(22.dp)
private val EDGE = 9.dp
private val EDGE_INSET = 10.dp
private const val MAX_BEHIND = 2
private const val RISE_FROM = 0.955f
private const val RISE_MILLIS = 260
private const val NEXT_CARD_PAUSE_MILLIS = 500L
