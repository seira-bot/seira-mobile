package bot.seira.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import bot.seira.companion.R
import bot.seira.companion.core.BugReview
import bot.seira.companion.core.BugReviewState
import bot.seira.companion.core.Message
import bot.seira.companion.core.Session
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun BugDraftCard(session: Session, threadId: String, message: Message) {
    val status by session.status.collectAsState()
    if (status !is Session.Status.Live) return
    val runtime by session.runtimeEpoch.collectAsState()
    val access by session.accessGeneration.collectAsState()
    val generation by session.reportContext.collectAsState()
    val review = remember(session, runtime, access, generation, threadId, message) {
        session.bugReview(threadId, message)
    } ?: return
    key(review) { BugDraftActions(review) }
}

@Composable
private fun BugDraftActions(review: BugReview) {
    DisposableEffect(review) { onDispose { review.close() } }
    LaunchedEffect(review) { review.identify() }
    val state by review.state.collectAsState()
    val scope = rememberCoroutineScope()
    when (val step = state) {
        BugReviewState.Hidden -> Unit
        BugReviewState.Loading -> Text(stringResource(R.string.mobile_loading_33ce4174))
        BugReviewState.Ready, BugReviewState.Failed -> Card {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.bug_draft_title), style = MaterialTheme.typography.titleSmall)
                if (step === BugReviewState.Failed) Text(stringResource(R.string.bug_draft_failed))
                TextButton(onClick = { scope.launch { review.review() } }) {
                    Text(stringResource(R.string.notification_action_review))
                }
            }
        }
        is BugReviewState.Result -> {
            val label = when (step.state) {
                "saved" -> R.string.bug_draft_saved
                "sent" -> R.string.bug_draft_sent
                "joined" -> R.string.bug_draft_joined
                "opened" -> R.string.bug_draft_opened
                else -> return
            }
            Text(stringResource(label) + (step.issue?.let { " #$it" } ?: ""))
        }
        is BugReviewState.Preview -> BugDraftDialog(step, review, scope)
    }
}

@Composable
private fun BugDraftDialog(preview: BugReviewState.Preview, review: BugReview, scope: CoroutineScope) {
    val context = LocalContext.current
    val browser = LocalConnectionPageOpener.current ?: { url: URI -> openConnectionPage(context, url) }
    val draft = preview.draft
    Dialog(
        onDismissRequest = { review.cancel(preview) },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.bug_draft_public), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.bug_draft_repository))
                draft.same?.let { existing ->
                    Text(stringResource(R.string.bug_draft_same) + (existing.issue?.let { " #$it" } ?: ""))
                    existing.title?.let { Text(it) }
                }
                Text(draft.title, style = MaterialTheme.typography.titleMedium)
                Text(draft.description)
                Text(stringResource(R.string.bug_draft_diagnostics), style = MaterialTheme.typography.titleSmall)
                val included = draft.included
                Text(stringResource(R.string.bug_draft_summary, included.version, included.platform, included.activity))
                included.model?.let { Text(it) }
                Text(draft.diagnostics)
                preview.form?.let { form ->
                    Text(stringResource(R.string.bug_draft_form), style = MaterialTheme.typography.titleSmall)
                    form.fields.forEach { (name, value) ->
                        Text(name, style = MaterialTheme.typography.labelMedium)
                        Text(value)
                    }
                }
                Button(onClick = {
                    scope.launch {
                        if (draft.direct) review.send(preview) else review.openForm(preview, browser)
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (draft.direct) R.string.bug_draft_send else R.string.bug_draft_open))
                }
                TextButton(onClick = { scope.launch { review.dismiss(preview) } }) {
                    Text(stringResource(R.string.mobile_dismiss_70afe9ef))
                }
                TextButton(onClick = { review.cancel(preview) }) {
                    Text(stringResource(R.string.mobile_a11y_close))
                }
            }
        }
    }
}
