package bot.seira.companion.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import bot.seira.companion.core.Bot
import bot.seira.companion.core.ContextAction
import bot.seira.companion.core.ContextReport
import bot.seira.companion.core.ContextTarget
import bot.seira.companion.core.Message
import bot.seira.companion.core.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun rememberCompactPhase(target: ContextTarget) =
    remember(target) { mutableStateOf(CompactPhase.IDLE) }

@Composable
internal fun ContextPanel(
    session: Session,
    binding: Session.AccessBinding,
    bot: Bot,
    messages: List<Message>,
    meter: ContextMeter,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit,
) {
    val epoch by session.runtimeEpoch.collectAsState()
    val access by session.accessGeneration.collectAsState()
    val status by session.status.collectAsState()
    if (epoch != binding.runtime.epoch || access != binding.access || !session.isServing(binding)) {
        LaunchedEffect(binding) { onDismiss() }
        return
    }
    val target = remember(bot.id, bot.threadId, bot.busy, messages) {
        ContextTarget.from(bot.id, bot.threadId, bot.busy == true, messages)
    }
    val live = status == Session.Status.Live
    var report by remember(binding, target, live) { mutableStateOf<ContextReport?>(null) }
    var phase by rememberCompactPhase(target)
    var freshPending by remember { mutableStateOf(false) }
    var freshFailed by remember(target) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(binding, target, live) {
        if (live) report = session.contextReport(binding, target)
    }

    fun perform(action: ContextAction) {
        if (freshPending || phase == CompactPhase.WORKING || phase == CompactPhase.DONE) return
        val leafId = report?.leafId
        if (action == ContextAction.START_FRESH && !target.confirmsLeaf(leafId)) return
        freshPending = action == ContextAction.START_FRESH
        phase = if (freshPending) CompactPhase.IDLE else CompactPhase.WORKING
        freshFailed = false
        scope.launch {
            val accepted = session.performContextAction(binding, target, action, leafId)
            if (!session.isServing(binding)) return@launch
            if (!accepted) {
                if (freshPending) {
                    freshFailed = true
                    freshPending = false
                } else {
                    phase = CompactPhase.FAILED
                }
                return@launch
            }
            onSuccess()
            if (action == ContextAction.COMPACT) {
                phase = CompactPhase.DONE
                delay(900)
            }
            onDismiss()
        }
    }

    val measured = report?.breakdown?.let { details ->
        details.percent?.let { ContextMeter(it, details.tokens, details.window) }
    }
    ContextSheet(
        meter = if (target.compacted) null else measured ?: meter,
        phase = phase,
        canCompact = live && target.canCompact,
        onCompact = { perform(ContextAction.COMPACT) },
        onDismiss = onDismiss,
        busy = target.busy,
        report = report,
        canStartFresh = live && target.confirmsLeaf(report?.leafId),
        freshPending = freshPending,
        freshFailed = freshFailed,
        onStartFresh = { perform(ContextAction.START_FRESH) },
    )
}
