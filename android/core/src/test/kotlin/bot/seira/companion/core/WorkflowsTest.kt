package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

@OptIn(ExperimentalCoroutinesApi::class)
class WorkflowsTest {
    private lateinit var server: MockWebServer

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun theListAndOneWorkflowKeepTheirSteps() {
        assertTrue(decodeFixture<WorkflowsView>("workflows-empty").workflows.isEmpty())

        val listed = decodeFixture<WorkflowsView>("workflows").workflows.first { it.id == "fixture-workflow" }
        val workflow = decodeFixture<WorkflowResponse>("workflow").workflow
        assertEquals("Findings", workflow.name)
        assertEquals(workflow.steps, listed.steps)
        assertEquals(listOf("collect", "write"), workflow.graph.ordered.map { it.id })
        assertEquals(listOf(WorkflowStepKind.BOT, WorkflowStepKind.BOT), workflow.steps.map { it.knownKind })
        assertEquals(WorkflowConnection("collect-write", "collect", "write"), workflow.connections.single())
    }

    @Test
    fun runsComeNewestFirstWithoutTheirSteps() {
        val runs = decodeFixture<WorkflowRunsResponse>("workflow-runs").runs
        assertEquals(listOf("fixture-run-again", "fixture-run-failed"), runs.map { it.runId })
        assertEquals(listOf(WorkflowRunStatus.COMPLETED, WorkflowRunStatus.FAILED), runs.map { it.knownStatus })
        assertTrue(runs.all { it.graph == null })
    }

    @Test
    fun onlyTheFailedStepOfAnEndedRunCanRunAgain() {
        val run = decodeFixture<WorkflowRunResponse>("workflow-run-failed").run
        assertEquals("write", run.failedStepId)
        assertTrue(run.canRunAgain("write"))
        assertFalse(run.canRunAgain("collect"))
        assertFalse(run.canRunAgain("nowhere"))
        assertFalse(run.copy(status = WorkflowRunStatus.ACTIVE.wire).canRunAgain("write"))
        assertFalse(run.copy(status = "later").canRunAgain("write"))
        assertFalse(run.copy(start = WorkflowRunStart("run", "r1")).canRunAgain("write"))

        val failed = requireNotNull(run.stepRun("write"))
        assertEquals("turn_failed", failed.errorCode)
        assertEquals("fixture-thread-failed-writer", failed.threadId)
    }

    @Test
    fun aRunFromAFailedStepCarriesTheStepsBeforeIt() {
        val run = decodeFixture<WorkflowRunResponse>("workflow-run-completed").run
        assertEquals("fixture-run-failed", run.fromRunId)
        assertEquals(true, run.stepRun("collect")?.carried)
        assertEquals(false, run.stepRun("write")?.carried)
        assertEquals("The write-up is ready.", run.stepRun("write")?.output)
        assertNull(run.failedStepId)
    }

    @Test
    fun stepsOfALaterServerStayReadable() {
        val graph = CompanionJson.decodeFromString<WorkflowGraph>(
            """{"steps":[{"id":"a","kind":"dance"},{"kind":"bot"},7,{"id":"b","kind":"bot"}],"connections":[{"id":"c","from":"a","to":"b"},null]}""",
        )
        assertEquals(listOf("a", "b"), graph.ordered.map { it.id })
        assertNull(graph.steps.first().knownKind)
        assertFailsWith<SerializationException> { CompanionJson.decodeFromString<WorkflowsView>("""{"workflows":{}}""") }
    }

    @Test
    fun yesComesBeforeNoAndALoopEnds() {
        fun step(id: String, kind: String = "bot") = WorkflowStep(id = id, kind = kind)
        val graph = WorkflowGraph(
            steps = listOf(step("no"), step("note", "note"), step("check", "check"), step("yes")).let { it.drop(2) + it.take(2) },
            connections = listOf(
                WorkflowConnection("1", "check", "no", "no"),
                WorkflowConnection("2", "check", "yes", "yes"),
                WorkflowConnection("3", "yes", "check"),
            ),
        )
        assertEquals(setOf("check", "yes", "no"), graph.ordered.map { it.id }.toSet())
        assertEquals(3, graph.ordered.size)
        assertTrue(graph.ordered.indexOfFirst { it.id == "yes" } < graph.ordered.indexOfFirst { it.id == "no" })
        assertEquals(listOf("note"), graph.notes.map { it.id })
    }

