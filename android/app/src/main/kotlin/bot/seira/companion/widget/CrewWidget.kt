package bot.seira.companion.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.Text
import bot.seira.companion.R

/** Crew (4x2): up to three bots with their face, state ring, last line and running clock. */
class CrewWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetModels.load(context)
        provideContent { CrewContent(rememberWidgetModel(context, initial)) }
    }
}

class CrewWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CrewWidget()
}

@Composable
internal fun CrewContent(model: WidgetModel) {
    val context = LocalContext.current
    val size = LocalSize.current
    WidgetFrame {
        val rows = crewRows(model.rows, ((size.height.value - FRAME_DP) / ROW_DP).toInt().coerceIn(1, CREW_MAX))
        when {
            !model.paired -> WidgetNotice(context.getString(R.string.widget_open_to_pair))
            rows.isEmpty() -> WidgetNotice(context.getString(R.string.widget_all_quiet))
            else -> Column(modifier = GlanceModifier.fillMaxSize()) {
                for (row in rows) CrewRow(context, model, row)
            }
        }
    }
}

/** Waiting chats first, then the working ones, then the finished. */
internal fun crewRows(rows: List<WidgetSnapshot.Row>, limit: Int): List<WidgetSnapshot.Row> =
    WidgetSnapshot.Kind.entries.flatMap { kind -> rows.filter { it.kind == kind } }.take(limit)

@Composable
private fun CrewRow(context: Context, model: WidgetModel, row: WidgetSnapshot.Row) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp).clickable(actionStartActivity(openChatIntent(context, row))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Head(model.face(row), 32.dp)
        Spacer(GlanceModifier.width(8.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(row.name, style = nameStyle(), maxLines = 1)
            Text(row.said ?: row.line, style = captionStyle(), maxLines = 1)
        }
        if (row.kind == WidgetSnapshot.Kind.WORKING) {
            Spacer(GlanceModifier.width(6.dp))
            Clock(row.startedAt ?: row.since ?: model.now, model.now, countDown = false, sizeSp = 11f)
        }
    }
}

private const val CREW_MAX = 3
private const val ROW_DP = 38f
private const val FRAME_DP = 24f
