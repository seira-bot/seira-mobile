package bot.seira.companion.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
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
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.text.Text
import bot.seira.companion.R
import bot.seira.companion.tile.TalkIntents

/** Talk (2x2): one big mic. A tap starts a Live call, or ends the one that runs. */
class TalkWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetModels.load(context)
        provideContent { TalkContent(rememberWidgetModel(context, initial)) }
    }
}

class TalkWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TalkWidget()
}

@Composable
internal fun TalkContent(model: WidgetModel) {
    val context = LocalContext.current
    WidgetFrame {
        if (!model.paired) {
            Box(modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(openAppIntent(context)))) {
                WidgetNotice(context.getString(R.string.widget_open_to_pair))
            }
            return@WidgetFrame
        }
        val onCall = model.callSince != null
        Column(
            modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(TalkIntents.widgetIntent(context))),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = GlanceModifier.size(56.dp)
                    .background((if (onCall) WidgetTone.DONE else WidgetTone.WORKING).provider)
                    .cornerRadius(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(ImageProvider(R.drawable.ic_widget_mic), contentDescription = null, modifier = GlanceModifier.size(28.dp))
            }
            Spacer(GlanceModifier.height(6.dp))
            Text(
                context.getString(if (onCall) R.string.widget_talk_on_call else R.string.tile_talk_label),
                style = nameStyle(),
                maxLines = 1,
            )
            model.callSince?.let { Clock(it, model.now, countDown = false) }
        }
    }
}