    @Test
    fun aComputerWithoutWorkflowsShowsNoGroup() = runTest {
        val session = session()
        for (answer in listOf(fixture("board-no-route", 404), fixture("board-admin-only", 403))) {
            server.enqueue(answer)
            session.loadWorkflows()
            assertFalse(session.workflows.value.isOffered)
        }
        server.enqueue(json("{}", 500))
        session.loadWorkflows()
        assertFalse(session.workflows.value.isOffered, "a failure does not bring back what the computer does not have")
    }

    @Test
    fun aFailureKeepsTheLastListAndARefusalDoesNot() = runTest {
        val session = session()
        server.enqueue(fixture("workflows"))
        session.loadWorkflows()
        val shown = session.workflows.value.workflows
        assertEquals(true, shown?.any { it.id == "fixture-workflow" })

        server.enqueue(json("{}", 500))
        session.loadWorkflows()
        assertEquals(WorkflowsState(shown, WorkflowsState.Problem.FAILED), session.workflows.value)

        server.enqueue(fixture("board-no-permission", 403))
        session.loadWorkflows()
        assertEquals(WorkflowsState(problem = WorkflowsState.Problem.REFUSED), session.workflows.value)

        server.enqueue(fixture("workflows-empty"))
        session.loadWorkflows()
        assertTrue(session.workflows.value.isEmpty)
    }

    @Test
    fun eachReadAsksItsOwnRoute() = runTest {
        val session = session()
        server.enqueue(fixture("workflow"))
        assertEquals("Findings", assertIs<WorkflowRead.Found<Workflow>>(session.loadWorkflow("fixture-workflow")).value.name)
        server.enqueue(fixture("workflow-runs"))
        assertEquals(2, assertIs<WorkflowRead.Found<List<WorkflowRun>>>(session.loadWorkflowRuns("fixture-workflow")).value.size)
        server.enqueue(fixture("workflow-run-failed"))
        assertIs<WorkflowRead.Found<WorkflowRun>>(session.loadWorkflowRun("fixture-run-failed"))
        assertEquals(
            listOf(
                "GET /api/workflows/fixture-workflow",
                "GET /api/workflows/fixture-workflow/runs",
                "GET /api/workflow-runs/fixture-run-failed",
            ),
            List(3) { server.takeRequest().run { "$method $path" } },
        )

        for ((code, read) in listOf(404 to WorkflowRead.Gone, 403 to WorkflowRead.Refused, 500 to WorkflowRead.Failed)) {
            server.enqueue(json("{}", code))
            assertEquals<WorkflowRead<WorkflowRun>>(read, session.loadWorkflowRun("r1"))
        }
    }

    @Test
    fun runAgainSaysWhyItDidNotStart() = runTest {
        val answers = CompanionJson.parseToJsonElement(fixtureText("workflow-run-again")).jsonObject
        fun body(name: String) = answers.getValue(name).jsonObject.getValue("body").toString()
        val session = session()

        server.enqueue(json(body("accepted"), 201))
        val started = assertIs<WorkflowAgainOutcome.Started>(session.runWorkflowStepAgain("fixture-run-failed", "write"))
        assertEquals("fixture-run-again", started.run.id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)

        server.enqueue(json(body("refused"), 409))
        assertEquals(
            WorkflowAgainOutcome.Conflict("Only a failed step can run again."),
            session.runWorkflowStepAgain("fixture-run-failed", "collect"),
        )
        for ((code, outcome) in listOf(
            404 to WorkflowAgainOutcome.Gone, 403 to WorkflowAgainOutcome.Refused, 500 to WorkflowAgainOutcome.Failed,
        )) {
            server.enqueue(json("{}", code))
            assertEquals<WorkflowAgainOutcome>(outcome, session.runWorkflowStepAgain("fixture-run-failed", "write"))
        }
    }

    @Test
    fun onlyTheWordsOfBotCheckAndPostStepsCanChange() {
        val workflow = decodeFixture<WorkflowResponse>("workflow").workflow
        assertEquals("Write them up.", workflow.steps.last().words?.take(14))
        fun step(kind: String) = WorkflowStep(id = "s", kind = kind)
        assertEquals("", step("bot").words)
        for (kind in listOf("input", "rule", "wait", "note", "dance")) {
            assertNull(step(kind).words, kind)
            assertFalse(step(kind).acceptsWords("text"), kind)
        }
        for (kind in listOf("bot", "check")) assertFalse(step(kind).acceptsWords(" \n"), kind)
        assertTrue(step("post").acceptsWords(""))
        for ((kind, most) in listOf("bot" to 20_000, "check" to 2_000, "post" to 20_000)) {
            assertTrue(step(kind).acceptsWords("a".repeat(most)), kind)
            assertFalse(step(kind).acceptsWords("a".repeat(most + 1)), kind)
        }
    }

