package bot.seira.companion.ui

import bot.seira.companion.core.BotTask
import bot.seira.companion.core.ThreadCloser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThreadListRulesTest {
    private fun task(id: String, block: BotTask.() -> BotTask = { this }) =
        BotTask(threadId = id, title = id, createdAt = 0.0).block()

    private val waiting = task("waiting") { copy(activity = "waiting-on-you") }
    private val working = task("working") { copy(activity = "working", busy = true) }
    private val failed = task("failed") { copy(activity = "failed") }
    private val idle = task("idle")
    private val archived = task("archived") { copy(archivedAt = 1.0) }
    private val closed = task("closed") { copy(closedBy = ThreadCloser("bot-1", "Scout", 1.0)) }
    private val all = listOf(waiting, working, failed, idle, archived, closed)

    @Test
    fun `a pill follows the person's turn, then a failure, then work`() {
        assertEquals(ThreadStatus.WAITING_ON_YOU, ThreadListRules.status(waiting))
        assertEquals(ThreadStatus.WORKING, ThreadListRules.status(working))
        assertEquals(ThreadStatus.FAILED, ThreadListRules.status(failed))
        assertEquals(ThreadStatus.NONE, ThreadListRules.status(idle))
        // A thread that waits on the person and also failed shows the wait.
        assertEquals(
            ThreadStatus.WAITING_ON_YOU,
            ThreadListRules.status(waiting.copy(activity = "waiting-on-you", busy = true)),
        )
        for (activity in listOf("error", "blocked")) {
            assertEquals(ThreadStatus.FAILED, ThreadListRules.status(idle.copy(activity = activity)))
        }
    }

    @Test
    fun `Active holds every thread that is not done`() {
        assertEquals(
            listOf("waiting", "working", "failed", "idle"),
            ThreadListRules.filtered(all, ThreadFilter.ACTIVE).map { it.threadId },
        )
    }

    @Test
    fun `Waiting on me holds only the threads that wait for the person`() {
        assertEquals(
            listOf("waiting"),
            ThreadListRules.filtered(all, ThreadFilter.WAITING).map { it.threadId },
        )
    }

    @Test
    fun `Done holds the closed and archived threads`() {
        assertEquals(
            listOf("archived", "closed"),
            ThreadListRules.filtered(all, ThreadFilter.DONE).map { it.threadId },
        )
    }

    @Test
    fun `a done thread that works or waits for the person is active again`() {
        val revived = archived.copy(activity = "working")
        val asking = closed.copy(activity = "waiting-on-you")
        assertFalse(ThreadListRules.isDone(revived))
        assertFalse(ThreadListRules.isDone(asking))
        assertTrue(ThreadListRules.matches(asking, ThreadFilter.WAITING))
        // A failed thread stays done: nothing runs and nothing waits.
        assertTrue(ThreadListRules.isDone(archived.copy(activity = "failed")))
    }

    @Test
    fun `each chip count is the length of the list that chip opens`() {
        val counts = ThreadListRules.counts(all)
        assertEquals(4, counts[ThreadFilter.ACTIVE])
        assertEquals(1, counts[ThreadFilter.WAITING])
        assertEquals(2, counts[ThreadFilter.DONE])
        for (filter in ThreadFilter.entries) {
            assertEquals(ThreadListRules.filtered(all, filter).size, counts[filter])
        }
    }

    @Test
    fun `an empty list counts zero everywhere`() {
        assertEquals(ThreadFilter.entries.associateWith { 0 }, ThreadListRules.counts(emptyList()))
    }

    @Test
    fun `filtering keeps the order it was given`() {
        val ordered = listOf(idle, failed, waiting)
        assertEquals(
            listOf("idle", "failed", "waiting"),
            ThreadListRules.filtered(ordered, ThreadFilter.ACTIVE).map { it.threadId },
        )
    }
}
