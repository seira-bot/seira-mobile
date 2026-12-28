package bot.seira.companion.ui.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Workflow
import bot.seira.companion.core.WorkflowStep
import bot.seira.companion.core.WorkflowStepKind
import bot.seira.companion.core.WorkflowWordsOutcome
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

/**
 * The text that a person types for one step. [seen] is what the step said when the person last had it in view, and
 * [isNewer] says that those words came while the person typed.
 */
internal data class WordsDraft(val stepId: String, val seen: String, val text: String, val isNewer: Boolean = false)

/** The texts that a person changes on one workflow page. A text stays until it is saved or the person drops it. */
internal class WordsEditor(initial: List<WordsDraft> = emptyList()) {
    var drafts: List<WordsDraft> by mutableStateOf(initial)
        private set
    val outcomes = mutableStateMapOf<String, WorkflowWordsOutcome>()
    var saving: String? by mutableStateOf(null)
        private set

    /** Whether leaving the page would lose something that the person typed. */
    val isUnsaved: Boolean get() = drafts.any { it.text != it.seen }

    fun draft(stepId: String): WordsDraft? = drafts.firstOrNull { it.stepId == stepId }

    fun open(step: WorkflowStep) {
        val words = step.words ?: return
        if (draft(step.id) == null) drafts = drafts + WordsDraft(step.id, seen = words, text = words)
    }

    fun type(stepId: String, text: String) = change(stepId) { it.copy(text = text) }

    fun clear() {
        drafts = emptyList()
        outcomes.clear()
    }

    fun close(stepId: String) {
        drafts = drafts.filter { it.stepId != stepId }
        outcomes -= stepId
    }

    /**
     * Sends the text of one step. [current] is the workflow on the page. [reload] reads it again and returns what the
     * page then shows, or null when the workflow is gone.
     */
    suspend fun save(
        stepId: String,
        current: Workflow,
        send: suspend (Workflow, Map<String, String>) -> WorkflowWordsOutcome,
        reload: suspend () -> Workflow?,
        onSaved: (Workflow) -> Unit,
    ) {
        val draft = draft(stepId) ?: return
        if (saving != null) return
        val words = current.graph.step(stepId)?.words ?: return
        if (words == draft.text) return close(stepId)
        if (words != draft.seen) return keep(stepId, words)
        saving = stepId
        try {
            outcomes -= stepId
            when (val outcome = send(current, mapOf(stepId to draft.text))) {
                is WorkflowWordsOutcome.Saved -> {
                    onSaved(outcome.workflow)
                    close(stepId)
                }
                WorkflowWordsOutcome.Changed -> {
                    val now = reload()?.graph?.step(stepId)?.words
                    // An earlier save landed and its answer got lost.
                    if (now == draft.text) close(stepId) else keep(stepId, now ?: draft.seen)
                }
                WorkflowWordsOutcome.Gone -> {
                    // A workflow that is still there was not what the 404 meant.
                    val isThere = reload()?.graph?.step(stepId)?.words != null
                    outcomes[stepId] = if (isThere) WorkflowWordsOutcome.Failed else outcome
                }
                else -> outcomes[stepId] = outcome
            }
        } finally {
            saving = null
        }
    }

    /** Keeps the person's text next to the newer words of the step. */
    private fun keep(stepId: String, words: String) {
        change(stepId) { it.copy(seen = words, isNewer = it.isNewer || words != it.seen) }
        outcomes[stepId] = WorkflowWordsOutcome.Changed
    }

    private fun change(stepId: String, edit: (WordsDraft) -> WordsDraft) {
        drafts = drafts.map { if (it.stepId == stepId) edit(it) else it }
    }

    companion object {
        val Saver: Saver<WordsEditor, Any> = listSaver(
            save = { editor -> editor.drafts.flatMap { listOf(it.stepId, it.seen, it.text, it.isNewer.toString()) } },
            restore = { saved ->
                WordsEditor(saved.chunked(4) { (stepId, seen, text, isNewer) -> WordsDraft(stepId, seen, text, isNewer.toBoolean()) })
            },
        )
    }
}

