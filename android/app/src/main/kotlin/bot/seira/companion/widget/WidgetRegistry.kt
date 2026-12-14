package bot.seira.companion.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Every Seira home screen widget, so one call redraws them all. */
object WidgetRegistry {
    private val changes = MutableStateFlow(0L)

    internal fun installationsChanged() = changes.update { it + 1 }

    internal fun installed(context: Context): Flow<Boolean> = changes.map {
        try {
            val manager = AppWidgetManager.getInstance(context)
            listOf(
                UpdatesWidgetReceiver::class.java, NeedsYouWidgetReceiver::class.java,
                CrewWidgetReceiver::class.java, BotWidgetReceiver::class.java,
                TalkWidgetReceiver::class.java, TodayWidgetReceiver::class.java,
                QuickTaskWidgetReceiver::class.java, RoutinesWidgetReceiver::class.java,
            ).any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
        } catch (_: RuntimeException) {
            true
        }
    }.distinctUntilChanged()

    internal fun all(): List<GlanceAppWidget> = listOf(
        UpdatesWidget(),
        NeedsYouWidget(),
        CrewWidget(),
        BotWidget(),
        TalkWidget(),
        TodayWidget(),
        QuickTaskWidget(),
        RoutinesWidget(),
    )

    suspend fun updateAll(context: Context) {
        WidgetRefresh.refreshAll(context, all())
    }
}

abstract class SeiraWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRegistry.installationsChanged()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRegistry.installationsChanged()
    }
}
