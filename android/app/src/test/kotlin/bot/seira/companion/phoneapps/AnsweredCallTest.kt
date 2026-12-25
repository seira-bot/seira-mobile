package bot.seira.companion.phoneapps

import android.app.Application
import android.os.Looper
import bot.seira.companion.TestWaits
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.notifications.NotificationFixture
import bot.seira.companion.ui.LiveCallUi
import bot.seira.companion.ui.CompanionNavigator
import bot.seira.companion.ui.Destination
import bot.seira.companion.ui.WiringScene
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A bot of "air" set the call. The Live call starts on "air" or not at all. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnsweredCallTest {
    private val air = Connection(id = "air", name = "Desk", host = "127.0.0.1", port = 1)
    private val pro = Connection(id = "pro", name = "Laptop", host = "127.0.0.1", port = 1)
    private val navigation = CompanionNavigator()
    private val callUi = LiveCallUi().apply { navigator.value = navigation }
    private var outcome: AnswerResult? = null
    private val question = CallSwitchQuestion()
    private lateinit var session: Session

    /** The stream ends and does not come back, so the phone waits for the connection. */
    private val lost = MutableStateFlow(false)

    @BeforeTest
    fun setUp() {
        val chief = NotificationFixture.bot("chief", "Maren", "chief-thread", chief = true)
        session = WiringScene(
            connection = air,
            otherComputers = listOf(pro to "other-token"),
            fleet = Fleet(listOf(chief), emptyList()),
            events = {
                flow {
                    if (lost.value) awaitCancellation()
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    lost.first { it }
                }
            },
        ).session
    }

    @AfterTest
    fun tearDown() = session.disconnect()

    private suspend fun TestScope.ready(active: String) {
        session.awaitRestored()
        session.activateComputer(active)
        until { session.connection.value?.id == active && session.status.value is Session.Status.Live }
    }

    private fun until(reached: () -> Boolean) {
        val end = System.currentTimeMillis() + TestWaits.ASYNC_MS
        while (!reached() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(5)
        }
        assertTrue(reached())
    }

    private fun TestScope.answer(): Job = backgroundScope.launch {
        outcome = openAnsweredCall(session, callUi, "air", question::ask, WAIT_MS)
    }.also { runCurrent() }

    private fun TestScope.passTheWait() {
        advanceTimeBy(WAIT_MS + 1)
        runCurrent()
    }

    @Test
    fun theCallStartsOnTheComputerThatSetIt() = runTest {
        ready("air")
        answer()
        assertTrue(navigation.current is Destination.Chat)
        assertEquals("chief-thread", callUi.requested.value?.threadId)
        assertNull(question.open.value)
        assertEquals("chief", callUi.requested.value?.botId)
        assertEquals(session.runtimeBinding(), callUi.requested.value?.runtime)
    }

    @Test
    fun aSwitchBeforeAnswerAsksAndNoStartsNothing() = runTest {
        ready("pro")
        val call = answer()
        val open = assertNotNull(question.open.value)
        assertEquals("Desk", open.computer.name)
        passTheWait()
        assertNull(callUi.requested.value?.botId)

        open.reply(false)
        runCurrent()

        assertTrue(call.isCompleted)
        assertNull(question.open.value)
        assertEquals("pro", session.connection.value?.id)
        assertEquals(Destination.Roster, navigation.current)
        assertNull(callUi.requested.value?.botId)
    }

    @Test
    fun aSwitchBeforeAnswerAsksAndYesCallsTheOtherComputer() = runTest {
        ready("pro")
        answer()
        assertNotNull(question.open.value).reply(true)
        until { runCurrent(); callUi.requested.value?.botId != null }
        assertEquals("air", session.connection.value?.id)
        assertEquals("chief", callUi.requested.value?.botId)
        assertEquals(session.runtimeBinding(), callUi.requested.value?.runtime)
    }

    @Test
    fun theAnswerClosesAPageOfTheOldComputerBeforeItOpensTheChat() = runTest {
        ready("pro")
        navigation.showComputer("pro")
        navigation.push(Destination.BoardGoal("goal:t1"))
        answer()
        assertNotNull(question.open.value).reply(true)
        until { runCurrent(); callUi.requested.value?.botId != null }

        // What the paired screen does when it sees the new computer.
        navigation.showComputer("air")
        assertTrue(navigation.current is Destination.Chat)
        assertFalse(Destination.BoardGoal("goal:t1") in navigation.stack)
        assertTrue(callUi.take(assertNotNull(callUi.requested.value), session, "chief", "chief-thread"))
    }

    @Test
    fun aSwitchDuringTheConnectionWaitStartsNothing() = runTest {
        ready("air")
        lost.value = true
        until { session.status.value !is Session.Status.Live }
        val call = answer()
        assertEquals(Destination.Roster, navigation.current)
        assertFalse(call.isCompleted)
        session.activateComputer("pro")
        runCurrent()
        passTheWait()
        assertTrue(call.isCompleted)
        assertNull(callUi.requested.value?.botId)
    }

    @Test
    fun theRequestKeepsTheComputerThatWasConfirmed() = runTest {
        ready("air")
        answer()
        assertEquals("chief", callUi.requested.value?.botId)
        val runtime = assertNotNull(callUi.requested.value?.runtime)
        assertEquals("air", runtime.connectionId)
        session.activateComputer("pro")
        assertFalse(session.isCurrent(runtime))

        session.activateComputer("air")
        assertFalse(session.isCurrent(runtime))
    }

    @Test
    fun withoutAConnectionTheAnswerBecomesAMissedCall() = runTest {
        ready("air")
        lost.value = true
        until { session.status.value !is Session.Status.Live }
        answer()
        assertNull(callUi.requested.value?.botId)
        passTheWait()
        assertEquals(AnswerResult.MISSED, outcome)
        assertNull(callUi.requested.value)
        assertEquals(Destination.Roster, navigation.current)
    }

    @Test
    fun anotherThreadOfTheSameBotCannotTakeTheAnswer() = runTest {
        ready("air")
        answer()
        val request = assertNotNull(callUi.requested.value)
        assertFalse(callUi.take(request, session, "chief", "old-thread"))
        assertTrue(callUi.take(request, session, "chief", "chief-thread"))
        assertFalse(callUi.take(request, session, "chief", "chief-thread"))
        runCurrent()
        assertEquals(AnswerResult.OPENED, outcome)
    }

    @Test
    fun leavingTheChatInvalidatesTheAnswerBeforeTheChatCanStartACall() = runTest {
        ready("air")
        answer()
        val request = assertNotNull(callUi.requested.value)
        navigation.pop()
        assertFalse(callUi.take(request, session, "chief", "chief-thread"))
        runCurrent()
        assertNull(callUi.requested.value)
        assertEquals(AnswerResult.CANCELLED, outcome)
    }

    @Test
    fun anUnopenedChatCannotStartACallLater() = runTest {
        ready("air")
        answer()
        val request = assertNotNull(callUi.requested.value)
        passTheWait()
        assertEquals(AnswerResult.MISSED, outcome)
        assertNull(callUi.requested.value)
        assertFalse(callUi.take(request, session, "chief", "chief-thread"))
    }

    @Test
    fun aCancelledAnswerCannotClearANewerRequestForTheSameBot() = runTest {
        ready("air")
        val first = answer()
        val old = assertNotNull(callUi.requested.value)
        answer()
        first.cancel()
        runCurrent()
        assertFalse(callUi.take(old, session, "chief", "chief-thread"))
        val latest = assertNotNull(callUi.requested.value)
        assertTrue(callUi.take(latest, session, "chief", "chief-thread"))
    }

    @Test
    fun aComputerThatIsGoneStartsNothing() = runTest {
        ready("pro")
        session.forgetConnection("air")
        until { session.connections.value.none { it.id == "air" } }
        val call = answer()
        assertTrue(call.isCompleted)
        assertNull(question.open.value)
        assertNull(callUi.requested.value?.botId)
    }

    private companion object {
        const val WAIT_MS = 500L
    }
}
