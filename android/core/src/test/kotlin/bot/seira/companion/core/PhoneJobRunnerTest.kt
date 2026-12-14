package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneJobRunnerTest {
    private val registration = PhoneRegistration("install-1", "Phone", "android", "1", "UTC", mapOf("calendar" to "full"))
    private val done: PhoneJobOutcome = PhoneJobOutcome.Ok(JsonPrimitive("done"))

    private class Computer(vararg steps: () -> PhoneJob?) : PhoneJobApi {
        private val steps = ArrayDeque(steps.toList())
        var registered = 0
        var refuse: Exception? = null
        var active = true
        val answerFailures = ArrayDeque<Exception>()
        val answers = mutableListOf<Pair<String, PhoneJobOutcome>>()

        override suspend fun register(registration: PhoneRegistration) {
            registered++
            refuse?.let { throw it }
        }

        override suspend fun unregister() = Unit

        override suspend fun next(): PhoneJob? = (steps.removeFirstOrNull() ?: awaitCancellation())()

        override suspend fun lease(jobId: String) = active

        override suspend fun complete(jobId: String, outcome: PhoneJobOutcome) {
            answerFailures.removeFirstOrNull()?.let { throw it }
            answers += jobId to outcome
        }
    }

    private fun job(id: String) = PhoneJob(id, "PHONE_LIST_EVENTS")

    private fun status(code: Int) = APIError.Status(code, "x")

    private fun TestScope.runner(api: PhoneJobApi, run: suspend (PhoneJob) -> PhoneJobOutcome) =
        PhoneJobRunner(api, run) { currentTime }

    @Test
    fun answersEachJobInTurn() = runTest {
        val api = Computer({ job("a") }, { job("b") })
        val serving = launch { runner(api) { done }.serve(registration) }
        runCurrent()

        assertEquals(listOf("a" to done, "b" to done), api.answers)
        assertEquals(1, api.registered)
        serving.cancelAndJoin()
    }

    @Test
    fun doesNotRunAJobThatNoTurnWaitsFor() = runTest {
        val api = Computer({ job("a") }).apply { active = false }
        var ran = false
        val serving = launch { runner(api) { ran = true; done }.serve(registration) }
        runCurrent()

        assertEquals(false, ran)
        assertTrue(api.answers.isEmpty())
        serving.cancelAndJoin()
    }

    @Test
    fun aComputerWithoutPhoneAppsEndsTheRunner() = runTest {
        for (code in listOf(400, 403, 404)) {
            val api = Computer().apply { refuse = status(code) }
            runner(api) { done }.serve(registration)
            assertEquals(1, api.registered)
        }
    }

    @Test
    fun registersAgainWhenTheComputerForgotThePhone() = runTest {
        val api = Computer({ throw status(404) }, { job("a") })
        val serving = launch { runner(api) { done }.serve(registration) }
        testScheduler.advanceTimeBy(5_000)

        assertEquals(2, api.registered)
        assertEquals(listOf("a" to done), api.answers)
        serving.cancelAndJoin()
    }

    @Test
    fun tellsTheBotWhyAJobFailed() = runTest {
        val failures = listOf(
            PhoneJobException("No event.", PhoneJobCode.NOT_FOUND),
            SecurityException("calendar"),
            IllegalStateException("private detail"),
        )
        val api = Computer({ job("0") }, { job("1") }, { job("2") })
        val serving = launch { runner(api) { throw failures[it.id.toInt()] }.serve(registration) }
        runCurrent()

        assertEquals(
            listOf(
                PhoneJobOutcome.Failed("No event.", PhoneJobCode.NOT_FOUND),
                PhoneJobOutcome.Failed("This is not allowed on the phone.", PhoneJobCode.DENIED),
                PhoneJobOutcome.Failed("The phone could not do this."),
            ),
            api.answers.map { it.second },
        )
        serving.cancelAndJoin()
    }

    @Test
    fun aStartedJobIsAnsweredAfterTheRunnerStops() = runTest {
        val gate = CompletableDeferred<Unit>()
        val api = Computer({ job("a") })
        val serving = launch { runner(api) { gate.await(); done }.serve(registration) }
        runCurrent()
        serving.cancel()
        runCurrent()
        gate.complete(Unit)
        serving.join()

        assertEquals(listOf("a" to done), api.answers)
    }

    @Test
    fun aLostAnswerIsSentAgain() = runTest {
        val api = Computer({ job("a") })
        api.answerFailures += APIError.Transport("down")
        api.answerFailures += APIError.Transport("down")
        val serving = launch { runner(api) { done }.serve(registration) }
        testScheduler.advanceTimeBy(5_000)

        assertEquals(listOf("a" to done), api.answers)
        serving.cancelAndJoin()
    }

    @Test
    fun anEmptyAnswerThatComesAtOnceDoesNotSpin() = runTest {
        var polls = 0
        val api = object : PhoneJobApi by Computer() {
            override suspend fun next(): PhoneJob? = null.also { polls++ }
        }
        val serving = launch { runner(api) { done }.serve(registration) }
        testScheduler.advanceTimeBy(3_500)

        assertEquals(4, polls)
        serving.cancelAndJoin()
    }

    @Test
    fun waitsLongerAfterEachFailureUpToAMinute() {
        assertEquals(listOf(2_000L, 4_000L, 60_000L, 60_000L), listOf(1, 2, 6, 40).map(PhoneJobRunner::backoff))
    }

    @Test
    fun knowsWhichAppEachToolNeeds() {
        assertEquals(PhoneCapability.CALENDAR, PhoneCapability.of("PHONE_CREATE_EVENT"))
        assertEquals(PhoneCapability.REMINDERS, PhoneCapability.of("PHONE_CREATE_REMINDER"))
        assertEquals(null, PhoneCapability.of("PHONE_SEND_MESSAGE"))
    }
}
