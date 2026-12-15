package bot.seira.companion.core

import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

internal val BUG_DRAFT_ID = Regex("[A-Za-z0-9_-]{8,64}")
private val DIGEST = Regex("[a-f0-9]{64}")
private val RESULTS = setOf("saved", "sent", "joined", "opened")

@Serializable
data class BugOffer(
    val id: String,
    @SerialName("for") val reader: String,
    val from: String,
    val state: String,
    val issue: Int? = null,
    val answer: Boolean? = null,
) {
    internal val supported: Boolean
        get() = BUG_DRAFT_ID.matches(id) && reader.isNotBlank() && answer != true &&
            (from == "devs" || from == "error") && (state == "offer" || state in RESULTS)
}

internal object BugOfferSerializer : LenientCardSerializer<BugOffer>(BugOffer.serializer())

@Serializable
class BugDraftView(
    val id: String,
    val from: String,
    val state: String,
    val title: String,
    val description: String,
    val diagnostics: String,
    val included: Included,
    val direct: Boolean,
    val formUrl: String,
    val digest: String? = null,
    val same: Existing? = null,
    val issue: Int? = null,
    val answer: JsonElement? = null,
) {
    @Serializable
    data class Included(val version: String, val platform: String, val activity: Int, val model: String? = null)

    @Serializable
    data class Existing(val issue: Int? = null, val title: String? = null, val at: Double? = null)

    internal fun matches(offer: BugOffer) =
        id == offer.id && from == offer.from && answer == null

    internal fun unchanged(other: BugDraftView): Boolean =
        other.state == "offer" && digest == other.digest && title == other.title &&
            description == other.description && diagnostics == other.diagnostics &&
            direct == other.direct && (direct || formUrl == other.formUrl) && same == other.same && included == other.included
}

class BugForm private constructor(val url: URI, val fields: Map<String, String>) {
    companion object {
        internal fun parse(raw: String): BugForm? {
            if (raw.length !in 1..8000 || !raw.startsWith("https://github.com/seira-bot/seira/issues/new?")) return null
            val url = runCatching { URI(raw) }.getOrNull() ?: return null
            if (url.scheme != "https" || url.rawAuthority != "github.com" ||
                url.rawPath != "/seira-bot/seira/issues/new" || url.rawFragment != null) return null
            val fields = linkedMapOf<String, String>()
            for (part in url.rawQuery.orEmpty().split('&')) {
                val key = part.substringBefore('=')
                val value = URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
                if (key in fields || value.isBlank() || '\u0000' in value || '\uFFFD' in value) return null
                fields[key] = value
            }
            val expected = when (fields["template"]) {
                "bug_report.yml" -> setOf("template", "title", "what-happened", "version") +
                    if ("logs" in fields) setOf("logs") else emptySet()
                "feature_request.yml" -> setOf("template", "title", "problem")
                else -> return null
            }
            return if (fields.keys == expected) BugForm(url, fields) else null
        }
    }
}

sealed interface BugReviewState {
    data object Hidden : BugReviewState
    data object Ready : BugReviewState
    data object Loading : BugReviewState
    data object Failed : BugReviewState
    class Preview internal constructor(val draft: BugDraftView, val form: BugForm?) : BugReviewState
    class Result(val state: String, val issue: Int?) : BugReviewState
}

class BugReview internal constructor(
    private val offer: BugOffer,
    private val client: CompanionClient,
    private val mutation: Mutex,
    private val refused: () -> Unit = {},
    private val current: () -> Boolean,
) {
    private val _state = MutableStateFlow<BugReviewState>(BugReviewState.Hidden)
    val state = _state.asStateFlow()

    @Volatile private var closed = false

    private fun active() = !closed && current()

    private suspend fun intendedReader() =
        active() && client.bugReader(::active) == offer.reader && active()

    suspend fun identify() {
        if (!offer.supported || _state.value !== BugReviewState.Hidden) return
        val allowed = try {
            withContext(Dispatchers.Default) { intendedReader() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error is APIError.Status && error.code == 401 && active()) refused()
            false
        }
        if (!allowed || !active()) return
        _state.value = if (offer.state == "offer") BugReviewState.Ready else BugReviewState.Result(offer.state, offer.issue)
    }

    fun close() {
        closed = true
        _state.value = BugReviewState.Hidden
    }

    fun cancel(preview: BugReviewState.Preview) {
        _state.compareAndSet(preview, BugReviewState.Ready)
    }

    suspend fun review() {
        val before = _state.value
        if (before !== BugReviewState.Ready && before !== BugReviewState.Failed) return
        perform(before) {
            val draft = withContext(Dispatchers.Default) { client.bugDraft(offer.id, ::active) }
            check(draft.matches(offer))
            if (draft.state in RESULTS) return@perform BugReviewState.Result(draft.state, draft.issue)
            check(draft.state == "offer" && DIGEST.matches(draft.digest.orEmpty()))
            val form = if (draft.direct) null else checkNotNull(BugForm.parse(draft.formUrl))
            BugReviewState.Preview(draft, form)
        }
    }

    suspend fun dismiss(preview: BugReviewState.Preview) = confirm(preview, dismiss = true)

    suspend fun send(preview: BugReviewState.Preview) {
        if (preview.draft.direct) confirm(preview, dismiss = false)
    }

    suspend fun openForm(preview: BugReviewState.Preview, open: (URI) -> Boolean) {
        if (!preview.draft.direct) confirm(preview, dismiss = false, open = open)
    }

    private suspend fun confirm(
        preview: BugReviewState.Preview,
        dismiss: Boolean,
        open: ((URI) -> Boolean)? = null,
    ) {
        if (!mutation.tryLock()) return
        try {
            perform(preview) {
                val reviewed = preview.draft
                val latest = withContext(Dispatchers.Default) { client.bugDraft(offer.id, ::active) }
                check(latest.matches(offer) && reviewed.unchanged(latest))
                if (!withContext(Dispatchers.Default) { intendedReader() } || !active()) return@perform BugReviewState.Hidden
                if (dismiss) {
                    client.dismissBugDraft(offer.id, ::active)
                    return@perform BugReviewState.Hidden
                }
                if (!reviewed.direct) {
                    check(open?.invoke(checkNotNull(preview.form).url) == true)
                    if (!withContext(Dispatchers.Default) { intendedReader() }) return@perform BugReviewState.Hidden
                }
                val result = withContext(Dispatchers.Default) {
                    client.sendBugDraft(offer.id, checkNotNull(reviewed.digest), ::active)
                }
                check(result.matches(offer) && result.state in RESULTS)
                check((result.state == "opened") == !reviewed.direct)
                BugReviewState.Result(result.state, result.issue)
            }
        } finally {
            mutation.unlock()
        }
    }

    private suspend fun perform(expected: BugReviewState, action: suspend () -> BugReviewState) {
        if (!active() || !_state.compareAndSet(expected, BugReviewState.Loading)) return
        val next = try {
            if (!withContext(Dispatchers.Default) { intendedReader() } || !active()) BugReviewState.Hidden
            else {
                val result = action()
                if (result === BugReviewState.Hidden || withContext(Dispatchers.Default) { intendedReader() }) result
                else BugReviewState.Hidden
            }
        } catch (error: CancellationException) {
            close()
            throw error
        } catch (error: Exception) {
            if (error is APIError.Status && error.code == 401 && active()) refused()
            if (error is APIError.Status && error.code in setOf(401, 403, 404)) BugReviewState.Hidden
            else BugReviewState.Failed
        }
        _state.compareAndSet(BugReviewState.Loading, if (active()) next else BugReviewState.Hidden)
    }
}
