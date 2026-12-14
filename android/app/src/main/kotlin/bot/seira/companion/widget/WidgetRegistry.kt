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

enum class WidgetDemand { TILE, BASIC, UPDATES }

/** Every Seira home screen widget, so one call redraws them all. */
object WidgetRegistry {
    private val changes = MutableStateFlow(0L)

    internal fun installationsChanged() = changes.update { it + 1 }

    internal fun installed(context: Context): Flow<WidgetDemand> = changes.map {
        try {
            val manager = AppWidgetManager.getInstance(context)
            fun present(type: Class<out SeiraWidgetReceiver>) =
                manager.getAppWidgetIds(ComponentName(context, type)).isNotEmpty()
            when {
                present(UpdatesWidgetReceiver::class.java) || present(NeedsYouWidgetReceiver::class.java) ||
                    present(CrewWidgetReceiver::class.java) || present(BotWidgetReceiver::class.java) ||
                    present(TodayWidgetReceiver::class.java) -> WidgetDemand.UPDATES
                present(TalkWidgetReceiver::class.java) || present(QuickTaskWidgetReceiver::class.java) ||
                    present(RoutinesWidgetReceiver::class.java) -> WidgetDemand.BASIC
                else -> WidgetDemand.TILE
            }
        } catch (_: RuntimeException) {
            WidgetDemand.UPDATES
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
