package bot.seira.companion.ui.published

import android.content.ClipData
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.PublishedApp
import bot.seira.companion.core.PublishedAppDeleteRefusal
import bot.seira.companion.core.PublishedAppDeleteResult
import bot.seira.companion.core.PublishedAppsList
import bot.seira.companion.core.Room
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.profile.CardDivider
import bot.seira.companion.ui.profile.ProfileGroup
import bot.seira.companion.ui.profile.ProfileLoading
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.profile.ProfileRow
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import java.net.URI
import kotlinx.coroutines.launch

/** What the Estates (formerly Published apps) screen decides without drawing anything. */
internal object PublishedAppsRules {
    /** Online: no status, and an address to open. */
    fun online(app: PublishedApp): Boolean = app.status == null && app.url.isNotBlank()

    /** Only a plain https address leaves the app for the browser. */
    fun openable(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null
    }

    /**
     * Where the bot's chat about this app opens: the conversation it was
     * published in when the bot still has it, else the room that holds that
     * conversation, else the bot's own chat. Null when the bot is gone.
     */
    fun chatFor(app: PublishedApp, bots: List<Bot>, rooms: List<Room>): ChatTarget? {
        val bot = bots.firstOrNull { it.id == app.bot.id && app.bot.id.isNotEmpty() }
        val thread = app.threadId?.takeIf { it.isNotBlank() }
        if (bot != null && thread != null && (bot.threadId == thread || bot.tasks.orEmpty().any { it.threadId == thread })) {
            return ChatTarget.Bot(bot.id, thread)
        }
        val room = thread?.let { id -> rooms.firstOrNull { it.threadId == id || it.tasks.orEmpty().any { task -> task.threadId == id } } }
        if (room != null) return ChatTarget.Room(room.id, room.threadId)
        return bot?.let { ChatTarget.Bot(it.id, it.threadId) }
    }
}

/** Everything the person's bots put online, with a way to open, ask about or delete each. */
@Composable
internal fun PublishedAppsScreen(onBack: () -> Unit, onOpenChat: (ChatTarget) -> Unit) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    var list by remember { mutableStateOf<PublishedAppsList?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        failed = false
        val loaded = session.loadPublishedApps()
        if (loaded != null) list = loaded else failed = list == null
    }

    PublishedAppsBody(
        list = list,
        failed = failed,
        chatFor = { PublishedAppsRules.chatFor(it, state.bots, state.rooms) },
        onRetry = { attempt++ },
        onOpenChat = onOpenChat,
        onDelete = { app ->
            val result = session.deletePublishedApp(app.id)
            if (result is PublishedAppDeleteResult.Deleted) {
                list = list?.let { current -> current.copy(apps = current.apps.filterNot { it.id == app.id }) }
                attempt++
            }
            result
        },
        onBack = onBack,
    )
}

