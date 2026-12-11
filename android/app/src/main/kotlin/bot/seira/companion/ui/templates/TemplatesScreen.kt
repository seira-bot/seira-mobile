package bot.seira.companion.ui.templates

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.TeamCatalog
import bot.seira.companion.core.TeamCatalogEntry
import bot.seira.companion.core.TeamImportResult
import bot.seira.companion.core.TemplatePreview
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.profile.CardDivider
import bot.seira.companion.ui.profile.ProfileGroup
import bot.seira.companion.ui.profile.ProfileLoading
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.profile.ProfileRow
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.InkPillButton
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What the Templates screen decides without drawing anything. */
internal object TemplatesRules {
    /** As desktop's search: the name, summary, category, skills and apps, case ignored. */
    fun matches(entry: TeamCatalogEntry, shownName: String, shownSummary: String, search: String): Boolean {
        val needle = search.trim().lowercase()
        if (needle.isEmpty()) return true
        return listOf(shownName, shownSummary, entry.name, entry.summary, entry.category, entry.skills.joinToString(" "), entry.requires.apps.joinToString(" "))
            .joinToString(" ")
            .lowercase()
            .contains(needle)
    }

    /** Where to go after adding: the first bot that is not hidden, as desktop selects it. */
    fun firstChat(result: TeamImportResult): ChatTarget? =
        result.bots.firstOrNull { it.hidden != true }?.let { ChatTarget.Bot(it.id, it.threadId) }
}

/** Desktop's own words for its built-in templates, by the English name the catalog sends. */
private val CATALOG_COPY: Map<String, Triple<Int, Int, Int>> = mapOf(
    "seo growth team" to Triple(R.string.templates_catalog_seo_name, R.string.templates_catalog_seo_summary, R.string.templates_catalog_seo_outcome),
    "engineering team" to Triple(R.string.templates_catalog_engineering_name, R.string.templates_catalog_engineering_summary, R.string.templates_catalog_engineering_outcome),
    "100x marketing team" to Triple(R.string.templates_catalog_marketing_name, R.string.templates_catalog_marketing_summary, R.string.templates_catalog_marketing_outcome),
    "reddit lead miner" to Triple(R.string.templates_catalog_reddit_name, R.string.templates_catalog_reddit_summary, R.string.templates_catalog_reddit_outcome),
    "competitor watch" to Triple(R.string.templates_catalog_competitor_name, R.string.templates_catalog_competitor_summary, R.string.templates_catalog_competitor_outcome),
    "inbox follow-up" to Triple(R.string.templates_catalog_inbox_name, R.string.templates_catalog_inbox_summary, R.string.templates_catalog_inbox_outcome),
)

private data class Shown(val name: String, val summary: String, val outcome: String?)

@Composable
private fun shown(entry: TeamCatalogEntry): Shown {
    val copy = CATALOG_COPY[entry.name.trim().lowercase()] ?: return Shown(entry.name, entry.summary, entry.outcome)
    return Shown(
        stringResource(copy.first),
        stringResource(copy.second),
        entry.outcome?.let { stringResource(copy.third) },
    )
}

private data class Picked(val entry: TeamCatalogEntry, val manifest: JsonObject, val preview: TemplatePreview?)