    @Test
    fun theVersionTellsWhetherWordsCanChange() {
        assertEquals(
            listOf(false, false, true, true, null, null),
            listOf("0.1.99", "0.1.246", "0.1.247", "0.2.0", "later", null).map(WorkflowWords::supportedBy),
        )
    }

    @Test
    fun changedWordsSendOnlyThemAndTheRevisionThatWasRead() = runTest {
        val session = session()
        val workflow = decodeFixture<WorkflowResponse>("workflow").workflow.copy(updatedAt = 1_700_000_000_000.0)
        val texts = mapOf("write" to "Write them up in five lines.")

        server.enqueue(words("saved"))
        val saved = assertIs<WorkflowWordsOutcome.Saved>(session.changeWorkflowWords(workflow, texts)).workflow
        assertEquals("Write them up in five lines.", saved.graph.step("write")?.instruction)
        assertEquals(1_700_000_011_000.0, saved.updatedAt)
        val request = server.takeRequest()
        assertEquals("PATCH /api/workflows/fixture-workflow/words", "${request.method} ${request.path}")
        assertEquals(wordsFixture().getValue("request"), CompanionJson.parseToJsonElement(request.body.readUtf8()))

        server.enqueue(words("stale"))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Changed, session.changeWorkflowWords(workflow, texts))
        server.enqueue(words("refused"))
        assertEquals<WorkflowWordsOutcome>(
            WorkflowWordsOutcome.Refused("Writer: tell the bot what to do in this step."),
            session.changeWorkflowWords(workflow, texts),
        )
        server.enqueue(json("{}", 500))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Failed, session.changeWorkflowWords(workflow, texts))
    }

    @Test
    fun anOlderComputerIsNotARefusal() = runTest {
        val session = session()
        val workflow = decodeFixture<WorkflowResponse>("workflow").workflow
        suspend fun outcome(code: Int, error: String, version: String?): WorkflowWordsOutcome {
            server.enqueue(json("""{"error":"$error"}""", code))
            server.enqueue(if (version == null) json("{}", 500) else json("""{"version":"$version"}"""))
            return session.changeWorkflowWords(workflow, mapOf("write" to "Shorter."))
        }
        val noRoute = "no route: PATCH /api/workflows/fixture-workflow/words"
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Unsupported, outcome(404, noRoute, null))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Unsupported, outcome(403, "pair this device", "0.1.246"))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Unsupported, outcome(404, "not found", "0.1.246"))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Gone, outcome(404, "no such workflow", "0.1.247"))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Refused("Only an admin."), outcome(403, "Only an admin.", "0.1.247"))
        assertEquals<WorkflowWordsOutcome>(WorkflowWordsOutcome.Refused("Only an admin."), outcome(403, "Only an admin.", null))
    }

    private fun wordsFixture() = CompanionJson.parseToJsonElement(fixtureText("workflow-words")).jsonObject

    /** One of the answers to a change of words. */
    private fun words(answer: String): MockResponse = wordsFixture().getValue(answer).jsonObject.let {
        json(it.getValue("body").toString(), it.getValue("status").jsonPrimitive.int)
    }

    private suspend fun TestScope.session(): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        return Session(
            scope = backgroundScope,
            connectionStore = object : ConnectionStore {
                override suspend fun load(): Connection = connection
                override suspend fun save(connection: Connection) = Unit
                override suspend fun clear() = Unit
                override suspend fun loadRegistry() = ConnectionRegistryRestore(
                    ConnectionRegistry(listOf(connection), connection.id),
                    migratedLegacyConnection = false,
                )
            },
            tokenStore = object : TokenStore {
                override suspend fun save(connectionId: String, token: String) = Unit
                override suspend fun read(connectionId: String): TokenStore.ReadResult =
                    TokenStore.ReadResult.Found("device-token")
                override suspend fun remove(connectionId: String) = Unit
            },
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            eventsFn = { _, _, _ -> emptyFlow() },
            hydrateFn = { _, _ -> Fleet(emptyList(), emptyList()) },
        ).also { it.awaitRestored() }
    }

    private fun fixture(name: String, code: Int = 200) = json(fixtureText(name), code)

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
