package bot.seira.companion.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A list that leaves out an entry this build cannot read, and refuses anything that is not a list. */
class ReadableListSerializer<T>(private val element: KSerializer<T>) : KSerializer<List<T>> {
    private val list = ListSerializer(element)
    override val descriptor: SerialDescriptor = list.descriptor

    override fun deserialize(decoder: Decoder): List<T> {
        val input = decoder as? JsonDecoder ?: throw SerializationException("This list can only be decoded from JSON")
        val entries = input.decodeJsonElement() as? JsonArray ?: throw SerializationException("A list was expected")
        return entries.mapNotNull { runCatching { input.json.decodeFromJsonElement(element, it) }.getOrNull() }
    }

    override fun serialize(encoder: Encoder, value: List<T>) = list.serialize(encoder, value)
}

enum class WorkflowStepKind(val wire: String) {
    INPUT("input"),
    RULE("rule"),
    BOT("bot"),
    CHECK("check"),
    WAIT("wait"),
    POST("post"),
    NOTE("note"),
}

/** One step of a workflow. Which of the optional fields is set depends on [kind]. */
@Serializable
data class WorkflowStep(
    val id: String,
    /** The kind as the computer wrote it. [knownKind] is null for one this build does not know. */
    val kind: String,
    val botId: String? = null,
    val instruction: String? = null,
    val question: String? = null,
    val minutes: Int? = null,
    val text: String? = null,
    val destination: String? = null,
    val field: String? = null,
    val operator: String? = null,
    val value: JsonElement? = null,
) {
    val knownKind: WorkflowStepKind? get() = WorkflowStepKind.entries.firstOrNull { it.wire == kind }

    /** The text of this step that a phone may change; null for a step that only the computer changes. */
    val words: String?
        get() = when (knownKind) {
            WorkflowStepKind.BOT -> instruction.orEmpty()
            WorkflowStepKind.CHECK -> question.orEmpty()
            WorkflowStepKind.POST -> text.orEmpty()
            else -> null
        }

    /** Whether the computer takes [text] as the new words of this step. */
    fun acceptsWords(text: String): Boolean = when (knownKind) {
        WorkflowStepKind.BOT -> text.isNotBlank() && text.length <= WorkflowWords.TEXT_MAX
        WorkflowStepKind.CHECK -> text.isNotBlank() && text.length <= WorkflowWords.QUESTION_MAX
        WorkflowStepKind.POST -> text.length <= WorkflowWords.TEXT_MAX
        else -> false
    }

    /** The value a rule compares with, as text. */
    val valueText: String? get() = (value as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Stands for the bot that did the run, in a step of a workflow that reviews runs. */
        const val RUN_BOT = "@run"
    }
}

@Serializable
data class WorkflowConnection(
    val id: String,
    val from: String,
    val to: String,
    /** "yes" or "no" after a check or a rule. */
    val branch: String? = null,
)

@Serializable
data class WorkflowGraph(
    @Serializable(with = ReadableListSerializer::class) val steps: List<WorkflowStep> = emptyList(),
    @Serializable(with = ReadableListSerializer::class) val connections: List<WorkflowConnection> = emptyList(),
) {
    fun step(id: String?): WorkflowStep? = steps.firstOrNull { it.id == id }

    /** The steps in the order they run: from each first step along its connections. The computer orders them alike. */
    val ordered: List<WorkflowStep>
        get() {
            val order = LinkedHashMap<String, WorkflowStep>()
            val runnable = steps.filter { it.knownKind != WorkflowStepKind.NOTE }
            fun visit(first: WorkflowStep) {
                val open = ArrayDeque(listOf(first))
                while (open.isNotEmpty()) {
                    val step = open.removeLast()
                    if (step.id in order) continue
                    order[step.id] = step
                    // The last one in opens first, so the No branch goes in before the Yes branch.
                    connections.filter { it.from == step.id }.sortedBy { it.branch == "no" }.asReversed().forEach { connection ->
                        runnable.firstOrNull { it.id == connection.to }?.let(open::addLast)
                    }
                }
            }
            runnable.filter { step -> connections.none { it.to == step.id } }.forEach(::visit)
            // A step in a ring has no first step. It still shows.
            runnable.forEach(::visit)
            return order.values.toList()
        }

    val notes: List<WorkflowStep> get() = steps.filter { it.knownKind == WorkflowStepKind.NOTE }
}

