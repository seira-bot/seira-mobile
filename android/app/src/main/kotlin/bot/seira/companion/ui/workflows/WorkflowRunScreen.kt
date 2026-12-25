package bot.seira.companion.ui.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Chat
import bot.seira.companion.core.NotificationTarget
import bot.seira.companion.core.WorkflowAgainOutcome
import bot.seira.companion.core.WorkflowRead
import bot.seira.companion.core.WorkflowRun
import bot.seira.companion.core.WorkflowStep
import bot.seira.companion.core.WorkflowStepKind
import bot.seira.companion.core.WorkflowStepStatus
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.profile.ProfileCard
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One run of a workflow: what each step did, and a way to run a failed step again. */
@Composable
internal fun WorkflowRunScreen(runId: String, onBack: () -> Unit, onOpenChat: (Chat) -> Unit) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    var read by remember(runId) { mutableStateOf<WorkflowRead<WorkflowRun>?>(null) }
    var again by remember(runId) { mutableStateOf<Pair<String, WorkflowAgainOutcome>?>(null) }
    var starting by remember(runId) { mutableStateOf(false) }

    suspend fun reload() {
        read = session.loadWorkflowRun(runId).orLast(read)
    }
    LaunchedEffect(runId) { reload() }

    val run = (read as? WorkflowRead.Found)?.value
    LaunchedEffect(runId, run?.isActive) {
        while (run?.isActive == true) {
            delay(ACTIVE_RUN_REFRESH_MS)
            reload()
        }
    }

    WorkflowPage(
        title = run?.workflowName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.workflows_title),
        tag = "workflow-run-screen",
        onBack = onBack,
        onRefresh = { reload() },
    ) {
        if (run == null) {
            WorkflowReadNotice(read, gone = R.string.workflows_run_gone, failed = R.string.workflows_run_load_failed) {
                scope.launch { reload() }
            }
            return@WorkflowPage
        }
        val botName: (String) -> String? = { state.bot(it)?.name }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            runStatusText(run, run.graph, botName)?.let {
                Text(text = it, style = SeiraType.bodyMedium, color = runStatusColor(run), modifier = Modifier.testTag("workflow-run-status"))
            }
            Text(
                text = stringResource(R.string.workflows_run_started, timeText(run.createdAt)),
                style = SeiraType.callout,
                color = Seira.colors.ink3,
            )
        }
        Text(
            text = stringResource(R.string.workflows_steps),
            style = SeiraType.headline,
            color = Seira.colors.ink2,
            modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
        )
        run.graph?.ordered.orEmpty().filter { it.knownKind != WorkflowStepKind.NOTE }.forEach { step ->
            StepCard(
                run = run,
                step = step,
                botName = botName,
                again = again?.takeIf { it.first == step.id }?.second,
                // One start per page: the new run is in the list of runs.
                canStart = !starting && again?.second !is WorkflowAgainOutcome.Started,
                onAgain = {
                    starting = true
                    scope.launch {
                        again = step.id to session.runWorkflowStepAgain(run.runId, step.id)
                        starting = false
                    }
                },
                onOpenThread = { target -> scope.launch { session.openNotification(target)?.let(onOpenChat) } },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepCard(
    run: WorkflowRun,
    step: WorkflowStep,
    botName: (String) -> String?,
    again: WorkflowAgainOutcome?,
    canStart: Boolean,
    onAgain: () -> Unit,
    onOpenThread: (NotificationTarget) -> Unit,
) {
    val colors = Seira.colors
    val stepRun = run.stepRun(step.id)
    val failed = stepRun?.knownStatus == WorkflowStepStatus.FAILED
    val title = stepTitle(step, botName)
    ProfileCard(modifier = Modifier.testTag("workflow-run-step-${step.id}")) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = title, style = SeiraType.bodyMedium, color = colors.ink)
            stepStatusText(run, step, botName)?.let {
                Text(text = it, style = SeiraType.callout, color = if (failed) colors.danger else colors.ink3)
            }
            if (stepRun != null) {
                WorkflowRules.tookMinutes(stepRun)?.takeIf { !stepRun.carried }?.let {
                    Text(
                        text = stringResource(R.string.workflows_result_took, durationText(it)),
                        style = SeiraType.callout,
                        color = colors.ink3,
                    )
                }
                if (failed) {
                    stepErrorText(stepRun, botName)?.let { Text(text = it, style = SeiraType.body, color = colors.ink) }
                }
                stepRun.output?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    SelectionContainer { Text(text = it, style = SeiraType.body, color = colors.ink) }
                }
                if (stepRun.outputClipped) {
                    Text(text = stringResource(R.string.workflows_result_in_chat), style = SeiraType.callout, color = colors.ink3)
                }
            }
            againText(again, title)?.let {
                Text(
                    text = it,
                    style = SeiraType.callout,
                    color = if (again is WorkflowAgainOutcome.Started) colors.success else colors.danger,
                    modifier = Modifier.testTag("workflow-again-result"),
                )
            }
            val target = NotificationTarget.from(stepRun?.botId, stepRun?.threadId)
            val retry = run.canRunAgain(step.id) && again !is WorkflowAgainOutcome.Started
            if (target != null || retry) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (retry) {
                        TextButton(onClick = onAgain, enabled = canStart, modifier = Modifier.testTag("workflow-again-${step.id}")) {
                            Text(stringResource(R.string.workflows_again))
                        }
                    }
                    if (target != null) {
                        TextButton(onClick = { onOpenThread(target) }, modifier = Modifier.testTag("workflow-chat-${step.id}")) {
                            Text(stringResource(R.string.workflows_result_open_chat))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun againText(outcome: WorkflowAgainOutcome?, step: String): String? = when (outcome) {
    null -> null
    is WorkflowAgainOutcome.Started -> stringResource(R.string.workflows_again_started, step)
    is WorkflowAgainOutcome.Conflict -> listOfNotNull(
        stringResource(R.string.workflows_again_conflict),
        outcome.reason?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString("\n")
    WorkflowAgainOutcome.Gone -> stringResource(R.string.workflows_again_gone)
    WorkflowAgainOutcome.Refused -> stringResource(R.string.workflows_again_refused)
    WorkflowAgainOutcome.Failed -> stringResource(R.string.workflows_again_failed)
}
