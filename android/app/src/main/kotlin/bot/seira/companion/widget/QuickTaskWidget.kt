package bot.seira.companion.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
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
import androidx.glance.layout.width
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import bot.seira.companion.R
import bot.seira.companion.widgetaction.SendPromptCallback

/** Quick task (4x1 and 4x2): a New task field, a mic, and the last prompts as chips. */
class QuickTaskWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetModels.load(context)
        provideContent { QuickTaskContent(rememberWidgetModel(context, initial)) }
    }
}

class QuickTaskWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickTaskWidget()
}

@Composable
internal fun QuickTaskContent(model: WidgetModel) {
    val context = LocalContext.current
    val size = LocalSize.current
    val layout = quickLayout(size.height.value, model.latestChip != null)
    WidgetFrame(padding = FRAME_PAD_DP.dp) {
        if (!model.paired) {
            WidgetNotice(context.getString(R.string.widget_open_to_pair))
            return@WidgetFrame
        }
        val field = layout.fieldDp.dp
        Column(modifier = GlanceModifier.fillMaxSize()) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NewTaskField(context, model, GlanceModifier.defaultWeight(), field)
                Spacer(GlanceModifier.width(8.dp))
                MicButton(context, field)
            }
            val note = model.latestChip
            val chips = model.prompts.take(layout.chips)
            if (note != null && layout.showNote) {
                Spacer(GlanceModifier.height(4.dp))
                Text(
                    context.getString(if (note == WidgetFeedback.State.SENT) R.string.widget_sent else R.string.widget_send_failed),
                    style = TextStyle(
                        color = (if (note == WidgetFeedback.State.SENT) WidgetTone.DONE else WidgetTone.FAILED).provider,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }
            for (prompt in chips) Chip(prompt)
        }
    }
}

@Composable
private fun Chip(prompt: WidgetSnapshot.Prompt) {
    Box(modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp)) {
        Box(
            modifier = GlanceModifier.fillMaxWidth().height(26.dp)
                .background(androidx.glance.GlanceTheme.colors.surfaceVariant)
                .cornerRadius(13.dp)
                .padding(horizontal = 12.dp)
                .clickable(SendPromptCallback.action(prompt)),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(PromptHistory.label(prompt.text), style = TextStyle(color = androidx.glance.GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        }
    }
}

internal class QuickLayout(val fieldDp: Float, val showNote: Boolean, val chips: Int)

/** What fits in [heightDp]: the field row, then the feedback line when there is one, then up to three chip rows. */
internal fun quickLayout(heightDp: Float, hasNote: Boolean): QuickLayout {
    val field = if (heightDp < 80f) FIELD_SMALL_DP else FIELD_DP
    var free = heightDp - 2 * FRAME_PAD_DP - field
    val showNote = hasNote && free >= NOTE_DP
    if (showNote) free -= NOTE_DP
    return QuickLayout(field, showNote, (free / CHIP_DP).toInt().coerceIn(0, CHIPS_MAX))
}

private const val FRAME_PAD_DP = 6f
private const val FIELD_DP = 36f
private const val FIELD_SMALL_DP = 28f
private const val NOTE_DP = 18f
private const val CHIP_DP = 30f
private const val CHIPS_MAX = 3
