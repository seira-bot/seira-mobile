package bot.seira.companion.ui.workflows

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.Routine
import bot.seira.companion.core.Workflow
import bot.seira.companion.core.WorkflowsState
import bot.seira.companion.ui.profile.ProfileNotice
import bot.seira.companion.ui.theme.Seira

/** The Workflows group of Automations. A computer without workflows for phones gets no group. */
internal fun LazyListScope.workflowGroup(
    state: WorkflowsState,
    routines: List<Routine>,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
) {
    if (!state.isOffered) return
    item(key = "workflows-header") {
        Text(
            text = stringResource(R.string.workflows_title),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Seira.colors.ink3,
            modifier = Modifier
                .padding(top = 28.dp, bottom = 6.dp)
                .semantics { heading() }
                .testTag("workflows-header"),
        )
    }
    when (state.problem) {
        WorkflowsState.Problem.REFUSED -> item(key = "workflows-refused") {
            ProfileNotice(stringResource(R.string.workflows_not_allowed), Modifier.testTag("workflows-not-allowed"))
        }
        WorkflowsState.Problem.FAILED -> item(key = "workflows-failed") {
            ProfileNotice(stringResource(R.string.workflows_load_failed), Modifier.testTag("workflows-failed"), retry = onRetry)
        }
        null -> Unit
    }
    if (state.isEmpty) {
        item(key = "workflows-empty") {
            Text(
                text = stringResource(R.string.workflows_empty),
                fontSize = 13.sp,
                color = Seira.colors.ink2,
                modifier = Modifier.testTag("workflows-empty"),
            )
        }
    }
    items(state.workflows.orEmpty(), key = { "workflow-${it.id}" }) { workflow ->
        HorizontalDivider(color = Seira.colors.hairline)
        WorkflowRow(workflow, usedByText(workflow, routines), onOpen = { onOpen(workflow.id) })
    }
}

@Composable
internal fun usedByText(workflow: Workflow, routines: List<Routine>): String {
    val names = workflow.routinesIn(routines).map { it.name }
    return when {
        workflow.builtIn != null -> stringResource(R.string.workflows_built_in)
        names.isEmpty() -> stringResource(R.string.workflows_unused)
        else -> stringResource(R.string.workflows_used_by, names.joinToString(", "))
    }
}

@Composable
private fun WorkflowRow(workflow: Workflow, subtitle: String, onOpen: () -> Unit) {
    val colors = Seira.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 8.dp)
            .testTag("workflow-row-${workflow.id}"),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = workflow.name,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(text = subtitle, fontSize = 12.5.sp, color = colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
