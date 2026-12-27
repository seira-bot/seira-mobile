package bot.seira.companion.ui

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
import bot.seira.companion.core.PeoplePlaces
import bot.seira.companion.core.PeopleResult
import bot.seira.companion.core.PeopleState
import bot.seira.companion.core.PeopleSummary
import bot.seira.companion.core.PersonEntry
import bot.seira.companion.core.PersonRole
import bot.seira.companion.core.Session
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.settings.GroupNote
import bot.seira.companion.ui.settings.PageActionPill
import bot.seira.companion.ui.settings.ReadOnlySetting
import bot.seira.companion.ui.settings.ReadOnlySettingsGroup
import bot.seira.companion.ui.theme.Seira
import java.util.Locale

/**
 * Whether Settings shows the People row for the connected computer: not on a place that only its owner uses. It keeps
 * this one fact and nothing else of the answer.
 */
@Composable
internal fun peopleRow(asks: Boolean): Boolean {
    val session = LocalCompanion.current.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    var known by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val connectionId = connection?.id
    val live = status == Session.Status.Live
    LaunchedEffect(connectionId, live, asks) {
        if (!asks || connectionId == null || !live) return@LaunchedEffect
        val result = session.loadPeople()
        if (result == PeopleResult.Failed && known?.first == connectionId) return@LaunchedEffect
        known = connectionId to !(result is PeopleResult.People && result.summary.state.isForOnePerson)
    }
    return asks && known?.takeIf { it.first == connectionId }?.second == true
}

/**
 * Who can sign in to the computer, to read only: the computer invites, changes and removes people. Only an owner or an
 * admin has it, and only in Advanced mode. The answer lives in this page alone and goes away with it.
 */
@Composable
internal fun PeopleScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    if (!advanced || connection?.canAdminister != true) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app)) {
        PageTopBar(title = stringResource(R.string.people_title), onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            key(connection?.id) { LoadedPeople(session, live = status == Session.Status.Live) }
        }
    }
}

@Composable
private fun LoadedPeople(session: Session, live: Boolean) {
    var loaded by remember { mutableStateOf<PeopleResult?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt, live) {
        val known = loaded
        if (known !is PeopleResult.People) loaded = null
        val result = session.loadPeople()
        // A phone that lost its connection keeps the list while the page is open. A computer that is connected and
        // refuses or fails takes it away: this pairing may have lost its rights.
        if (live || result is PeopleResult.People || known !is PeopleResult.People) loaded = result
    }

    when (val result = loaded) {
        is PeopleResult.People -> PeopleGroups(result.summary)
        PeopleResult.NotAvailable -> Text(
            stringResource(R.string.people_not_sent),
            color = Seira.colors.ink2,
            modifier = Modifier.padding(top = 8.dp),
        )
        PeopleResult.Failed -> Column(
            modifier = Modifier.padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.people_load_failed), color = Seira.colors.ink2)
            PageActionPill(text = stringResource(R.string.home2_try_again), onClick = { attempt++ })
        }
        null -> Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        }
    }
}

@Composable
private fun PeopleGroups(summary: PeopleSummary) {
    val managed = summary.state == PeopleState.ManagedElsewhere
    when (summary.state) {
        PeopleState.NotShared, PeopleState.MyCloud -> {
            GroupNote(stringResource(R.string.people_only_you))
            return
        }
        PeopleState.TeamCloud -> {
            GroupNote(stringResource(R.string.people_team_cloud))
            return
        }
        PeopleState.ManagedElsewhere -> GroupNote(stringResource(R.string.people_managed))
        PeopleState.Listed -> GroupNote(stringResource(R.string.people_note))
    }
    if (summary.people.isEmpty()) {
        GroupNote(stringResource(if (managed) R.string.people_nobody_signed_in else R.string.people_empty))
    }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val now = remember(summary) { System.currentTimeMillis() }
    ReadOnlySettingsGroup(
        stringResource(if (managed) R.string.people_signed_in else R.string.people_listed),
        summary.people.map { person ->
            val title = person.domain?.let { stringResource(R.string.people_everyone_at, it) } ?: person.entry
            ReadOnlySetting(title, details(person, now, locale).joinToString(" · ").ifEmpty { null })
        },
    )
    summary.places?.let { places ->
        ReadOnlySettingsGroup(
            stringResource(R.string.people_plan),
            listOf(ReadOnlySetting(stringResource(R.string.people_places), placesText(places))),
        )
    }
}

@Composable
private fun details(person: PersonEntry, now: Long, locale: Locale): List<String> {
    val role = when (person.role) {
        PersonRole.Admin -> stringResource(R.string.people_admin)
        PersonRole.Member -> stringResource(R.string.people_user)
        null -> null
    }
    if (person.domain != null) return listOfNotNull(role)
    val devices = person.devices
    return listOfNotNull(
        role,
        person.via?.let { stringResource(R.string.people_joined_through, it) },
        person.lastSeenAt?.let { stringResource(R.string.phone_devices_last_seen, timeAgo(it, now, locale)) },
        when {
            devices == null -> null
            devices == 0 -> stringResource(R.string.people_no_device)
            else -> stringResource(R.string.people_devices, devices)
        },
    )
}

@Composable
private fun placesText(places: PeoplePlaces): String {
    val limit = places.limit ?: return stringResource(R.string.people_places_no_limit, places.used)
    return stringResource(R.string.people_places_of, places.used, limit)
}
