package bot.seira.companion.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The phone's own apps that a bot may use. The names are `PHONE_CAPABILITIES` of the server's phone protocol. */
enum class PhoneCapability(val wire: String) {
    CALENDAR("calendar"),
    REMINDERS("reminders"),
    ;

    companion object {
        private val TOOLS: Map<String, PhoneCapability> = buildMap {
            listOf(
                "PHONE_LIST_EVENTS", "PHONE_GET_EVENT", "PHONE_FIND_FREE_TIME", "PHONE_CREATE_EVENT",
                "PHONE_UPDATE_EVENT", "PHONE_DELETE_EVENT", "PHONE_RESPOND_TO_INVITE",
            ).forEach { put(it, CALENDAR) }
            listOf(
                "PHONE_LIST_REMINDERS", "PHONE_CREATE_REMINDER", "PHONE_UPDATE_REMINDER",
                "PHONE_COMPLETE_REMINDER", "PHONE_DELETE_REMINDER",
            ).forEach { put(it, REMINDERS) }
        }

        /** The app a tool needs, or null for a tool this build does not run. */
        fun of(tool: String): PhoneCapability? = TOOLS[tool]
    }
}

/** What `PUT /api/phones/self` carries. A capability that is present is allowed. */
@Serializable
data class PhoneRegistration(
    val installId: String,
    val name: String,
    val platform: String,
    val appVersion: String,
    val timeZone: String,
    val capabilities: Map<String, String>,
)

/** One job of `GET /api/phones/self/jobs`. */
@Serializable
data class PhoneJob(
    val id: String,
    val tool: String,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

@Serializable
internal data class PhoneJobAnswer(val job: PhoneJob? = null)

@Serializable
internal data class PhoneLeaseAnswer(val active: Boolean = false)

/** The codes of `PHONE_JOB_CODES` that this phone sends. */
enum class PhoneJobCode(val wire: String) {
    DENIED("denied"),
    NOT_FOUND("not_found"),
    TOO_LARGE("too_large"),
    UNSUPPORTED("unsupported"),
}

sealed interface PhoneJobOutcome {
    fun body(): JsonObject

    data class Ok(val result: JsonElement) : PhoneJobOutcome {
        override fun body(): JsonObject = buildJsonObject {
            put("ok", true)
            put("result", result)
        }
    }

    data class Failed(val error: String, val code: PhoneJobCode? = null) : PhoneJobOutcome {
        override fun body(): JsonObject = buildJsonObject {
            put("ok", false)
            put("error", error.take(MAX_ERROR))
            code?.let { put("code", it.wire) }
        }
    }

    private companion object {
        const val MAX_ERROR = 2_000
    }
}

/** A job that cannot be done, with the words the bot reads. */
class PhoneJobException(message: String, val code: PhoneJobCode? = null) : Exception(message)

/** The routes of the phone protocol, on the runtime they belong to. */
interface PhoneJobApi {
    suspend fun register(registration: PhoneRegistration)
    suspend fun unregister()
    suspend fun next(): PhoneJob?
    suspend fun lease(jobId: String): Boolean
    suspend fun complete(jobId: String, outcome: PhoneJobOutcome)
}

/**
 * Registers the phone and runs its jobs one at a time until it is cancelled.
 *
 * A job that started is always finished and answered, also when the runner is cancelled under it: a half-done write
 * with no answer makes the bot try it again.
 */
class PhoneJobRunner(
    private val api: PhoneJobApi,
    private val run: suspend (PhoneJob) -> PhoneJobOutcome,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Returns only when the computer does not offer phone apps to this pairing. */
    suspend fun serve(registration: PhoneRegistration) {
        var failures = 0
        var registered = false
        while (true) {
            try {
                if (!registered) {
                    api.register(registration)
                    registered = true
                }
                val asked = clock()
                val job = api.next()
                failures = 0
                if (job != null) {
                    handle(job)
                } else if (clock() - asked < MIN_POLL_MS) {
                    delay(MIN_POLL_MS)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val code = (error as? APIError.Status)?.code
                if (!registered && code in REFUSED) return
                if (code == 404) registered = false
                failures++
                delay(backoff(failures))
            }
        }
    }

    private suspend fun handle(job: PhoneJob) {
        if (!api.lease(job.id)) return
        withContext(NonCancellable) {
            val outcome = try {
                run(job)
            } catch (error: PhoneJobException) {
                PhoneJobOutcome.Failed(error.message.orEmpty(), error.code)
            } catch (_: SecurityException) {
                PhoneJobOutcome.Failed("This is not allowed on the phone.", PhoneJobCode.DENIED)
            } catch (_: Exception) {
                PhoneJobOutcome.Failed("The phone could not do this.")
            }
            answer(job.id, outcome)
        }
    }

    /** The work is done by now, so a dropped connection gets more tries before the answer is lost. */
    private suspend fun answer(jobId: String, outcome: PhoneJobOutcome) {
        repeat(ANSWER_TRIES - 1) {
            try {
                return api.complete(jobId, outcome)
            } catch (_: APIError.Transport) {
                delay(MIN_POLL_MS)
            }
        }
        api.complete(jobId, outcome)
    }

    companion object {
        /** An empty answer that comes back sooner than this is not a long poll that ran out. */
        const val MIN_POLL_MS = 1_000L
        private const val ANSWER_TRIES = 3
        private const val MAX_BACKOFF_MS = 60_000L
        private val REFUSED = setOf(400, 403, 404)

        fun backoff(failures: Int): Long =
            (1_000L shl failures.coerceIn(1, 6)).coerceAtMost(MAX_BACKOFF_MS)
    }
}
