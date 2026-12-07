package bot.seira.companion.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import bot.seira.companion.ui.CompanionTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.lifecycleScope
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.locale.AppLanguage
import kotlinx.coroutines.launch

/** Lets the person pick the bot that a Bot widget follows. The widget stays off the screen until a bot is picked. */
class BotWidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val app = application as? SeiraApp
        setContent {
            var restored by remember { mutableStateOf(app == null) }
            LaunchedEffect(Unit) {
                app?.session?.awaitRestored()
                restored = true
            }
            val state = app?.session?.state?.collectAsState()
            val bots = state?.value?.bots.orEmpty().filter { it.hidden != true && it.name.isNotBlank() }
            CompanionTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BotChooser(
                        loading = !restored && bots.isEmpty(),
                        bots = bots,
                        onPick = ::choose,
                        onOpenApp = ::openApp,
                        modifier = Modifier.safeDrawingPadding().padding(16.dp),
                    )
                }
            }
        }
    }

    private fun openApp() {
        startActivity(openAppIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }

    private fun choose(bot: Bot) {
        BotWidgetChoice(this).save(
            appWidgetId,
            BotWidgetChoice.Pick(bot.id, bot.threadId, bot.name, bot.color, lookKey(Chat.BotChat(bot))),
        )
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        lifecycleScope.launch {
            try {
                val id = GlanceAppWidgetManager(this@BotWidgetConfigActivity).getGlanceIdBy(appWidgetId)
                WidgetRefresh.refresh(this@BotWidgetConfigActivity, BotWidget(), id)
            } catch (_: Exception) {
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }
}

@Composable
internal fun BotChooser(
    loading: Boolean,
    bots: List<Bot>,
    onPick: (Bot) -> Unit,
    onOpenApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Column(modifier = modifier) {
        Text(context.getString(R.string.widget_bot_config_title), style = MaterialTheme.typography.titleLarge)
        when {
            loading -> CircularProgressIndicator(modifier = Modifier.padding(top = 24.dp))
            bots.isEmpty() -> {
                Text(context.getString(R.string.widget_open_to_pair), modifier = Modifier.padding(top = 16.dp))
                Button(onClick = onOpenApp, modifier = Modifier.padding(top = 16.dp)) {
                    Text(context.getString(R.string.widget_bot_config_open_app))
                }
            }
            else -> LazyColumn(modifier = Modifier.padding(top = 8.dp)) {
                items(bots, key = { it.id }) { bot ->
                    Text(
                        bot.name,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(bot) }.padding(vertical = 14.dp),
                    )
                }
            }
        }
    }
}