@Composable
internal fun PublishedAppsBody(
    list: PublishedAppsList?,
    failed: Boolean,
    chatFor: (PublishedApp) -> ChatTarget?,
    onRetry: () -> Unit,
    onOpenChat: (ChatTarget) -> Unit,
    onDelete: suspend (PublishedApp) -> PublishedAppDeleteResult,
    onBack: () -> Unit,
) {
    val colors = Seira.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.app)
            .testTag("published-apps-screen"),
    ) {
        PageTopBar(title = stringResource(R.string.published_apps_title), onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                list == null && failed -> ProfileNotice(
                    text = stringResource(R.string.published_apps_load_failed),
                    retry = onRetry,
                    modifier = Modifier.testTag("published-apps-failed"),
                )
                list == null -> ProfileLoading()
                else -> {
                    list.included?.let { included ->
                        Text(
                            text = stringResource(R.string.published_apps_included, included.used, included.max),
                            style = SeiraType.callout,
                            color = colors.ink2,
                            modifier = Modifier.testTag("published-apps-included"),
                        )
                    }
                    if (list.apps.isEmpty()) {
                        EmptyApps()
                    } else {
                        list.apps.forEach { app ->
                            key(app.id) {
                                PublishedAppCard(
                                    app = app,
                                    chat = chatFor(app),
                                    onOpenChat = onOpenChat,
                                    onDelete = onDelete,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyApps() {
    val colors = Seira.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 48.dp)
            .testTag("published-apps-empty"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.published_apps_empty_title),
            style = SeiraType.title3,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        Text(text = stringResource(R.string.published_apps_empty_body), style = SeiraType.body, color = colors.ink2)
    }
}

@Composable
private fun PublishedAppCard(
    app: PublishedApp,
    chat: ChatTarget?,
    onOpenChat: (ChatTarget) -> Unit,
    onDelete: suspend (PublishedApp) -> PublishedAppDeleteResult,
) {
    val colors = Seira.colors
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<PublishedAppDeleteResult.Refused?>(null) }
    var copied by remember { mutableStateOf(false) }
    val online = PublishedAppsRules.online(app)
    val canOpen = online && PublishedAppsRules.openable(app.url)
    val manageUrl = app.manageUrl?.takeIf(PublishedAppsRules::openable)
    val open: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }

    ProfileGroup(title = null, modifier = Modifier.testTag("published-app-${app.id}")) {
        AppHeader(app)
        if (canOpen) {
            CardDivider()
            ProfileRow(
                title = stringResource(R.string.published_apps_open),
                modifier = Modifier.testTag("published-app-open-${app.id}"),
                onClick = { open(app.url) },
            )
            CardDivider()
            ProfileRow(
                title = stringResource(if (copied) R.string.published_apps_copied else R.string.published_apps_copy_link),
                modifier = Modifier.testTag("published-app-copy-${app.id}"),
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(app.title, app.url)))
                        haptics.play(HapticCue.SELECT)
                        copied = true
                    }
                },
            )
        }
        if (chat != null) {
            CardDivider()
            ProfileRow(
                title = stringResource(R.string.published_apps_ask, app.bot.name),
                modifier = Modifier.testTag("published-app-ask-${app.id}"),
                onClick = { onOpenChat(chat) },
            )
        }
        if (manageUrl != null) {
            CardDivider()
            ProfileRow(
                title = stringResource(R.string.published_apps_manage),
                modifier = Modifier.testTag("published-app-manage-${app.id}"),
                onClick = { open(manageUrl) },
            )
        }
        if (app.canDelete) {
            CardDivider()
            ProfileRow(
                title = stringResource(R.string.published_apps_delete),
                titleColor = colors.danger,
                enabled = !deleting,
                modifier = Modifier.testTag("published-app-delete-${app.id}"),
                onClick = {
                    problem = null
                    confirming = true
                },
            )
        }
        problem?.let { refused ->
            Text(
                text = stringResource(refusalText(refused.reason)),
                style = SeiraType.callout,
                color = colors.danger,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("published-app-problem-${app.id}"),
            )
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { if (!deleting) confirming = false },
            title = { Text(stringResource(R.string.published_apps_delete_title, app.title)) },
            text = { Text(stringResource(R.string.published_apps_delete_body)) },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    modifier = Modifier.testTag("published-app-delete-confirm"),
                    onClick = {
                        deleting = true
                        scope.launch {
                            val result = try {
                                onDelete(app)
                            } finally {
                                deleting = false
                                confirming = false
                            }
                            problem = result as? PublishedAppDeleteResult.Refused
                        }
                    },
                ) { Text(stringResource(R.string.published_apps_delete), color = colors.danger) }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { confirming = false }) {
                    Text(stringResource(R.string.published_apps_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppHeader(app: PublishedApp) {
    val colors = Seira.colors
    val time = remember(app.publishedAt) {
        if (app.publishedAt > 0) {
            DateUtils.getRelativeTimeSpanString(
                app.publishedAt.toLong(),
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            ).toString()
        } else {
            null
        }
    }
    val facts = listOfNotNull(app.bot.name.takeIf { it.isNotBlank() }, time).joinToString(" · ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = app.title,
            style = SeiraType.headline,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (facts.isNotEmpty()) Text(text = facts, style = SeiraType.callout, color = colors.ink2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            sourceText(app.source)?.let { Pill(stringResource(it), danger = false) }
            val status = statusText(app.status)
            if (status != null) {
                Pill(stringResource(status), danger = true)
            } else {
                accessText(app.access)?.let { Pill(stringResource(it), danger = false) }
            }
        }
    }
}

@Composable
private fun Pill(text: String, danger: Boolean) {
    val colors = Seira.colors
    Text(
        text = text,
        style = SeiraType.caption,
        color = if (danger) colors.danger else colors.ink2,
        modifier = Modifier
            .background(colors.s2, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private fun sourceText(source: String): Int? = when (source) {
    "included" -> R.string.published_apps_source_included
    "netlify" -> R.string.published_apps_source_netlify
    "page" -> R.string.published_apps_source_page
    else -> null
}

private fun statusText(status: String?): Int? = when (status) {
    "taken_down" -> R.string.published_apps_status_taken_down
    "not_live" -> R.string.published_apps_status_not_live
    else -> null
}

private fun accessText(access: String): Int? = when (access) {
    "public" -> R.string.published_apps_access_public
    "netlify-team" -> R.string.published_apps_access_netlify_team
    "link" -> R.string.published_apps_access_link
    else -> null
}

private fun refusalText(reason: PublishedAppDeleteRefusal): Int = when (reason) {
    PublishedAppDeleteRefusal.FORBIDDEN -> R.string.published_apps_delete_forbidden
    PublishedAppDeleteRefusal.NO_TOKEN -> R.string.published_apps_delete_no_token
    PublishedAppDeleteRefusal.TOKEN_REFUSED -> R.string.published_apps_delete_token_refused
    PublishedAppDeleteRefusal.FAILED -> R.string.published_apps_delete_failed
}
