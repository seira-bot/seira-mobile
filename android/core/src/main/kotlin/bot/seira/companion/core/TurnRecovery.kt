package bot.seira.companion.core

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TURN_CHECK_MS = 30_000L

internal class TurnRecovery {
    private val requests = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var pending: MutableSet<String>? = null

    fun request() {
        requests.trySend(Unit)
    }

    fun observe(frame: Frame) {
        if (frame is Frame.Unknown && frame.kind == "ping") request()
        val reading = pending ?: return
        when (frame) {
            is Frame.Bot -> {
                reading.remove(frame.bot.threadId)
                frame.bot.tasks?.forEach { reading.remove(it.threadId) }
            }
            is Frame.Room -> {
                reading.remove(frame.room.threadId)
                frame.room.tasks?.forEach { reading.remove(it.threadId) }
            }
            else -> frame.threadId?.let(reading::remove)
        }
    }

    suspend fun watch(
        resumed: Boolean,
        state: () -> CompanionState,
        fleet: suspend () -> Fleet,
        client: CompanionClient,
        commit: ((CompanionState) -> CompanionState) -> Unit,
        refreshBadge: () -> Unit,
    ) {
        if (resumed) request()
        while (currentCoroutineContext().isActive) {
            withTimeoutOrNull(TURN_CHECK_MS) { requests.receive() }
            val before = state()
            val busy = before.workingThreads()
            if (busy.isEmpty()) continue
            pending = busy
            try {
                val latest = fleet()
                for (thread in busy) {
                    val settled = latest.settledTask(thread) ?: continue
                    try {
                        withContext(Dispatchers.Default) {
                            val page = client.messages(thread, limit = 50)
                            currentCoroutineContext().ensureActive()
                            commit { current ->
                                if (thread in busy && current.unchangedSince(before, thread)) {
                                    current.finishTurn(settled, page)
                                } else current
                            }
                        }
                        refreshBadge()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        continue
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
            } finally {
                pending = null
            }
            delay(TURN_CHECK_MS)
            request()
        }
    }
}

private fun CompanionState.workingThreads(): MutableSet<String> {
    val threads = ConcurrentHashMap.newKeySet<String>()
    for (bot in bots) {
        if (bot.busy == true || bot.activity == "working" || bot.activity == "running") threads.add(bot.threadId)
        bot.tasks?.forEach { if (it.routineRunId == null && it.isWorking) threads.add(it.threadId) }
    }
    for (room in rooms) {
        if (room.working == true || room.busyBotId != null) threads.add(room.threadId)
        room.tasks?.forEach { if (it.isWorking) threads.add(it.threadId) }
    }
    return threads
}

private fun Fleet.settledTask(thread: String): BotTask? {
    for (bot in bots) {
        val task = bot.tasks?.firstOrNull { it.threadId == thread }
        if (task != null && (task.busy != null || task.activity != null)) return task.takeIf { it.settled }
        if (bot.threadId == thread) return bot.legacyTask.takeIf { it.settled }
    }
    for (room in groups) {
        val task = room.tasks?.firstOrNull { it.threadId == thread }
        if (task != null && (task.busy != null || task.activity != null)) return task.takeIf { it.settled }
        if (room.threadId == thread && room.working == false && room.busyBotId == null) {
            return BotTask(thread, room.name, room.createdAt, busy = false, unread = room.unread)
        }
    }
    return null
}

private val BotTask.settled: Boolean
    get() = !isWorking && (busy == false || activity == "idle")

private fun CompanionState.unchangedSince(before: CompanionState, thread: String): Boolean =
    messages[thread] === before.messages[thread] && activeLeafIds[thread] == before.activeLeafIds[thread] &&
        streaming[thread] == before.streaming[thread] && reasoning[thread] == before.reasoning[thread] &&
        progress[thread] == before.progress[thread] &&
        (botForThread(thread) != null || roomOwningTask(thread) != null)

private fun CompanionState.finishTurn(settled: BotTask, page: ThreadPage): CompanionState {
    val thread = settled.threadId
    fun List<BotTask>?.finish(): List<BotTask>? = this?.map {
        if (it.threadId != thread) it else it.copy(
            busy = false, activity = settled.activity, waitingOnTeammate = settled.waitingOnTeammate,
            unread = settled.unread ?: it.unread, turnStartedAt = null, updatedAt = settled.updatedAt ?: it.updatedAt,
        )
    }
    return copy(
        bots = bots.map { bot ->
            if (bot.threadId != thread && bot.tasks?.none { it.threadId == thread } != false) return@map bot
            val tasks = bot.tasks.finish()
            if (bot.threadId != thread) bot.copy(tasks = tasks) else bot.copy(
                tasks = tasks, busy = false, activity = settled.activity, waitingOnTeammate = settled.waitingOnTeammate,
                unread = settled.unread ?: bot.unread, activeLeafId = page.activeLeafId ?: bot.activeLeafId,
            )
        },
        rooms = rooms.map { room ->
            if (room.threadId != thread && room.tasks?.none { it.threadId == thread } != false) return@map room
            val tasks = room.tasks.finish()
            if (room.threadId != thread) room.copy(tasks = tasks) else room.copy(
                tasks = tasks, working = false, busyBotId = null, unread = settled.unread ?: room.unread,
            )
        },
    ).merge(page, thread).clearTurn(thread)
}