/** The community templates, and a template's details with Add team. */
@Composable
internal fun TemplatesScreen(onBack: () -> Unit, onOpenChat: (ChatTarget) -> Unit) {
    val session = LocalCompanion.current.session
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<TeamCatalog?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var loadingSlug by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Picked?>(null) }
    var adding by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        failed = false
        val loaded = session.loadTeamCatalog()
        if (loaded != null) catalog = loaded else failed = catalog == null
    }

    BackHandler(enabled = picked != null && !adding) {
        picked = null
        error = null
    }

    val current = picked
    if (current == null) {
        TemplatesListBody(
            catalog = catalog,
            failed = failed,
            loadingSlug = loadingSlug,
            error = error,
            onRetry = { attempt++ },
            onLoad = { entry ->
                if (loadingSlug == null) {
                    loadingSlug = entry.slug
                    error = null
                    scope.launch {
                        try {
                            val manifest = session.loadLibraryTeam(entry.slug)
                            picked = Picked(entry, manifest, TemplatePreview.of(manifest))
                        } catch (cause: Throwable) {
                            if (cause is CancellationException) throw cause
                            error = cause.message ?: ""
                        } finally {
                            loadingSlug = null
                        }
                    }
                }
            },
            onBack = onBack,
        )
    } else {
        val addedOne = stringResource(R.string.templates_added_one)
        TemplateDetailsBody(
            entry = current.entry,
            preview = current.preview,
            adding = adding,
            error = error,
            onAdd = {
                adding = true
                error = null
                scope.launch {
                    try {
                        val result = session.addTemplate(current.manifest)
                        haptics.play(HapticCue.SUCCESS)
                        val count = result.bots.size
                        val text = buildString {
                            append(
                                when {
                                    count == 0 && result.presets.isNotEmpty() -> context.getString(R.string.templates_presets_added, result.presets.size)
                                    count == 1 -> addedOne
                                    else -> context.getString(R.string.templates_added_many, count)
                                },
                            )
                            if (result.connections.isNotEmpty()) {
                                append(" · ").append(context.getString(R.string.templates_connections_to_finish, result.connections.size))
                            }
                        }
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                        val chat = TemplatesRules.firstChat(result)
                        if (chat != null) onOpenChat(chat) else onBack()
                    } catch (cause: Throwable) {
                        if (cause is CancellationException) throw cause
                        error = cause.message ?: ""
                    } finally {
                        adding = false
                    }
                }
            },
            onBack = {
                if (!adding) {
                    picked = null
                    error = null
                }
            },
        )
    }
}

