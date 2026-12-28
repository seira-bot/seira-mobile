package bot.seira.companion.ui.workflows

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Routine
import bot.seira.companion.core.Workflow
import bot.seira.companion.core.WorkflowGraph
import bot.seira.companion.core.WorkflowRead
import bot.seira.companion.core.WorkflowRun
import bot.seira.companion.core.WorkflowStep
import bot.seira.companion.core.WorkflowStepKind
import bot.seira.companion.core.WorkflowWords
import bot.seira.companion.core.WorkflowWordsOutcome
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.home.PageTopBar
import bot.seira.companion.ui.profile.CardDivider
import bot.seira.companion.ui.profile.ProfileGroup
import bot.seira.companion.ui.profile.ProfileLoading
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.profile.ProfileRow
import bot.seira.companion.ui.theme.Seira
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How often an open page reads a run that still works. */
internal const val ACTIVE_RUN_REFRESH_MS = 5_000L

/** One workflow: its steps, whose words a phone may change, the routines that run it, and its runs. */
@Composable
internal fun WorkflowScreen(workflowId: String, onBack: () -> Unit, onOpenRun: (String) -> Unit) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    var workflow by remember(workflowId) { mutableStateOf<WorkflowRead<Workflow>?>(null) }
    var runs by remember(workflowId) { mutableStateOf<WorkflowRead<List<WorkflowRun>>?>(null) }
    var routines by remember(workflowId) { mutableStateOf<List<Routine>?>(null) }
    var routinesFailed by remember(workflowId) { mutableStateOf(false) }
    var starting by remember(workflowId) { mutableStateOf(false) }
    var startFailed by remember(workflowId) { mutableStateOf(false) }

    val editor = rememberSaveable(workflowId, saver = WordsEditor.Saver) { WordsEditor() }
    // Null until the computer told its version. An unknown version offers the change: the save tells.
    var canChangeWords by remember(workflowId) { mutableStateOf<Boolean?>(null) }
    var leaving by remember(workflowId) { mutableStateOf<(() -> Unit)?>(null) }
    // A read that started before a save must not bring the old words back.
    val order = remember(workflowId) { ReadOrder() }

    suspend fun reloadWorkflow(): Workflow? {
        val number = order.start()
        val read = session.loadWorkflow(workflowId)
        if (order.finish(number)) workflow = read.orLast(workflow)
        return (workflow as? WorkflowRead.Found)?.value
    }

    suspend fun reload() {
        reloadWorkflow()
        canChangeWords = WorkflowWords.supportedBy(session.computerVersion()) ?: canChangeWords ?: true
        runs = session.loadWorkflowRuns(workflowId).orLast(runs)
        val read = session.workflowRoutines()
        routines = read ?: routines
        routinesFailed = read == null
    }
    LaunchedEffect(workflowId) { reload() }

    val working = (runs as? WorkflowRead.Found)?.value.orEmpty().any { it.isActive }
    LaunchedEffect(workflowId, working) {
        while (working) {
            delay(ACTIVE_RUN_REFRESH_MS)
            runs = session.loadWorkflowRuns(workflowId).orLast(runs)
        }
    }

    fun leave(action: () -> Unit) {
        if (editor.isUnsaved) leaving = action else action()
    }
    BackHandler(enabled = editor.isUnsaved) { leave(onBack) }
    leaving?.let { action ->
        DiscardWordsDialog(
            onKeep = { leaving = null },
            onDiscard = {
                leaving = null
                action()
            },
        )
    }

    val found = (workflow as? WorkflowRead.Found)?.value
    WorkflowPage(
        title = found?.name ?: stringResource(R.string.workflows_title),
        tag = "workflow-screen",
        onBack = { leave(onBack) },
        onRefresh = { reload() },
    ) {
        if (found == null) {
            WorkflowReadNotice(workflow, gone = R.string.workflows_gone, failed = R.string.workflows_load_failed) {
                scope.launch { reload() }
            }
            if (workflow == WorkflowRead.Gone || workflow == WorkflowRead.Refused) LeftoverWords(editor, editor.drafts)
            return@WorkflowPage
        }
        val botName: (String) -> String? = { state.bot(it)?.name }
        StartGroup(
            workflow = found,
            routines = routines?.let(found::routinesIn),
            routinesFailed = routinesFailed,
            enabled = !starting,
            failed = startFailed,
            onRetry = { scope.launch { reload() } },
            onRun = { routine ->
                starting = true
                scope.launch {
                    startFailed = session.runRoutine(routine) == null
                    runs = session.loadWorkflowRuns(workflowId).orLast(runs)
                    starting = false
                }
            },
        )
        ProfileGroup(
            title = stringResource(R.string.workflows_steps),
            note = stringResource(R.string.workflows_words_note).takeIf { canChangeWords == true },
        ) {
            val shown = found.graph.ordered + found.graph.notes
            shown.forEachIndexed { index, step ->
                if (index > 0) CardDivider()
                ProfileRow(
                    title = stepTitle(step, botName),
                    subtitle = stepDetail(step, found.graph, botName),
                    modifier = Modifier.testTag("workflow-step-${step.id}"),
                    trailing = if (canChangeWords == true && step.words != null && editor.draft(step.id) == null) {
                        {
                            TextButton(
                                onClick = { editor.open(step) },
                                modifier = Modifier.testTag("workflow-words-edit-${step.id}"),
                            ) { Text(stringResource(R.string.mobile_edit_5301648d)) }
                        }
                    } else {
                        null
                    },
                )
                val draft = editor.draft(step.id)
                if (draft != null && step.words != null) {
                    WordsField(editor, draft, step, canSave = canChangeWords != false) {
                        scope.launch {
                            editor.save(
                                stepId = step.id,
                                current = found,
                                send = { read, texts ->
                                    session.changeWorkflowWords(read, texts).also {
                                        if (it == WorkflowWordsOutcome.Unsupported) canChangeWords = false
                                    }
                                },
                                reload = { reloadWorkflow() },
                                onSaved = {
                                    order.finish(order.start())
                                    workflow = WorkflowRead.Found(it)
                                },
                            )
                        }
                    }
                }
            }
        }
        LeftoverWords(editor, editor.drafts.filter { found.graph.step(it.stepId)?.words == null })
        ProfileGroup(title = stringResource(R.string.workflows_runs)) {
            val list = (runs as? WorkflowRead.Found)?.value
            when {
                list == null -> WorkflowReadNotice(runs, gone = R.string.workflows_gone, failed = R.string.workflows_runs_load_failed) {
                    scope.launch { reload() }
                }
                list.isEmpty() -> ProfileNotice(stringResource(R.string.workflows_no_runs), Modifier.testTag("workflow-no-runs"))
                else -> list.forEachIndexed { index, run ->
                    if (index > 0) CardDivider()
                    ProfileRow(
                        title = timeText(run.createdAt),
                        subtitle = runStatusText(run, found.graph, botName),
                        onClick = { leave { onOpenRun(run.runId) } },
                        modifier = Modifier.testTag("workflow-run-${run.runId}"),
                    )
                }
            }
        }
    }
}

