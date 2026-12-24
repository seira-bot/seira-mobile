package bot.seira.companion.ui.workflows

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import bot.seira.companion.R
import bot.seira.companion.core.WorkflowGraph
import bot.seira.companion.core.WorkflowRun
import bot.seira.companion.core.WorkflowRunStatus
import bot.seira.companion.core.WorkflowStep
import bot.seira.companion.core.WorkflowStepKind
import bot.seira.companion.core.WorkflowStepRun
import bot.seira.companion.core.WorkflowStepStatus
import bot.seira.companion.ui.theme.Seira
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** What the workflow screens decide without drawing anything. */
internal object WorkflowRules {
    private const val TITLE_CHARS = 60

    /** The longest that one run may take. The computer stops it then (`ROUTINE_GOAL_RUN_LIMIT_MINUTES`). */
    const val RUN_LIMIT_HOURS = 12

    fun shortened(text: String): String =
        text.trim().lineSequence().firstOrNull().orEmpty().let { if (it.length > TITLE_CHARS) it.take(TITLE_CHARS).trimEnd() + "…" else it }

    /** Whole days or hours when the wait is one, else minutes. */
    fun duration(minutes: Int): Pair<Int, MeasureUnit> = when {
        minutes > 0 && minutes % 1_440 == 0 -> minutes / 1_440 to MeasureUnit.DAY
        minutes > 0 && minutes % 60 == 0 -> minutes / 60 to MeasureUnit.HOUR
        else -> minutes to MeasureUnit.MINUTE
    }

    fun durationText(minutes: Int, locale: Locale): String {
        val (amount, unit) = duration(minutes)
        return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).format(Measure(amount, unit))
    }

    /** How long a step took, in whole minutes and at least one, or null while it has no end. */
    fun tookMinutes(run: WorkflowStepRun): Int? {
        val started = run.startedAt ?: return null
        val finished = run.finishedAt ?: return null
        return max(1, ((finished - started) / 60_000).roundToInt())
    }

    @StringRes
    fun operator(wire: String?): Int? = when (wire) {
        "eq" -> R.string.workflows_rule_eq
        "ne" -> R.string.workflows_rule_ne
        "gt" -> R.string.workflows_rule_gt
        "gte" -> R.string.workflows_rule_gte
        "lt" -> R.string.workflows_rule_lt
        "lte" -> R.string.workflows_rule_lte
        "contains" -> R.string.workflows_rule_contains
        "exists" -> R.string.workflows_rule_exists
        "missing" -> R.string.workflows_rule_missing
        else -> null
    }

    @StringRes
    fun kind(step: WorkflowStep): Int = when (step.knownKind) {
        WorkflowStepKind.INPUT -> R.string.workflows_kind_input
        WorkflowStepKind.RULE -> R.string.workflows_kind_rule
        WorkflowStepKind.BOT -> R.string.workflows_kind_bot
        WorkflowStepKind.CHECK -> R.string.workflows_kind_check
        WorkflowStepKind.WAIT -> R.string.workflows_kind_wait
        WorkflowStepKind.POST -> R.string.workflows_kind_post
        WorkflowStepKind.NOTE -> R.string.workflows_kind_note
        null -> R.string.workflows_kind_unknown
    }
}

@Composable
private fun locale(): Locale = LocalConfiguration.current.locales[0]

@Composable
internal fun durationText(minutes: Int): String = WorkflowRules.durationText(minutes, locale())

@Composable
internal fun timeText(millis: Double): String = DateUtils.formatDateTime(
    LocalContext.current,
    millis.toLong(),
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
)

@Composable
private fun botTitle(botId: String?, botName: (String) -> String?): String = when {
    botId == WorkflowStep.RUN_BOT -> stringResource(R.string.workflows_run_bot)
    else -> botId?.let(botName) ?: stringResource(R.string.workflows_step_no_bot)
}

/** The one line that names a step, as the computer writes it. */
@Composable
internal fun stepTitle(step: WorkflowStep, botName: (String) -> String?): String = when (step.knownKind) {
    WorkflowStepKind.INPUT -> step.botId?.let(botName) ?: stringResource(R.string.workflows_kind_input)
    WorkflowStepKind.RULE -> {
        val operator = WorkflowRules.operator(step.operator)?.let { stringResource(it) }
        val field = step.field?.takeIf { it.isNotBlank() }
        if (field == null || operator == null) {
            stringResource(R.string.workflows_kind_rule)
        } else {
            listOfNotNull(field, operator, step.valueText).joinToString(" ").trim()
        }
    }
    WorkflowStepKind.BOT -> botTitle(step.botId, botName)
    WorkflowStepKind.CHECK ->
        WorkflowRules.shortened(step.question.orEmpty()).ifEmpty { stringResource(R.string.workflows_step_no_question) }
    WorkflowStepKind.WAIT -> stringResource(R.string.workflows_step_wait_title, durationText(step.minutes ?: 0))
    WorkflowStepKind.POST -> when (step.destination) {
        "board" -> stringResource(R.string.workflows_post_board)
        "spending" -> stringResource(R.string.workflows_post_spending)
        else -> WorkflowRules.shortened(step.text.orEmpty()).ifEmpty { stringResource(R.string.workflows_step_post_title) }
    }
    WorkflowStepKind.NOTE ->
        WorkflowRules.shortened(step.text.orEmpty()).ifEmpty { stringResource(R.string.workflows_step_empty_note) }
    null -> stringResource(R.string.workflows_kind_unknown)
}

