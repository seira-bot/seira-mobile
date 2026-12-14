package bot.seira.companion.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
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
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import bot.seira.companion.R
import bot.seira.companion.glance.GlanceActions
import bot.seira.companion.widgetaction.AnswerAskCallback

/** Needs you (4x2): the request that waits, the whole command text, and the buttons that answer it. */
class NeedsYouWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetModels.load(context)
        provideContent { NeedsYouContent(rememberWidgetModel(context, initial)) }
    }
}

class NeedsYouWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NeedsYouWidget()
}

@Composable
internal fun NeedsYouContent(model: WidgetModel) {
    val context = LocalContext.current
    val row = model.needing.firstOrNull { it.ask != null }
    WidgetFrame {
        when {
            !model.paired -> WidgetNotice(context.getString(R.string.widget_open_to_pair))
            row == null -> WidgetNotice(context.getString(R.string.widget_all_quiet))
            else -> AskCard(context, model, row)
        }
    }
}

@Composable
private fun AskCard(context: Context, model: WidgetModel, row: WidgetSnapshot.Row) {
    val ask = row.ask ?: return
    val size = LocalSize.current
    val widthDp = size.width.value.toInt()
    val heightDp = size.height.value.toInt()
    val failed = model.feedback(WidgetFeedback.ask(ask.requestId)) == WidgetFeedback.State.FAILED
    val open = actionStartActivity(openChatIntent(context, row))
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxWidth().clickable(open)) {
            Head(model.face(row), 32.dp)
            Spacer(GlanceModifier.width(8.dp))
            Column {
                Text(row.name, style = nameStyle(), maxLines = 1)
                Text(
                    context.getString(if (ask.kind == WidgetSnapshot.AskKind.QUESTION) R.string.glance_question else R.string.glance_needs_you),
                    style = captionStyle(),
                    maxLines = 1,
                )
            }
        }
        Spacer(GlanceModifier.height(4.dp))
        val canAllow = WidgetApproval.canAllow(context, ask, widthDp, heightDp)
        when (ask.kind) {
            WidgetSnapshot.AskKind.APPROVAL -> if (canAllow) {
                RequestText(ask, WidgetApproval.lines(heightDp))
            } else {
                Text(context.getString(R.string.widget_open_to_answer), style = bodyStyle(), maxLines = 2)
            }
            WidgetSnapshot.AskKind.QUESTION -> Text(ask.title, style = bodyStyle(), maxLines = 3)
            WidgetSnapshot.AskKind.REVIEW -> Text(row.line, style = bodyStyle(), maxLines = 3)
        }
        if (failed) {
            Text(
                context.getString(R.string.glance_could_not_send),
                style = TextStyle(color = WidgetTone.FAILED.provider, fontSize = 11.sp),
                maxLines = 2,
            )
        }
        Spacer(GlanceModifier.defaultWeight())
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            when (ask.kind) {
                WidgetSnapshot.AskKind.APPROVAL -> {
                    AnswerButton(context.getString(R.string.glance_deny), row, ask, GlanceActions.Choice.DENY, null, widthDp, heightDp)
                    if (canAllow) {
                        Spacer(GlanceModifier.width(6.dp))
                        AnswerButton(context.getString(R.string.glance_allow_once), row, ask, GlanceActions.Choice.ALLOW, null, widthDp, heightDp)
                    }
                }
                WidgetSnapshot.AskKind.QUESTION -> ask.options.take(OPTIONS_MAX).forEachIndexed { index, option ->
                    if (index > 0) Spacer(GlanceModifier.width(6.dp))
                    AnswerButton(option, row, ask, GlanceActions.Choice.ANSWER, option, widthDp, heightDp)
                }
                WidgetSnapshot.AskKind.REVIEW -> Unit
            }
            if (ask.kind != WidgetSnapshot.AskKind.REVIEW) Spacer(GlanceModifier.width(6.dp))
            Button(
                text = context.getString(R.string.glance_open_chat),
                onClick = open,
                modifier = GlanceModifier.defaultWeight(),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RequestText(ask: WidgetSnapshot.Ask, lines: Int) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        if (ask.title.isNotEmpty()) {
            Text(
                ask.title,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = WidgetApproval.TEXT_SP.sp, fontWeight = FontWeight.Bold),
                maxLines = lines,
            )
        }
        Text(
            ask.detail,
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = WidgetApproval.TEXT_SP.sp, fontFamily = FontFamily.Monospace),
            maxLines = lines,
        )
    }
}

@Composable
private fun androidx.glance.layout.RowScope.AnswerButton(
    text: String,
    row: WidgetSnapshot.Row,
    ask: WidgetSnapshot.Ask,
    choice: GlanceActions.Choice,
    option: String?,
    widthDp: Int,
    heightDp: Int,
) {
    Button(
        text = text,
        onClick = AnswerAskCallback.action(
            GlanceActions.Request(choice, row.botId, row.threadId, ask.requestId, option),
            widthDp,
            heightDp,
        ),
        modifier = GlanceModifier.defaultWeight(),
        maxLines = 1,
    )
}

private const val OPTIONS_MAX = 2