/** Lets an answer count only when no later one did. */
private class ReadOrder {
    private var started = 0
    private var finished = 0

    fun start(): Int = ++started

    fun finish(number: Int): Boolean = (number > finished).also { if (it) finished = number }
}

/** Texts for steps that are no longer there, so that the person can still copy them. */
@Composable
private fun LeftoverWords(editor: WordsEditor, drafts: List<WordsDraft>) {
    if (drafts.isEmpty()) return
    ProfileGroup(title = null) {
        drafts.forEach { draft ->
            Spacer(Modifier.height(12.dp))
            WordsField(editor, draft, step = null, canSave = false, onSave = {})
        }
    }
}

/** A failed read keeps what the page shows. A page that lost its workflow or its permission does not. */
internal fun <T> WorkflowRead<T>.orLast(last: WorkflowRead<T>?): WorkflowRead<T> =
    if (this == WorkflowRead.Failed && last is WorkflowRead.Found) last else this

/** A phone starts a workflow through a routine that runs it, as the computer does. [routines] is null before the first answer. */
@Composable
private fun StartGroup(
    workflow: Workflow,
    routines: List<Routine>?,
    routinesFailed: Boolean,
    enabled: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onRun: (Routine) -> Unit,
) {
    ProfileGroup(title = null) {
        when {
            workflow.builtIn != null && routines.isNullOrEmpty() -> ProfileNotice(usedByText(workflow, emptyList()))
            routines == null && routinesFailed -> ProfileNotice(
                stringResource(R.string.workflows_routines_load_failed),
                Modifier.testTag("workflow-routines-failed"),
                retry = onRetry,
            )
            routines == null -> ProfileLoading()
            routines.isEmpty() -> ProfileNotice(usedByText(workflow, routines), Modifier.testTag("workflow-unused"))
        }
        routines.orEmpty().forEachIndexed { index, routine ->
            if (index > 0) CardDivider()
            ProfileRow(title = routine.name) {
                TextButton(
                    onClick = { onRun(routine) },
                    enabled = enabled,
                    modifier = Modifier.testTag("workflow-start-${routine.id}"),
                ) {
                    Text(stringResource(R.string.mobile_run_now_2af00e23))
                }
            }
        }
        if (failed) ProfileNotice(stringResource(R.string.workflows_again_failed), Modifier.testTag("workflow-start-failed"))
    }
}

/** What a step does and where its Yes and No go. */
@Composable
private fun stepDetail(step: WorkflowStep, graph: WorkflowGraph, botName: (String) -> String?): String {
    val lines = mutableListOf(stringResource(WorkflowRules.kind(step)))
    if (step.knownKind == WorkflowStepKind.BOT) {
        step.instruction?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
    }
    for (connection in graph.connections) {
        if (connection.from != step.id) continue
        val next = graph.step(connection.to) ?: continue
        val branch = when (connection.branch) {
            "yes" -> stringResource(R.string.workflows_branch_yes)
            "no" -> stringResource(R.string.workflows_branch_no)
            else -> continue
        }
        lines += "$branch → ${stepTitle(next, botName)}"
    }
    return lines.joinToString("\n")
}

/** The frame both workflow pages share: a title, and a list that a pull reads again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkflowPage(
    title: String,
    tag: String,
    onBack: () -> Unit,
    onRefresh: suspend () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().background(Seira.colors.app).imePadding().testTag(tag)) {
        PageTopBar(title = title, onBack = onBack)
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    onRefresh()
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

/** What a page shows while it has nothing: a spinner, or why there is nothing. */
@Composable
internal fun WorkflowReadNotice(read: WorkflowRead<*>?, gone: Int, failed: Int, onRetry: () -> Unit) {
    when (read) {
        null, is WorkflowRead.Found -> ProfileLoading()
        WorkflowRead.Gone -> ProfileNotice(stringResource(gone), Modifier.testTag("workflow-gone"))
        WorkflowRead.Refused -> ProfileNotice(stringResource(R.string.workflows_not_allowed), Modifier.testTag("workflow-refused"))
        WorkflowRead.Failed -> ProfileNotice(stringResource(failed), Modifier.testTag("workflow-failed"), retry = onRetry)
    }
}