@Serializable
data class Workflow(
    val id: String,
    val name: String,
    @Serializable(with = ReadableListSerializer::class) val steps: List<WorkflowStep> = emptyList(),
    @Serializable(with = ReadableListSerializer::class) val connections: List<WorkflowConnection> = emptyList(),
    /** Set for a workflow that comes with the computer and starts by itself. */
    val builtIn: String? = null,
    val createdAt: Double = 0.0,
    val updatedAt: Double = 0.0,
) {
    val graph: WorkflowGraph get() = WorkflowGraph(steps, connections)

    /** The routines that run this workflow. A phone starts a run through one of them. */
    fun routinesIn(routines: List<Routine>): List<Routine> = routines.filter { it.workflowId == id }
}

enum class WorkflowRunStatus(val wire: String) {
    ACTIVE("active"),
    COMPLETED("completed"),
    FAILED("failed"),
    STOPPED("stopped"),
}

enum class WorkflowStepStatus(val wire: String) {
    WAITING("waiting"),
    RUNNING("running"),
    DONE("done"),
    FAILED("failed"),
    SKIPPED("skipped"),
    NOT_RUN("not_run"),
}

/** What one step did in one run. */
@Serializable
data class WorkflowStepRun(
    val stepId: String,
    val status: String,
    val botId: String? = null,
    val threadId: String? = null,
    val output: String? = null,
    /** The computer cut [output]; the chat has all of it. */
    val outputClipped: Boolean = false,
    /** "yes" or "no", from a check or a rule. */
    val answer: String? = null,
    val error: String? = null,
    val errorCode: String? = null,
    /** "time", "bot" or "person", while the step waits. */
    val waitingFor: String? = null,
    val resumeAt: Double? = null,
    /** The result comes from the run that this one continues. */
    val carried: Boolean = false,
    val startedAt: Double? = null,
    val finishedAt: Double? = null,
) {
    val knownStatus: WorkflowStepStatus? get() = WorkflowStepStatus.entries.firstOrNull { it.wire == status }
}

/** What started a run: "schedule", "manual", "webhook", "app" or "run". */
@Serializable
data class WorkflowRunStart(val kind: String, val id: String? = null)

@Serializable
data class WorkflowRun(
    val runId: String,
    val workflowId: String,
    val routineId: String,
    val workflowName: String = "",
    val status: String,
    /** The steps as they were when the run started. A list of runs leaves it out. */
    val graph: WorkflowGraph? = null,
    val currentStepId: String? = null,
    val fromRunId: String? = null,
    val start: WorkflowRunStart? = null,
    @Serializable(with = ReadableListSerializer::class) val stepRuns: List<WorkflowStepRun> = emptyList(),
    val createdAt: Double = 0.0,
    val updatedAt: Double = 0.0,
) {
    val knownStatus: WorkflowRunStatus? get() = WorkflowRunStatus.entries.firstOrNull { it.wire == status }
    val isActive: Boolean get() = knownStatus == WorkflowRunStatus.ACTIVE
    val failedStepId: String? get() = stepRuns.firstOrNull { it.knownStatus == WorkflowStepStatus.FAILED }?.stepId

    fun stepRun(stepId: String): WorkflowStepRun? = stepRuns.firstOrNull { it.stepId == stepId }

    /**
     * Only a failed step of a run that ended can run again. The computer refuses every other one, and a run that
     * reviewed another run.
     */
    fun canRunAgain(stepId: String): Boolean = knownStatus != null && !isActive && start?.kind != "run" &&
        stepRun(stepId)?.knownStatus == WorkflowStepStatus.FAILED
}

/** The answer of `GET /api/workflows`. */
@Serializable
data class WorkflowsView(@Serializable(with = ReadableListSerializer::class) val workflows: List<Workflow>)

@Serializable
internal data class WorkflowResponse(val workflow: Workflow)

@Serializable
internal data class WorkflowRunsResponse(@Serializable(with = ReadableListSerializer::class) val runs: List<WorkflowRun>)

@Serializable
internal data class WorkflowRunResponse(val run: WorkflowRun)

/** How one read of the list of workflows ended. */
sealed interface WorkflowsAnswer {
    data class View(val workflows: List<Workflow>) : WorkflowsAnswer

    /** This computer has no workflows for phones. */
    data object Unavailable : WorkflowsAnswer

    /** The computer has workflows, and this phone may not read them. */
    data object Refused : WorkflowsAnswer

    data object Failed : WorkflowsAnswer