@Composable
internal fun TemplatesListBody(
    catalog: TeamCatalog?,
    failed: Boolean,
    loadingSlug: String?,
    error: String?,
    onRetry: () -> Unit,
    onLoad: (TeamCatalogEntry) -> Unit,
    onBack: () -> Unit,
) {
    val colors = Seira.colors
    var search by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.app)
            .testTag("templates-screen"),
    ) {
        PageTopBar(title = stringResource(R.string.templates_title), onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text = stringResource(R.string.templates_subtitle), style = SeiraType.callout, color = colors.ink2)
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.templates_search)) },
                modifier = Modifier.fillMaxWidth().testTag("templates-search"),
            )
            if (error != null) ErrorText(error)
            when {
                catalog == null && failed -> ProfileNotice(
                    text = stringResource(R.string.templates_load_failed),
                    retry = onRetry,
                    modifier = Modifier.testTag("templates-failed"),
                )
                catalog == null -> ProfileLoading()
                else -> {
                    val rows = catalog.teams.map { it to shown(it) }
                        .filter { (entry, copy) -> TemplatesRules.matches(entry, copy.name, copy.summary, search) }
                    ProfileGroup(
                        title = stringResource(if (search.isBlank()) R.string.templates_community else R.string.templates_search_results),
                    ) {
                        if (rows.isEmpty()) {
                            ProfileNotice(
                                text = stringResource(R.string.templates_none_found) + " " + stringResource(R.string.templates_try_different_search),
                                modifier = Modifier.testTag("templates-empty"),
                            )
                        }
                        rows.forEachIndexed { index, (entry, copy) ->
                            if (index > 0) CardDivider()
                            val facts = buildList {
                                add(stringResource(R.string.templates_bot_count, entry.members))
                                add(stringResource(R.string.templates_playbook_count, entry.skills.size))
                                if (entry.requires.apps.isNotEmpty()) add(entry.requires.apps.joinToString(", "))
                            }.joinToString(" · ")
                            ProfileRow(
                                title = copy.name,
                                subtitle = (copy.outcome ?: copy.summary) + "\n" + facts,
                                enabled = loadingSlug == null,
                                modifier = Modifier.testTag("template-${entry.slug}"),
                                onClick = { onLoad(entry) },
                                trailing = {
                                    Text(
                                        text = stringResource(if (loadingSlug == entry.slug) R.string.templates_loading_short else R.string.templates_load),
                                        style = SeiraType.callout,
                                        color = colors.accent,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TemplateDetailsBody(
    entry: TeamCatalogEntry,
    preview: TemplatePreview?,
    adding: Boolean,
    error: String?,
    onAdd: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = Seira.colors
    val copy = shown(entry)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.app)
            .testTag("template-details"),
    ) {
        PageTopBar(title = preview?.name ?: copy.name, onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val summary = preview?.summary ?: copy.summary
            if (summary.isNotBlank()) Text(text = summary, style = SeiraType.body, color = colors.ink2)
            if (preview == null) {
                ProfileGroup(title = null) {
                    ProfileRow(
                        title = stringResource(R.string.templates_bot_count, entry.members),
                        subtitle = listOfNotNull(
                            stringResource(R.string.templates_playbook_count, entry.skills.size),
                            entry.requires.apps.takeIf { it.isNotEmpty() }?.joinToString(", "),
                        ).joinToString(" · "),
                    )
                }
            } else {
                ProfileGroup(title = null, modifier = Modifier.testTag("template-bots")) {
                    preview.bots.forEachIndexed { index, bot ->
                        if (index > 0) CardDivider()
                        ProfileRow(
                            title = if (bot.lead) "${bot.name} · ${stringResource(R.string.templates_lead)}" else bot.name,
                            subtitle = bot.title,
                        )
                    }
                }
                val withInstructions = preview.bots.filter { it.instructions != null }
                Section(R.string.templates_row_instructions, withInstructions.size, "template-instructions") {
                    withInstructions.forEachIndexed { index, bot ->
                        if (index > 0) CardDivider()
                        ProfileRow(title = bot.name, subtitle = bot.instructions)
                    }
                }
                Section(R.string.templates_row_skills, preview.skills.size, "template-skills") {
                    preview.skills.forEachIndexed { index, skill ->
                        if (index > 0) CardDivider()
                        ProfileRow(title = skill.name, subtitle = skill.detail)
                    }
                }
                Section(R.string.templates_row_routines, preview.routines.size, "template-routines") {
                    preview.routines.forEachIndexed { index, routine ->
                        if (index > 0) CardDivider()
                        ProfileRow(title = "${routine.name} · ${routine.bot}", subtitle = routine.prompt.ifBlank { null })
                    }
                }
                Section(R.string.templates_row_apps, preview.apps.size, "template-apps") {
                    preview.apps.forEachIndexed { index, app ->
                        if (index > 0) CardDivider()
                        ProfileRow(title = app.name, subtitle = app.detail)
                    }
                }
                Section(R.string.templates_row_group_chats, preview.groupChats.size, "template-group-chats") {
                    preview.groupChats.forEachIndexed { index, room ->
                        if (index > 0) CardDivider()
                        ProfileRow(title = room.name, subtitle = room.members.joinToString(", "))
                    }
                }
                preview.brief?.let { brief ->
                    Section(R.string.templates_row_brief, 1, "template-brief") { ProfileRow(title = brief) }
                }
            }
            Text(text = stringResource(R.string.templates_arrives), style = SeiraType.caption, color = colors.ink3)
            if (error != null) ErrorText(error)
            InkPillButton(
                text = stringResource(if (adding) R.string.templates_importing else R.string.templates_add_team),
                enabled = !adding,
                modifier = Modifier.fillMaxWidth().testTag("template-add"),
                onClick = onAdd,
            )
        }
    }
}

@Composable
private fun Section(title: Int, count: Int, tag: String, content: @Composable ColumnScope.() -> Unit) {
    if (count == 0) return
    ProfileGroup(title = stringResource(title), modifier = Modifier.testTag(tag), content = content)
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        style = SeiraType.callout,
        color = Seira.colors.danger,
        modifier = Modifier.testTag("templates-error"),
    )
}
