package bot.seira.companion.ui

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.PairedPhones
import bot.seira.companion.core.PairedPhonesResult
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira
import java.util.Locale

/**
 * The phones that are paired with the computer and the ways in that are on, to read only: the computer pairs and
 * removes phones. It shows in Advanced mode. The answer lives in this page alone and goes away with it.
 */
@Composable
internal fun PhoneDevicesScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    val bound = connection
    if (!advanced || bound == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.phone_devices_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(bound.id) {
                LoadedPhones(session, live = status == Session.Status.Live, seesEveryPhone = bound.canAdminister)
            }
        }
    }
}

@Composable
private fun LoadedPhones(session: Session, live: Boolean, seesEveryPhone: Boolean) {
    var loaded by remember { mutableStateOf<PairedPhonesResult?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt, live) {
        val known = loaded
        if (known !is PairedPhonesResult.Phones) loaded = null
        val result = session.loadPairedPhones()
        // A phone that lost its connection keeps the list while the page is open. A computer that is connected and
        // refuses or fails takes it away: this pairing may have ended.
        if (live || result is PairedPhonesResult.Phones || known !is PairedPhonesResult.Phones) loaded = result
    }

    when (val result = loaded) {
        PairedPhonesResult.NotAvailable -> Text(
            stringResource(R.string.phone_devices_not_sent),
            color = Seira.colors.ink2,
            modifier = Modifier.padding(top = 8.dp),
        )
        else -> {
            GroupNote(stringResource(R.string.phone_devices_note))
            when (result) {
                is PairedPhonesResult.Phones -> PhoneGroups(result.list, seesEveryPhone)
                PairedPhonesResult.Failed -> Column(
                    modifier = Modifier.padding(top = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.phone_devices_load_failed), color = Seira.colors.ink2)
                    PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
                }
                else -> Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
            }
        }
    }
}

@Composable
private fun PhoneGroups(list: PairedPhones, seesEveryPhone: Boolean) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val now = remember(list) { System.currentTimeMillis() }
    val thisPhone = stringResource(R.string.phone_devices_this_phone)
    ReadOnlySettingsGroup(
        stringResource(R.string.phone_devices_paired),
        list.phones.map { phone ->
            val seen = phone.lastSeenAt?.let {
                stringResource(R.string.phone_devices_last_seen, timeAgo(it, now, locale))
            }
            val parts = listOfNotNull(thisPhone.takeIf { phone.isThisPhone }, seen)
            ReadOnlySetting(phone.name, parts.joinToString(" · ").ifEmpty { null })
        },
    )
    if (!seesEveryPhone && list.phones.size == 1) GroupNote(stringResource(R.string.phone_devices_only_self))
    val ways = list.ways ?: return
    val wifi = stringResource(R.string.pair_kind_same_wifi)
    val anywhere = stringResource(R.string.phone_devices_anywhere)
    ReadOnlySettingsGroup(
        stringResource(R.string.phone_devices_ways),
        listOfNotNull(
            ways.sameWifi?.let { ReadOnlySetting(wifi, onOff(it)) },
            ways.anywhere?.let { ReadOnlySetting(anywhere, onOff(it)) },
        ),
    )
}

@Composable
private fun onOff(on: Boolean): String =
    stringResource(if (on) R.string.desktop_settings_on else R.string.desktop_settings_off)

/**
 * "now", "5 minutes ago", "2 hours ago" or "3 days ago" in [locale]. A computer whose clock runs ahead can send a time
 * that is still to come here, which is "now".
 */
internal fun timeAgo(at: Long, now: Long, locale: Locale): String {
    val formatter = RelativeDateTimeFormatter.getInstance(locale)
    val minutes = (now - at) / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> formatter.format(Direction.PLAIN, AbsoluteUnit.NOW)
        hours < 1 -> formatter.format(minutes.toDouble(), Direction.LAST, RelativeUnit.MINUTES)
        days < 1 -> formatter.format(hours.toDouble(), Direction.LAST, RelativeUnit.HOURS)
        else -> formatter.format(days.toDouble(), Direction.LAST, RelativeUnit.DAYS)
    }
}
