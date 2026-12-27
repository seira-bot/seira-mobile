package bot.seira.companion.ui.home.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.OptionCard
import bot.seira.companion.core.stacksOptions
import bot.seira.companion.ui.CharacterMood
import bot.seira.companion.ui.ChatAvatar
import bot.seira.companion.ui.ChatUpdate
import bot.seira.companion.ui.TactileAction
import bot.seira.companion.ui.localizedMobileCopy
import bot.seira.companion.ui.localizedUpdateLine
import bot.seira.companion.ui.play
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

/**
 * One decision that waits for the person. [onAnswer] must be the same session call
 * as the card in the chat, so an answer settles the card everywhere.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DecisionCard(
    update: ChatUpdate,
    onAnswer: (OptionCard, String) -> Unit,
    onOpenChat: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
    sending: Boolean = false,
    /** Why the last answer did not arrive. The card still waits. */
    failure: String? = null,
    onRetry: () -> Unit = {},
    /** The place of the card in the deck, as "2 of 3"; null for a card alone. */
    position: String? = null,
) {
    val colors = Seira.colors
    val haptics = rememberHaptics()

    val card = update.card
    val answer = remember(card) { InboxDecisions.answer(card) }
    val detail = remember(update) { InboxDecisions.detail(update) }?.let { localizedUpdateLine(it) }
    val kindLabel = when (InboxDecisions.kind(card)) {
        DecisionKind.APPROVAL -> stringResource(R.string.inbox_kind_approval)
        DecisionKind.QUESTION -> stringResource(R.string.inbox_kind_question)
        DecisionKind.WAITING -> stringResource(R.string.mobile_needs_you_0d9d0df1)
    }
    val shape = RoundedCornerShape(22.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.s1, shape)
            .border(1.dp, colors.hairline, shape)
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 6.dp)
            .testTag("decision-${update.id}"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatAvatar(chat = update.chat, size = 44.dp, state = CharacterMood.IDLE, animated = false)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = update.chat.name,
                    style = SeiraType.headline,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(text = kindLabel, style = SeiraType.caption, color = colors.warning)
            }
            if (position != null) {
                Text(
                    text = position,
                    style = SeiraType.caption,
                    color = colors.ink3,
                    modifier = Modifier.testTag("decision-position"),
                )
            }
        }

        val title = InboxDecisions.title(update)
        if (title != update.chat.name) {
            Text(
                text = title,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        detail?.let {
            Text(
                text = it,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.ink2,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = if (card?.isPermission == true) {
                    Modifier
                        .fillMaxWidth()
                        .background(colors.s2, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                } else {
                    Modifier
                },
            )
        }

        when (answer) {
            is DecisionAnswer.Options -> {
                val choose: (String) -> Unit = { option ->
                    if (card != null) {
                        haptics.play(TactileAction.CHOOSE_APPROVAL)
                        onAnswer(card, InboxDecisions.reply(card, option))
                    }
                }
                val sideBySide = card?.stacksOptions == false && answer.labels.size == 2
                if (sideBySide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        answer.labels.forEach { option ->
                            DecisionButton(
                                label = option,
                                filled = option == answer.primary,
                                enabled = !sending,
                                onClick = { choose(option) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        answer.labels.forEach { option ->
                            DecisionButton(
                                label = option,
                                filled = option == answer.primary,
                                enabled = !sending && card != null,
                                detail = answer.details[option],
                                onClick = { choose(option) },
                            )
                        }
                    }
                }
            }
            DecisionAnswer.InChat -> DecisionButton(
                label = stringResource(R.string.inbox_answer_in_chat),
                filled = true,
                enabled = true,
                onClick = onOpenChat,
            )
            DecisionAnswer.ReviewSkill -> Text(
                text = stringResource(R.string.inbox_review_skill_in_chat),
                style = SeiraType.caption,
                color = colors.ink3,
            )
            DecisionAnswer.None -> Unit
        }

        if (sending) {
            Text(
                text = stringResource(R.string.mobile_sending_cf765512),
                style = SeiraType.caption,
                color = colors.ink3,
                modifier = Modifier.testTag("decision-sending"),
            )
        } else if (failure != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("decision-failed"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.inbox_not_sent),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.danger,
                    )
                    Text(
                        text = localizedMobileCopy(failure),
                        fontSize = 13.sp,
                        color = colors.ink2,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DecisionButton(
                    label = stringResource(R.string.mobile_try_again_042c862e),
                    filled = false,
                    enabled = true,
                    onClick = onRetry,
                )
            }
        }

        val openLabel = stringResource(R.string.inbox_open_chat_with, update.chat.name)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DecisionLink(
                text = stringResource(R.string.inbox_open_in_chat),
                onClick = onOpenChat,
                modifier = Modifier.semantics { contentDescription = openLabel },
            )
            if (!sending) {
                DecisionLink(
                    text = stringResource(R.string.briefing_later),
                    onClick = onLater,
                    modifier = Modifier.testTag("decision-later"),
                )
            }
        }
    }
}

@Composable
private fun DecisionLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            color = Seira.colors.ink3,
            textDecoration = TextDecoration.Underline,
        )
    }
}

@Composable
private fun DecisionButton(
    label: String,
    filled: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val colors = Seira.colors
    val shape = if (detail == null) CircleShape else RoundedCornerShape(18.dp)
    val ink = if (filled) colors.onPrimary else colors.ink
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .background(if (filled) colors.primary else Color.Transparent, shape)
            .then(if (filled) Modifier else Modifier.border(1.dp, colors.line2, shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = if (detail == null) 0.dp else 8.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = if (detail == null) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail != null) {
            Text(text = detail, fontSize = 12.5.sp, color = colors.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
