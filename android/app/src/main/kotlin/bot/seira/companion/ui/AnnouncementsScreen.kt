package bot.seira.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Announcement
import bot.seira.companion.core.AnnouncementKind
import bot.seira.companion.core.AnnouncementRules
import bot.seira.companion.core.AnnouncementsResult
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupCard
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal enum class AnnouncementsRow { HIDDEN, READ, UNREAD }

@Composable
private fun appLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

/** Whether Settings shows the Announcements row for the connected computer, and whether a card is unread. */
@Composable
internal fun announcementsRow(shown: Boolean): AnnouncementsRow {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val readAt by environment.chatPreferences.announcementsReadAt.collectAsState()
    val language = appLocale().toLanguageTag()
    var loaded by remember { mutableStateOf<Pair<String, AnnouncementsResult>?>(null) }
    val connectionId = connection?.id
    LaunchedEffect(connectionId, status, shown, language) {
        if (!shown || connectionId == null || status != Session.Status.Live) return@LaunchedEffect
        val result = session.loadAnnouncements(language)
        val known = loaded?.takeIf { it.first == connectionId && it.second != AnnouncementsResult.NotAvailable }
        if (result != AnnouncementsResult.Failed || known == null) loaded = connectionId to result
    }
    val result = loaded?.takeIf { shown && it.first == connectionId }?.second
    return when (result) {
        null, AnnouncementsResult.NotAvailable -> AnnouncementsRow.HIDDEN
        AnnouncementsResult.Failed -> AnnouncementsRow.READ
        is AnnouncementsResult.Cards ->
            if (AnnouncementRules.hasUnread(result.cards, readAt[connectionId])) AnnouncementsRow.UNREAD else AnnouncementsRow.READ
    }
}

@Composable
internal fun UnreadAnnouncementsDot() {
    val label = stringResource(R.string.announcements_new)
    Box(
        Modifier
            .size(8.dp)
            .background(Seira.colors.accent, CircleShape)
            .semantics { contentDescription = label },
    )
}

/** What Seira announced, newest first. Looking at the loaded page marks its cards as read on this phone. */
@Composable
internal fun AnnouncementsScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val locale = appLocale()
    var cards by remember { mutableStateOf<List<Announcement>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt, locale) {
        failed = false
        val connectionId = session.connection.value?.id
        when (val result = session.loadAnnouncements(locale.toLanguageTag())) {
            is AnnouncementsResult.Cards -> {
                cards = result.cards
                connectionId?.let {
                    environment.chatPreferences.setAnnouncementsReadAt(
                        it, AnnouncementRules.readMark(result.cards, System.currentTimeMillis()),
                    )
                }
            }
            AnnouncementsResult.NotAvailable -> onBack()
            AnnouncementsResult.Failed -> failed = true
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.announcements_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val current = cards
            when {
                failed -> {
                    Text(stringResource(R.string.announcements_load_failed), color = Seira.colors.ink2)
                    PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
                }
                current == null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
                current.isEmpty() -> Text(stringResource(R.string.announcements_empty), color = Seira.colors.ink2)
            }
            current?.forEach { AnnouncementCardView(it, locale) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnnouncementCardView(card: Announcement, locale: Locale, zone: ZoneId = ZoneId.systemDefault()) {
    val colors = Seira.colors
    val context = LocalContext.current
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(zone)
        .format(Instant.ofEpochMilli(card.at))
    val icon = when (card.kind) {
        AnnouncementKind.SPONSOR -> SeiraIcons.Sparkles
        AnnouncementKind.PRODUCT -> SeiraIcons.Bell
        AnnouncementKind.TIP -> SeiraIcons.Lightbulb
    }
    GroupCard {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = colors.ink2, modifier = Modifier.size(18.dp))
                Text(listOfNotNull(card.label, date).joinToString(" · "), style = SeiraType.callout, color = colors.ink2)
            }
            Text(card.title, style = SeiraType.headline, color = colors.ink)
            Text(card.body, style = SeiraType.body, color = colors.ink)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                card.links.forEach { link -> PageActionPill(text = link.label, onClick = { openLink(context, link.url) }) }
            }
        }
    }
}
