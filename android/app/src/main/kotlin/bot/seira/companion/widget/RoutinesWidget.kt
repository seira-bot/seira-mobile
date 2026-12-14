package bot.seira.companion.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import bot.seira.companion.R
import bot.seira.companion.widgetaction.RunRoutineCallback

/** Routines (2x2 and 4x2): a countdown to the next routine, Run now, and the runs after it. */
class RoutinesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetModels.load(context)
        provideContent { RoutinesContent(rememberWidgetModel(context, initial)) }
    }

    companion object {
        val SMALL = DpSize(110.dp, 110.dp)
        val WIDE = DpSize(250.dp, 110.dp)
    }
}

class RoutinesWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RoutinesWidget()
}

@Composable
internal fun RoutinesContent(model: WidgetModel) {
    val context = LocalContext.current
    val size = LocalSize.current
    WidgetFrame {
        val next = model.routines.firstOrNull()
        when {
            !model.paired -> WidgetNotice(context.getString(R.string.widget_open_to_pair))
            next == null -> WidgetNotice(context.getString(R.string.widget_routines_none))
            size.width >= WIDE_FROM -> Row(modifier = GlanceModifier.fillMaxSize()) {
                Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) { Next(context, model, next) }
                Spacer(GlanceModifier.width(12.dp))
                Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
                    for (routine in model.routines.drop(1).take(RUNS_MAX)) Upcoming(context, routine)
                }
            }
            else -> Column(modifier = GlanceModifier.fillMaxSize()) { Next(context, model, next) }
        }
    }
}

@Composable
private fun Next(context: Context, model: WidgetModel, next: WidgetSnapshot.RoutineRow) {
    val compact = LocalSize.current.height < TALL_FROM
    val failed = model.feedback(WidgetFeedback.routine(next.id)) == WidgetFeedback.State.FAILED
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Column(modifier = GlanceModifier.fillMaxWidth().clickable(actionStartActivity(routineIntent(context, next)))) {
            Clock(next.nextRunAt, model.now, countDown = true, sizeSp = 22f, widthEm = 3.9f)
            Text(next.name, style = nameStyle(), maxLines = 1)
            if (failed || !compact) {
                Text(
                    if (failed) context.getString(R.string.routine_could_not_start) else next.schedule.ifBlank { next.botName },
                    style = if (failed) TextStyle(color = WidgetTone.FAILED.provider, fontSize = 11.sp) else captionStyle(),
                    maxLines = 2,
                )
            }
        }
        Spacer(GlanceModifier.defaultWeight())
        Button(
            text = context.getString(R.string.routine_run_now),
            onClick = RunRoutineCallback.action(next.id),
            modifier = GlanceModifier.fillMaxWidth(),
            maxLines = 1,
        )
    }
}

@Composable
private fun Upcoming(context: Context, routine: WidgetSnapshot.RoutineRow) {
    Column(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp).clickable(actionStartActivity(routineIntent(context, routine))),
    ) {
        Text(routine.name, style = nameStyle(12), maxLines = 1)
        Text(whenText(context, routine.nextRunAt), style = captionStyle(), maxLines = 1)
    }
}

private val WIDE_FROM = 200.dp
private val TALL_FROM = 130.dp
private const val RUNS_MAX = 3
