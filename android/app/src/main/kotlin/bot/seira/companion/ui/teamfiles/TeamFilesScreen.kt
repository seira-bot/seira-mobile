package bot.seira.companion.ui.teamfiles

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.TeamFile
import bot.seira.companion.core.TeamFilesResult
import bot.seira.companion.core.TeamFilesRules
import bot.seira.companion.ui.FilePreviewItem
import bot.seira.companion.ui.FilePreviewSheet
import bot.seira.companion.ui.FilePreviews
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.profile.CardDivider
import bot.seira.companion.ui.profile.ProfileGroup
import bot.seira.companion.ui.profile.ProfileLoading
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.profile.ProfileRow
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A Team Cloud's files: look through folders and open a file. Nothing here changes them. */
@Composable
internal fun TeamFilesScreen(onBack: () -> Unit) {
    val session = LocalCompanion.current.session
    val connection by session.connection.collectAsState()
    val runtime by session.runtimeEpoch.collectAsState()
    // The folder belongs to one computer: another computer starts at its top.
    var folderOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var folder by rememberSaveable { mutableStateOf("") }
    val computer = connection?.id

    // Listings, downloads and previews end with the runtime that served them.
    key(runtime) {
        ServedTeamFiles(
            path = if (folderOwner == computer) folder else "",
            onPath = {
                folderOwner = computer
                folder = it
            },
            onBack = onBack,
        )
    }
}

@Composable
private fun ServedTeamFiles(path: String, onPath: (String) -> Unit, onBack: () -> Unit) {
    val session = LocalCompanion.current.session
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableStateOf(0) }
    var result by remember(path) { mutableStateOf<TeamFilesResult?>(null) }
    var opening by remember(path) { mutableStateOf<String?>(null) }
    var openFailed by remember(path) { mutableStateOf(false) }
    var preview by remember { mutableStateOf<FilePreviewItem?>(null) }
    var download by remember { mutableStateOf<Job?>(null) }
    val previews = remember(context) { FilePreviews(context) }
    DisposableEffect(previews) {
        onDispose {
            download?.cancel()
            previews.invalidateCurrent()
        }
    }

    LaunchedEffect(path, attempt) {
        result = null
        result = session.loadTeamFiles(path)
    }

    // A file still on its way from the folder being left must not open over the next one.
    fun go(next: String) {
        previews.invalidateCurrent()
        download?.cancel()
        onPath(next)
    }

    fun open(file: TeamFile) {
        val generation = previews.beginRequest()
        download?.cancel()
        openFailed = false
        opening = file.name
        download = scope.launch {
            val fetched = session.downloadTeamFile(file.path)
            if (!previews.isCurrent(generation)) return@launch
            val item = try {
                fetched?.let { withContext(Dispatchers.IO) { previews.store(it, generation) } }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }
            if (!previews.isCurrent(generation)) return@launch
            opening = null
            openFailed = item == null
            preview = item
        }
    }

    BackHandler(enabled = path.isNotEmpty()) { go(TeamFilesRules.parent(path)) }

    TeamFilesBody(
        path = path,
        result = result,
        opening = opening,
        openFailed = openFailed,
        onRetry = { attempt++ },
        onFolder = { go(it.path) },
        onFile = ::open,
        onBack = { if (path.isEmpty()) onBack() else go(TeamFilesRules.parent(path)) },
    )

    preview?.let { item ->
        FilePreviewSheet(
            item = item,
            onDismiss = {
                preview = null
                scope.launch(Dispatchers.IO) { previews.dismiss(item) }
            },
            onShare = { previews.share(item) },
            onOpen = { previews.openWithSystem(item) },
        )
    }
}

@Composable
internal fun TeamFilesBody(
    path: String,
    result: TeamFilesResult?,
    opening: String?,
    openFailed: Boolean,
    onRetry: () -> Unit,
    onFolder: (TeamFile) -> Unit,
    onFile: (TeamFile) -> Unit,
    onBack: () -> Unit,
) {
    val colors = Seira.colors
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.app)
            .testTag("team-files-screen"),
    ) {
        PageTopBar(
            title = if (path.isEmpty()) stringResource(R.string.team_files_title) else path.substringAfterLast('/'),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (opening != null) {
                Text(stringResource(R.string.team_files_opening, opening), style = SeiraType.callout, color = colors.ink2)
            }
            if (openFailed) {
                Text(
                    stringResource(R.string.team_files_open_failed),
                    style = SeiraType.callout,
                    color = colors.danger,
                    modifier = Modifier.testTag("team-files-open-failed"),
                )
            }
            when (result) {
                null -> ProfileLoading()
                TeamFilesResult.Forbidden -> ProfileNotice(
                    text = stringResource(R.string.team_files_forbidden),
                    modifier = Modifier.testTag("team-files-forbidden"),
                )
                TeamFilesResult.Failed -> ProfileNotice(
                    text = stringResource(R.string.team_files_load_failed),
                    retry = onRetry,
                    modifier = Modifier.testTag("team-files-failed"),
                )
                is TeamFilesResult.Loaded -> {
                    val entries = TeamFilesRules.sorted(result.listing.entries)
                    if (entries.isEmpty()) {
                        ProfileNotice(
                            text = stringResource(R.string.team_files_empty),
                            modifier = Modifier.testTag("team-files-empty"),
                        )
                    } else {
                        ProfileGroup(title = null) {
                            entries.forEachIndexed { index, file ->
                                if (index > 0) CardDivider()
                                val openable = TeamFilesRules.openable(file)
                                ProfileRow(
                                    title = file.name,
                                    subtitle = when {
                                        file.isFolder -> stringResource(R.string.team_files_folder)
                                        openable -> Formatter.formatShortFileSize(context, file.size)
                                        else -> stringResource(R.string.team_files_too_large)
                                    },
                                    modifier = Modifier.testTag("team-file-${file.path}"),
                                    onClick = when {
                                        file.isFolder -> ({ onFolder(file) })
                                        openable -> ({ onFile(file) })
                                        else -> null
                                    },
                                    trailing = {
                                        Icon(
                                            imageVector = if (file.isFolder) SeiraIcons.Folder else SeiraIcons.File,
                                            contentDescription = null,
                                            tint = colors.ink3,
                                            modifier = Modifier.size(20.dp),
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
}