/**
 * The text field of one step. [step] is null when the page does not show the step, and [isGone] says that the computer
 * no longer has it. [canSave] is false on an older computer.
 */
@Composable
internal fun WordsField(
    editor: WordsEditor,
    draft: WordsDraft,
    step: WorkflowStep?,
    canSave: Boolean,
    isGone: Boolean = false,
    onSave: () -> Unit,
) {
    val colors = Seira.colors
    val saving = editor.saving == draft.stepId
    val tooLong = step != null && draft.text.isNotBlank() && !step.acceptsWords(draft.text)
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedTextField(
            value = draft.text,
            onValueChange = { editor.type(draft.stepId, it) },
            label = {
                Text(
                    stringResource(
                        when (step?.knownKind) {
                            WorkflowStepKind.BOT -> R.string.workflows_words_instruction
                            WorkflowStepKind.CHECK -> R.string.workflows_words_question
                            else -> R.string.workflows_words_text
                        },
                    ),
                )
            },
            readOnly = saving,
            isError = tooLong,
            minLines = 2,
            maxLines = 10,
            modifier = Modifier.fillMaxWidth().testTag("workflow-words-${draft.stepId}"),
        )
        val problem = if (tooLong) stringResource(R.string.workflows_words_too_long) else wordsNotice(editor.outcomes[draft.stepId], draft, step, isGone)
        problem?.let {
            Text(
                text = it,
                style = SeiraType.callout,
                color = colors.danger,
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("workflow-words-notice-${draft.stepId}"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { editor.close(draft.stepId) },
                enabled = !saving,
                modifier = Modifier.testTag("workflow-words-cancel-${draft.stepId}"),
            ) { Text(stringResource(R.string.mobile_cancel_77dfd213)) }
            if (step != null && canSave) {
                TextButton(
                    onClick = onSave,
                    enabled = editor.saving == null && step.acceptsWords(draft.text),
                    modifier = Modifier.testTag("workflow-words-save-${draft.stepId}"),
                ) { Text(stringResource(if (saving) R.string.change_look_saving else R.string.mobile_save_efc007a3)) }
            }
        }
    }
}

@Composable
private fun wordsNotice(outcome: WorkflowWordsOutcome?, draft: WordsDraft, step: WorkflowStep?, isGone: Boolean): String? = when {
    outcome == WorkflowWordsOutcome.Unsupported -> stringResource(R.string.workflows_words_update)
    isGone -> stringResource(R.string.workflows_words_step_gone)
    step == null -> null
    outcome is WorkflowWordsOutcome.Refused -> listOfNotNull(
        stringResource(R.string.workflows_words_refused),
        outcome.reason?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString("\n")
    outcome == WorkflowWordsOutcome.Failed -> stringResource(R.string.workflows_words_failed)
    outcome == WorkflowWordsOutcome.Changed || draft.isNewer -> listOfNotNull(
        stringResource(R.string.workflows_words_changed),
        // The row above shows all of a bot's instruction, and only the start of the other texts.
        draft.seen.takeIf { draft.isNewer && step.knownKind != WorkflowStepKind.BOT && it.isNotBlank() }
            ?.let { stringResource(R.string.workflows_words_now, it) },
    ).joinToString("\n")
    else -> null
}

/** Asks before the page closes with a text that is not saved. */
@Composable
internal fun DiscardWordsDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.workflows_words_discard_title)) },
        text = { Text(stringResource(R.string.workflows_words_discard_body)) },
        dismissButton = {
            TextButton(onClick = onKeep, modifier = Modifier.testTag("workflow-words-keep")) {
                Text(stringResource(R.string.workflows_words_keep))
            }
        },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.testTag("workflow-words-discard")) {
                Text(stringResource(R.string.workflows_words_discard), color = Seira.colors.danger)
            }
        },
    )
}
