package bot.seira.companion.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.text.Text
import bot.seira.companion.R

/** Bot (2x2): one bot of the person's choice, with a big face, what it does and how long. */
class BotWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val initial = BotWidgetState.load(context, appWidgetId)
        provideContent {
            val state = rememberRefreshed(initial) { BotWidgetState.load(context, appWidgetId) }
            BotContent(state.model, state.pick, appWidgetId, state.idleFace)
        }
    }
}

internal class BotWidgetState(val model: WidgetModel, val pick: BotWidgetChoice.Pick?, val idleFace: android.graphics.Bitmap?) {
    companion object {
        fun load(context: Context, appWidgetId: Int): BotWidgetState {
            val model = WidgetModels.load(context)
            val pick = BotWidgetChoice(context).read(appWidgetId)
            val idle = pick?.let { idleRow(it) }
            val idleFace = idle?.let {
                val faces = WidgetFaces(context, WidgetSnapshotStore.forContext(context))
                faces.ensure(listOf(it))
                faces.load(it)
            }
            return BotWidgetState(model, pick, idleFace)
        }
    }
}

class BotWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BotWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        BotWidgetChoice(context).forget(appWidgetIds)
        super.onDeleted(context, appWidgetIds)
    }
}

/** What the widget shows for a bot that has no update: a calm face in the bot's own look. */
private fun idleRow(pick: BotWidgetChoice.Pick) = WidgetSnapshot.Row(
    botId = pick.botId,
    threadId = pick.threadId,
    name = pick.name,
    color = pick.color,
    lookKey = pick.lookKey,
    kind = WidgetSnapshot.Kind.TO_REVIEW,
    line = "",
    mood = "idle",
)

@Composable
internal fun BotContent(model: WidgetModel, pick: BotWidgetChoice.Pick?, appWidgetId: Int, idleFace: android.graphics.Bitmap?) {
    val context = LocalContext.current
    WidgetFrame {
        when {
            !model.paired -> WidgetNotice(context.getString(R.string.widget_open_to_pair))
            pick == null -> ConfigurePrompt(context, appWidgetId)
            else -> {
                val row = model.rows.firstOrNull { it.botId == pick.botId && it.roomId == null }
                Chosen(context, model, pick, row, idleFace)
            }
        }
    }
}

@Composable
private fun ConfigurePrompt(context: Context, appWidgetId: Int) {
    val configure = Intent(context, BotWidgetConfigActivity::class.java)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    androidx.glance.layout.Box(modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(configure))) {
        WidgetNotice(context.getString(R.string.widget_bot_config_title))
    }
}

@Composable
private fun Chosen(
    context: Context,
    model: WidgetModel,
    pick: BotWidgetChoice.Pick,
    row: WidgetSnapshot.Row?,
    idleFace: android.graphics.Bitmap?,
) {
    val open = actionStartActivity(openBotIntent(context, pick.botId, pick.threadId))
    Column(modifier = GlanceModifier.fillMaxSize().clickable(open)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxWidth()) {
            val face = row?.let(model.face) ?: idleFace ?: WidgetFaces.dot(pick.color)
            Head(face, 48.dp)
            Spacer(GlanceModifier.width(8.dp))
            Text(pick.name, style = nameStyle(15), maxLines = 2)
        }
        Spacer(GlanceModifier.height(4.dp))
        Text(row?.said ?: row?.line ?: context.getString(R.string.widget_all_quiet), style = captionStyle(), maxLines = 3)
        Spacer(GlanceModifier.defaultWeight())
        if (row?.kind == WidgetSnapshot.Kind.WORKING) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Clock(row.startedAt ?: row.since ?: model.now, model.now, countDown = false)
                stepText(context, row)?.let {
                    Spacer(GlanceModifier.width(8.dp))
                    Text(it, style = captionStyle(), maxLines = 1)
                }
            }
        }
    }
}
