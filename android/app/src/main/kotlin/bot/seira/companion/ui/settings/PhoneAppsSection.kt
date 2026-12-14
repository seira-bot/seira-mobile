package bot.seira.companion.ui.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import bot.seira.companion.R
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderAlert
import bot.seira.companion.phoneapps.PhoneApps
import bot.seira.companion.ui.CompanionEnvironment
import bot.seira.companion.ui.DesignRow
import bot.seira.companion.ui.SwitchRow
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import java.text.DateFormat
import java.util.Date

/** The phone's own apps that bots may use. Each one is off until the person turns it on here. */
@Composable
internal fun PhoneAppsSection(apps: PhoneApps, environment: CompanionEnvironment) {
    val state by apps.state.collectAsState()
    val saved by apps.savedReminders.collectAsState()
    val context = LocalContext.current
    var showingSaved by remember { mutableStateOf(false) }
    LifecycleResumeEffect(apps) {
        apps.refresh()
        onPauseOrDispose {}
    }
    val computer = state.computer ?: return
    val open = saved.filter { it.open }.sortedWith(compareBy(nullsLast()) { it.due })

    GroupTitle(stringResource(R.string.phone_apps_title))
    GroupCard {
        SwitchRow(
            title = stringResource(R.string.phone_apps_calendar),
            subtitle = stringResource(R.string.phone_apps_calendar_body),
            icon = SeiraIcons.Calendar,
            checked = state.calendarWanted,
            onToggle = {
                val turnOn = !state.calendarWanted
                apps.setCalendar(computer.id, turnOn)
                if (turnOn && !state.calendarGranted) askForCalendar(context, apps, environment)
            },
        )
        if (state.calendarWanted && !state.calendarGranted) {
            AccessRow(R.string.phone_apps_calendar_access) { askForCalendar(context, apps, environment) }
        }
        RowDivider()
        SwitchRow(
            title = stringResource(R.string.phone_apps_reminders),
            subtitle = stringResource(R.string.phone_apps_reminders_body),
            icon = SeiraIcons.Clock,
            checked = state.remindersWanted,
            onToggle = {
                val turnOn = !state.remindersWanted
                apps.setReminders(computer.id, turnOn)
                if (turnOn && !state.notificationsOn) environment.notifications.act()
            },
        )
        if (state.remindersWanted && !state.notificationsOn) {
            AccessRow(R.string.phone_apps_notifications_access) { environment.notifications.act() }
        }
        if (state.reminders && !state.exactAlarms) {
            RowDivider()
            DesignRow(
                title = stringResource(R.string.phone_apps_exact),
                subtitle = stringResource(R.string.phone_apps_exact_body),
                minHeight = 64.dp,
                onClick = { openSpecialAccess(context, Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) },
                trailing = { Chevron() },
            )
        }
        if (state.reminders && !state.fullScreenCalls) {
            RowDivider()
            DesignRow(
                title = stringResource(R.string.phone_call_full_screen),
                subtitle = stringResource(R.string.phone_call_full_screen_body),
                minHeight = 64.dp,
                onClick = { openSpecialAccess(context, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) },
                trailing = { Chevron() },
            )
        }
        if (open.isNotEmpty()) {
            RowDivider()
            DesignRow(
                title = stringResource(R.string.phone_apps_upcoming),
                onClick = { showingSaved = true },
                trailing = { ValueWithChevron(open.size.toString()) },
            )
        }
    }
    GroupNote(stringResource(R.string.phone_apps_computer, computer.name))
    GroupNote(stringResource(R.string.phone_apps_note))

    if (showingSaved && open.isNotEmpty()) {
        SavedRemindersSheet(open, onDelete = { apps.deleteReminder(it.id) }, onDismiss = { showingSaved = false })
    }
}

/** The choice of the person stays on while Android blocks the app, so this says why bots cannot use it. */
@Composable
private fun AccessRow(@StringRes title: Int, onClick: () -> Unit) {
    RowDivider()
    DesignRow(
        title = stringResource(title),
        subtitle = stringResource(R.string.phone_apps_access_body),
        minHeight = 64.dp,
        onClick = onClick,
        trailing = { Chevron() },
    )
}

@Composable
private fun SavedRemindersSheet(reminders: List<PhoneReminder>, onDelete: (PhoneReminder) -> Unit, onDismiss: () -> Unit) {
    val times = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    SettingsSheet(title = stringResource(R.string.phone_apps_upcoming), onDismiss = onDismiss, tag = "phone-reminders-sheet") {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            reminders.forEach { reminder ->
                val kind = stringResource(
                    when (reminder.alert) {
                        ReminderAlert.ALARM -> R.string.phone_apps_alarm
                        ReminderAlert.CALL -> R.string.phone_call_kind
                        ReminderAlert.NOTIFICATION -> R.string.phone_apps_reminder
                    },
                )
                DesignRow(
                    title = reminder.title,
                    subtitle = listOfNotNull(kind, reminder.due?.let { times.format(Date(it)) }).joinToString(" · "),
                    minHeight = 64.dp,
                    trailing = {
                        IconButton(onClick = { onDelete(reminder) }) {
                            Icon(
                                SeiraIcons.X,
                                contentDescription = stringResource(R.string.phone_apps_delete, reminder.title),
                                tint = Seira.colors.ink3,
                            )
                        }
                    },
                )
            }
        }
    }
}

private fun askForCalendar(context: Context, apps: PhoneApps, environment: CompanionEnvironment) {
    val activity = context as? Activity
    val systemStillAsks = apps.takeCalendarQuestion() ||
        (activity != null && PhoneApps.CALENDAR_PERMISSIONS.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) })
    if (systemStillAsks) environment.requestPermissions(PhoneApps.CALENDAR_PERMISSIONS) else environment.openAppSettings()
}

private fun openSpecialAccess(context: Context, action: String) {
    val intent = Intent(action, Uri.fromParts("package", context.packageName, null))
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
    }
}