    companion object {
        /** An older computer answers as it does for the Board: see [BoardAnswer.of]. */
        fun of(error: Throwable): WorkflowsAnswer = when (BoardAnswer.of(error)) {
            BoardAnswer.Unavailable -> Unavailable
            BoardAnswer.Refused -> Refused
            else -> Failed
        }
    }
}

/** What Automations shows of the workflows. */
data class WorkflowsState(
    /** Null until the computer sent a list. */
    val workflows: List<Workflow>? = null,
    val problem: Problem? = null,
    private val unavailable: Boolean = false,
) {
    enum class Problem { REFUSED, FAILED }

    /** Whether Automations offers the group: from the first answer on, unless the computer has no workflows. */
    val isOffered: Boolean get() = workflows != null || problem != null
    val isEmpty: Boolean get() = workflows?.isEmpty() == true

    /** A failed read keeps the last list, and does not bring back a group that the computer said it does not have. */
    fun after(answer: WorkflowsAnswer): WorkflowsState = when (answer) {
        is WorkflowsAnswer.View -> WorkflowsState(workflows = answer.workflows)
        WorkflowsAnswer.Unavailable -> WorkflowsState(unavailable = true)
        WorkflowsAnswer.Refused -> WorkflowsState(problem = Problem.REFUSED)
        WorkflowsAnswer.Failed -> if (unavailable) this else copy(problem = Problem.FAILED)
    }
}

/** How a read of one workflow, its runs or one run ended. */
sealed interface WorkflowRead<out T> {
    data class Found<out T>(val value: T) : WorkflowRead<T>

    data object Gone : WorkflowRead<Nothing>

    data object Refused : WorkflowRead<Nothing>

    data object Failed : WorkflowRead<Nothing>

    companion object {
        fun of(error: Throwable): WorkflowRead<Nothing> = when ((error as? APIError.Status)?.code) {
            404 -> Gone
            403 -> Refused
            else -> Failed
        }
    }
}

/** The words of workflow steps that a phone may change: `PATCH /api/workflows/:id/words`. */
object WorkflowWords {
    const val TEXT_MAX = 20_000
    const val QUESTION_MAX = 2_000

    /** The last release without the route. */
    private const val LAST_WITHOUT = "0.1.246"

    /** Whether a computer of this version has the route; null when the version does not say. */
    fun supportedBy(computerVersion: String?): Boolean? =
        AnnouncementRules.compare(computerVersion, LAST_WITHOUT)?.let { it > 0 }
}

/** How a change of a step's words ended. */
sealed interface WorkflowWordsOutcome {
    data class Saved(val workflow: Workflow) : WorkflowWordsOutcome

    /** The workflow is newer than the one this phone read, also when an earlier save landed and its answer got lost. */
    data object Changed : WorkflowWordsOutcome

    /** Nothing changed. [reason] is the computer's own words, or null when it gave none. */
    data class Refused(val reason: String?) : WorkflowWordsOutcome

    /** The computer is too old for this. */
    data object Unsupported : WorkflowWordsOutcome

    data object Gone : WorkflowWordsOutcome

    data object Failed : WorkflowWordsOutcome

    companion object {
        /** [computerVersion] tells an older computer, which answers 403 or 404, from a refusal. */
        fun of(error: Throwable, computerVersion: String?): WorkflowWordsOutcome {
            val status = error as? APIError.Status ?: return Failed
            val hasNoRoute = status.code == 404 && status.serverMessage?.startsWith("no route:") == true
            return when (status.code) {
                409 -> Changed
                400 -> Refused(status.serverMessage)
                403, 404 -> when {
                    hasNoRoute || WorkflowWords.supportedBy(computerVersion) == false -> Unsupported
                    status.code == 404 -> Gone
                    else -> Refused(status.serverMessage)
                }
                else -> Failed
            }
        }
    }
}

/** How "Run again from here" ended. */
sealed interface WorkflowAgainOutcome {
    data class Started(val run: RoutineRun) : WorkflowAgainOutcome

    /** The step cannot run again now. [reason] is the computer's own words, or null when it gave none. */
    data class Conflict(val reason: String?) : WorkflowAgainOutcome

    /** The run, its routine or its workflow was removed. */
    data object Gone : WorkflowAgainOutcome

    data object Refused : WorkflowAgainOutcome

    data object Failed : WorkflowAgainOutcome

    companion object {
        fun of(error: Throwable): WorkflowAgainOutcome = when ((error as? APIError.Status)?.code) {
            409 -> Conflict((error as APIError.Status).serverMessage)
            404 -> Gone
            403 -> Refused
            else -> Failed
        }
    }
}
