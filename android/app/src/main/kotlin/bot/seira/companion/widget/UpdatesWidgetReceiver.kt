package bot.seira.companion.widget

import androidx.glance.appwidget.GlanceAppWidget

class UpdatesWidgetReceiver : SeiraWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UpdatesWidget()
}
