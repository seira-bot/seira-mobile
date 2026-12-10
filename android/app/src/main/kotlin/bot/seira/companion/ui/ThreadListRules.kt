package bot.seira.companion.ui

import bot.seira.companion.core.BotTask
import bot.seira.companion.core.isArchived
import bot.seira.companion.core.isClosed
import bot.seira.companion.core.isWorking

/** The one state pill a thread row can wear. */
enum class ThreadStatus { WAITING_ON_YOU, WORKING, FAILED, NONE }

/** The chips above the thread list. */
enum class ThreadFilter { ACTIVE, WAITING, DONE }

/**
 * What the full-screen thread list shows. Pure rules, so the chips, the counts
 * and the pills cannot drift apart: each of them asks this object.
 */
object ThreadListRules {
    /** Activity values that mean a thread failed. Same set as the Home dot. */
    private val FAILED_ACTIVITIES = setOf("failed", "error", "blocked")

    /** The person's turn first, then a failure, then work — the Home dot's order. */
    fun status(task: BotTask): ThreadStatus = when {
        task.activity == "waiting-on-you" -> ThreadStatus.WAITING_ON_YOU
        task.activity in FAILED_ACTIVITIES -> ThreadStatus.FAILED
        task.isWorking -> ThreadStatus.WORKING
        else -> ThreadStatus.NONE
    }

    /**
     * A thread is done when a bot closed it or the person archived it, and it
     * has nothing left to do for the person. A closed thread that starts
     * working or waits on the person is active again.
     */
    fun isDone(task: BotTask): Boolean =
        (task.isClosed || task.isArchived) &&
            status(task).let { it != ThreadStatus.WAITING_ON_YOU && it != ThreadStatus.WORKING }

    fun matches(task: BotTask, filter: ThreadFilter): Boolean = when (filter) {
        ThreadFilter.ACTIVE -> !isDone(task)
        ThreadFilter.WAITING -> status(task) == ThreadStatus.WAITING_ON_YOU
        ThreadFilter.DONE -> isDone(task)
    }

    /** Keeps the order of [tasks]; the caller sorts. */
    fun filtered(tasks: List<BotTask>, filter: ThreadFilter): List<BotTask> =
        tasks.filter { matches(it, filter) }

    /** The number each chip shows. It is the length of the list that chip opens. */
    fun counts(tasks: List<BotTask>): Map<ThreadFilter, Int> =
        ThreadFilter.entries.associateWith { filter -> tasks.count { matches(it, filter) } }
}
