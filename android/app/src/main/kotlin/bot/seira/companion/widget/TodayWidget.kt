package bot.seira.companion.widget

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.Text
import bot.seira.companion.R
import bot.seira.companion.notifications.NotificationIntents
import bot.seira.companion.tile.TalkIntents

/** Today (4x3): three numbers, a short timeline, and New task and mic at the bottom. */
class TodayWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetModels.load(context)
        provideContent { TodayContent(rememberWidgetModel(context, initial)) }
    }
}

class TodayWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

@Composable
internal fun TodayContent(model: WidgetModel) {
    val context = LocalContext.current
    val size = LocalSize.current
    WidgetFrame {
        if (!model.paired) {
            WidgetNotice(context.getString(R.string.widget_open_to_pair))
            return@WidgetFrame
        }
        val timeline = ((size.height.value - CHROME_DP) / LINE_DP).toInt().coerceIn(0, TIMELINE_MAX)
        Column(modifier = GlanceModifier.fillMaxSize()) {
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Stat(model.working.size, context.getString(R.string.widget_today_working))
                Stat(model.needing.size, context.getString(R.string.widget_today_waiting))
                Stat(model.snapshot?.routinesToday ?: 0, context.getString(R.string.widget_today_routines))
            }
            Spacer(GlanceModifier.height(6.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                var left = timeline
                for (row in model.working) {
                    if (left-- <= 0) break
                    Line(
                        name = row.name,
                        detail = row.said ?: row.line,
                        action = actionStartActivity(openChatIntent(context, row)),
                    ) { Clock(row.startedAt ?: row.since ?: model.now, model.now, countDown = false, sizeSp = 11f) }
                }
                for (routine in model.routines) {
                    if (left-- <= 0) break
                    Line(
                        name = routine.name,
                        detail = routine.botName,
                        action = actionStartActivity(routineIntent(context, routine)),
                    ) { Text(whenText(context, routine.nextRunAt), style = captionStyle(), maxLines = 1) }
                }
            }
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NewTaskField(context, model, GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                MicButton(context)
            }
        }
    }
}

@Composable
private fun androidx.glance.layout.RowScope.Stat(value: Int, label: String) {
    Column(modifier = GlanceModifier.defaultWeight()) {
        Text(value.toString(), style = numberStyle(), maxLines = 1)
        Text(label, style = captionStyle(), maxLines = 2)
    }
}

@Composable
private fun Line(name: String, detail: String, action: Action, trailing: @Composable () -> Unit) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp).clickable(action),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(name, style = nameStyle(12), maxLines = 1)
            if (detail.isNotBlank()) Text(detail, style = captionStyle(), maxLines = 1)
        }
        Spacer(GlanceModifier.width(6.dp))
        trailing()
    }
}

/** The New task field: it opens the message box of the main bot. */
@Composable
internal fun NewTaskField(context: Context, model: WidgetModel, modifier: GlanceModifier, height: Dp = 40.dp) {
    Box(
        modifier = modifier.height(height)
            .background(androidx.glance.GlanceTheme.colors.secondaryContainer)
            .cornerRadius(height / 2)
            .padding(horizontal = 16.dp)
            .clickable(actionStartActivity(newTaskIntent(context, model.snapshot?.chief))),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            context.getString(R.string.widget_new_task),
            style = androidx.glance.text.TextStyle(
                color = androidx.glance.GlanceTheme.colors.onSecondaryContainer,
                fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp),
            ),
            maxLines = 1,
        )
    }
}

@Composable
internal fun MicButton(context: Context, size: Dp = 40.dp) {
    Box(
        modifier = GlanceModifier.size(size)
            .background(WidgetTone.WORKING.provider)
            .cornerRadius(size / 2)
            .clickable(actionStartActivity(TalkIntents.widgetIntent(context))),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            ImageProvider(R.drawable.ic_widget_mic),
            contentDescription = context.getString(R.string.tile_talk_label),
            modifier = GlanceModifier.size(size / 2 + 2.dp),
        )
    }
}

internal fun newTaskIntent(context: Context, chief: WidgetSnapshot.Chief?) =
    if (chief != null && chief.threadId.isNotBlank()) {
        NotificationIntents.openIntent(context, chief.botId, chief.threadId, focusComposer = true)
    } else {
        openAppIntent(context)
    }

internal fun routineIntent(context: Context, routine: WidgetSnapshot.RoutineRow) =
    if (routine.threadId.isNotBlank()) openBotIntent(context, routine.botId, routine.threadId) else openAppIntent(context)

/** The time of a run: the clock time today, the weekday and the time on another day. */
internal fun whenText(context: Context, at: Long): String {
    val flags = if (DateUtils.isToday(at)) {
        DateUtils.FORMAT_SHOW_TIME
    } else {
        DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
    }
    return DateUtils.formatDateTime(context, at, flags)
}

private const val CHROME_DP = 130f
private const val LINE_DP = 34f
private const val TIMELINE_MAX = 4
