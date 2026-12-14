package bot.seira.companion.widget

import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.Chat
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Glance
import bot.seira.companion.core.GlanceAsk
import bot.seira.companion.core.GlanceAskKind
import bot.seira.companion.core.GlanceBot
import bot.seira.companion.core.Routine
import bot.seira.companion.core.RoutineSchedule
import bot.seira.companion.glance.GlanceMascot
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.ui.CharacterMood
import bot.seira.companion.ui.ChatUpdate
import bot.seira.companion.ui.RoutineRules
import bot.seira.companion.ui.UpdateKind
import bot.seira.companion.ui.updates
import java.time.Instant
import java.time.ZoneId

internal fun UpdateKind.toWidgetKind(): WidgetSnapshot.Kind = when (this) {
    UpdateKind.NEEDS_YOU -> WidgetSnapshot.Kind.NEEDS_YOU
    UpdateKind.WORKING -> WidgetSnapshot.Kind.WORKING
    UpdateKind.TO_REVIEW -> WidgetSnapshot.Kind.TO_REVIEW
}

internal const val ROUTINES_MAX = 4

internal fun CompanionState.widgetChief(): WidgetSnapshot.Chief? = talkChief()?.let { bot ->
    WidgetSnapshot.Chief(bot.id, bot.name, bot.color, lookKey(Chat.BotChat(bot)), bot.threadId)
}

/**
 * Freezes the current updates for the widgets, one row per update, with the next routines, the
 * main bot and the prompts the person sent last.
 */
internal fun CompanionState.widgetSnapshot(
    connectionId: String,
    detail: ActivityDetail,
    now: Long,
    clock: WidgetSinceClock = WidgetSinceClock(),
    routines: List<Routine> = emptyList(),
    prompts: List<WidgetSnapshot.Prompt> = emptyList(),
    scheduleText: (RoutineSchedule) -> String = { RoutineRules.scheduleSummary(it) },
    zone: ZoneId = ZoneId.systemDefault(),
    includeRows: Boolean = true,
): WidgetSnapshot {
    val rows = if (includeRows) {
        val glance = Glance.bots(this).associateBy { it.botId to it.threadId }
        updates(detail).map { update -> update.toRow(clock, now, glance[update.chat.id to update.chat.threadId]) }
    } else emptyList()
    clock.forgetAbsentFrom(rows.map { it.botId to it.threadId })
    return WidgetSnapshot(
        writtenAt = now,
        connectionId = connectionId,
        detail = detail.wireValue,
        rows = rows,
        routines = routineRows(routines, now, scheduleText),
        routinesToday = routinesLeftToday(routines, now, zone),
        chief = widgetChief(),
        prompts = prompts,
    )
}

/** Enabled routines that run after [now] and before the end of the local day. */
internal fun routinesLeftToday(routines: List<Routine>, now: Long, zone: ZoneId): Int {
    val endOfDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return routines.count { routine ->
        val next = routine.nextRunAt?.takeIf { it.isFinite() }?.toLong()
        routine.enabled && next != null && next > now && next < endOfDay
    }
}

private fun CompanionState.routineRows(
    routines: List<Routine>,
    now: Long,
    scheduleText: (RoutineSchedule) -> String,
): List<WidgetSnapshot.RoutineRow> = routines
    .mapNotNull { routine ->
        if (!routine.enabled) return@mapNotNull null
        val next = routine.nextRunAt?.takeIf { it.isFinite() }?.toLong()?.takeIf { it > now } ?: return@mapNotNull null
        val bot = bot(routine.botId)
        WidgetSnapshot.RoutineRow(
            id = routine.id,
            name = routine.name,
            botId = routine.botId,
            botName = bot?.name.orEmpty(),
            lookKey = bot?.let { lookKey(Chat.BotChat(it)) }.orEmpty(),
            color = bot?.color.orEmpty(),
            nextRunAt = next,
            schedule = scheduleText(routine.schedule),
            threadId = bot?.threadId.orEmpty(),
        )
    }
    .sortedBy { it.nextRunAt }
    .take(ROUTINES_MAX)

private fun ChatUpdate.toRow(clock: WidgetSinceClock, now: Long, glance: GlanceBot?): WidgetSnapshot.Row {
    val widgetKind = kind.toWidgetKind()
    val since = clock.stamp(chat.id, chat.threadId, widgetKind, now)
    val working = widgetKind == WidgetSnapshot.Kind.WORKING
    return WidgetSnapshot.Row(
        botId = chat.id,
        threadId = chat.threadId,
        roomId = (chat as? Chat.RoomChat)?.room?.id,
        name = chat.name,
        color = chat.color,
        lookKey = lookKey(chat),
        kind = widgetKind,
        line = line.replace('\n', ' ').take(WidgetSnapshot.MAX_LINE),
        since = since,
        startedAt = if (working) glance?.turnStartedAt ?: since else null,
        activity = glance?.takeIf { working }?.activity?.name?.lowercase(),
        stepsDone = glance?.takeIf { working }?.steps?.done,
        stepsTotal = glance?.takeIf { working }?.steps?.total,
        mood = (glance?.state?.let(GlanceMascot::moodOf) ?: moodOfKind(widgetKind)).id,
        said = glance?.takeIf { working }?.line?.takeIf { it.isNotBlank() },
        ask = glance?.ask?.takeIf { widgetKind == WidgetSnapshot.Kind.NEEDS_YOU }?.toRowAsk(),
    )
}

private fun moodOfKind(kind: WidgetSnapshot.Kind): CharacterMood = when (kind) {
    WidgetSnapshot.Kind.NEEDS_YOU -> CharacterMood.SURPRISED
    WidgetSnapshot.Kind.WORKING -> CharacterMood.WORKING
    WidgetSnapshot.Kind.TO_REVIEW -> CharacterMood.HAPPY
}

private fun GlanceAsk.toRowAsk() = WidgetSnapshot.Ask(
    kind = when (kind) {
        GlanceAskKind.APPROVAL -> WidgetSnapshot.AskKind.APPROVAL
        GlanceAskKind.QUESTION -> WidgetSnapshot.AskKind.QUESTION
        GlanceAskKind.REVIEW -> WidgetSnapshot.AskKind.REVIEW
    },
    requestId = requestId,
    title = title,
    detail = detail,
    options = options,
)

internal fun lookKey(chat: Chat): String = when (chat) {
    is Chat.BotChat -> listOf(
        chat.bot.mascotBody.orEmpty(),
        chat.color,
        chat.bot.mascotAccessories.orEmpty().joinToString(","),
    ).joinToString("|")
    is Chat.RoomChat -> "room|${chat.color}"
}