@Composable
internal fun runStatusText(run: WorkflowRun, graph: WorkflowGraph?, botName: (String) -> String?): String? =
    when (run.knownStatus) {
        WorkflowRunStatus.ACTIVE -> graph?.step(run.currentStepId)
            ?.let { stringResource(R.string.workflows_run_working_on, stepTitle(it, botName)) }
            ?: stringResource(R.string.workflows_status_running)
        WorkflowRunStatus.COMPLETED -> stringResource(R.string.workflows_status_done)
        WorkflowRunStatus.FAILED -> graph?.step(run.failedStepId)
            ?.let { stringResource(R.string.workflows_run_failed_at, stepTitle(it, botName)) }
            ?: stringResource(R.string.workflows_status_failed)
        WorkflowRunStatus.STOPPED -> stringResource(R.string.workflows_run_stopped)
        null -> null
    }

@Composable
internal fun runStatusColor(run: WorkflowRun): Color = when (run.knownStatus) {
    WorkflowRunStatus.COMPLETED -> Seira.colors.success
    WorkflowRunStatus.FAILED -> Seira.colors.danger
    else -> Seira.colors.ink3
}

/** Null for a status this build does not know. */
@Composable
internal fun stepStatusText(run: WorkflowRun, step: WorkflowStep, botName: (String) -> String?): String? {
    val stepRun = run.stepRun(step.id)
        ?: return stringResource(if (run.isActive) R.string.workflows_status_not_started else R.string.workflows_status_not_run)
    if (stepRun.carried) return stringResource(R.string.workflows_status_carried)
    val resumeAt = stepRun.resumeAt
    return when (stepRun.knownStatus) {
        WorkflowStepStatus.WAITING -> when {
            stepRun.waitingFor == "time" && resumeAt != null -> stringResource(R.string.workflows_status_wait_time, timeText(resumeAt))
            stepRun.waitingFor == "bot" ->
                stringResource(R.string.workflows_status_wait_bot, botTitle(stepRun.botId ?: step.botId, botName))
            stepRun.waitingFor == "person" -> stringResource(R.string.workflows_status_wait_person)
            else -> stringResource(R.string.workflows_status_running)
        }
        WorkflowStepStatus.RUNNING -> stringResource(R.string.workflows_status_running)
        WorkflowStepStatus.DONE -> {
            val decides = step.knownKind == WorkflowStepKind.CHECK || step.knownKind == WorkflowStepKind.RULE
            stringResource(
                when {
                    decides && stepRun.answer == "yes" -> R.string.workflows_status_yes
                    decides && stepRun.answer == "no" -> R.string.workflows_status_no
                    else -> R.string.workflows_status_done
                },
            )
        }
        WorkflowStepStatus.FAILED -> stringResource(
            if (stepRun.errorCode == "delivery_failed") R.string.workflows_delivery_failed else R.string.workflows_status_failed,
        )
        WorkflowStepStatus.SKIPPED -> stringResource(R.string.workflows_status_skipped)
        WorkflowStepStatus.NOT_RUN -> stringResource(R.string.workflows_status_not_run)
        null -> null
    }
}

/** What went wrong in the reader's language, or the computer's own words for a reason this build does not know. */
@Composable
internal fun stepErrorText(stepRun: WorkflowStepRun, botName: (String) -> String?): String? {
    val bot = botTitle(stepRun.botId, botName)
    return when (stepRun.errorCode) {
        "delivery_failed" -> stringResource(R.string.workflows_error_delivery)
        "bot_missing" -> stringResource(R.string.workflows_error_bot_missing)
        "bot_busy_too_long" -> stringResource(R.string.workflows_error_bot_busy, bot)
        "turn_failed" -> stringResource(R.string.workflows_error_turn_failed, bot)
        "needs_person" -> stringResource(R.string.workflows_error_needs_person, bot)
        "check_unclear" -> stringResource(R.string.workflows_error_check_unclear)
        "restart_cut" -> stringResource(R.string.workflows_error_restart_cut)
        "run_stopped" -> stringResource(R.string.workflows_error_run_stopped)
        "run_limit" -> stringResource(R.string.workflows_error_run_limit, WorkflowRules.RUN_LIMIT_HOURS)
        else -> stepRun.error?.trim()?.takeIf { it.isNotEmpty() }
    }
}
