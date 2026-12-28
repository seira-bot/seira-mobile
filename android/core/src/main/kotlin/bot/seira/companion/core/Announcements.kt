package bot.seira.companion.core

import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

enum class AnnouncementKind { SPONSOR, PRODUCT, TIP }

data class AnnouncementLink(val label: String, val url: String)

/** One card of the Announcements page, in the reader's language. [at] dates it, in epoch milliseconds. */
data class Announcement(
    val id: String,
    val kind: AnnouncementKind,
    val label: String?,
    val title: String,
    val body: String,
    val links: List<AnnouncementLink>,
    val at: Long,
)

/** What the phone knows of the person and the computer. Null is unknown, and a card that needs an unknown fact stays out. */
data class AnnouncementFacts(
    val now: Long,
    val platform: String,
    /** The language of the app as a BCP-47 tag. */
    val language: String,
    val computerVersion: String? = null,
    val isTeam: Boolean? = null,
    val canAdminister: Boolean = false,
    /** Whether an organization's policy limits the AI providers. */
    val providersLimited: Boolean? = null,
)

sealed interface AnnouncementsResult {
    data class Cards(val cards: List<Announcement>) : AnnouncementsResult

    /** This computer has no Announcements page for this phone. */
    data object NotAvailable : AnnouncementsResult

    data object Failed : AnnouncementsResult
}

/** Which cards of `GET /api/announcements` are for this person, by the rules that `docs/ios-companion.md` in seira-bot/seira lists. */
object AnnouncementRules {
    /** Where a person stands before they ever open the page: an older card counts as read. The desktop has the same date. */
    val READ_BASELINE: Long = Instant.parse("2026-11-11T00:00:00Z").toEpochMilli()

    private const val MOST_URL_LENGTH = 500
    private val DESKTOP_LANGUAGES = setOf("de", "es", "fr", "hi", "it", "ja", "ko", "pl", "ru", "tr", "uk", "vi")
    private val VERSION = Regex("""(\d{1,6})\.(\d{1,6})\.(\d{1,6})(?:[-+].*)?""")

    /** False when the owner turned announcements off, on a branded build, and when the computer does not say whether it is one. */
    fun isOffered(answer: JsonObject): Boolean = answer["disabled"].bool() != true && answer["branded"].bool() == false

    /** The cards for this person, newest first. */
    fun cards(answer: JsonObject, facts: AnnouncementFacts): List<Announcement> {
        val updatedAt = answer["updatedAt"].time()
        return (answer["cards"] as? JsonArray).orEmpty()
            .mapNotNull { card(it, updatedAt, facts) }
            .distinctBy { it.id }
            .sortedByDescending { it.at }
    }

    fun hasUnread(cards: List<Announcement>, readAt: Long?): Boolean = cards.any { it.at > (readAt ?: READ_BASELINE) }

    /** The mark to keep when the person looks at [cards]. A phone whose clock is behind still counts them as read. */
    fun readMark(cards: List<Announcement>, now: Long): Long = maxOf(now, cards.maxOfOrNull { it.at } ?: now)

    /** Null when `GET /api/config` does not say it. */
    fun providersLimited(config: JsonObject): Boolean? {
        val policy = config["managedPolicy"] ?: return null
        if (policy is JsonNull) return false
        if (policy !is JsonObject) return null
        if (policy["team"].bool() == true) return false
        return policy["companyModelsOnly"].bool() != false || policy["allowedEngines"].text() != "all"
    }

    fun isTeam(config: JsonObject): Boolean = config["team"] is JsonObject

    /** Security: only a plain https address leaves the app for the browser. */
    fun webAddress(text: String): String? {
        if (text.length > MOST_URL_LENGTH || text.any { it.category == CharCategory.CONTROL || it.category == CharCategory.FORMAT }) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val isPlain = uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null &&
            '.' in host && !host.endsWith('.')
        return text.takeIf { isPlain }
    }

    private fun card(raw: JsonElement, updatedAt: Long?, facts: AnnouncementFacts): Announcement? {
        val card = raw as? JsonObject ?: return null
        val kind = when (card["kind"].text()) {
            "sponsor" -> AnnouncementKind.SPONSOR
            "product" -> AnnouncementKind.PRODUCT
            "tip" -> AnnouncementKind.TIP
            else -> return null
        }
        val ends = card["ends"].time() ?: return null
        val starts = if ("starts" in card) card["starts"].time() ?: return null else null
        if (ends <= facts.now || (starts != null && starts > facts.now)) return null
        if (kind == AnnouncementKind.SPONSOR && !showsSponsors(facts)) return null
        if ("audience" in card && !matches(card["audience"], facts)) return null
        val links = listOf("primary", "secondary").filter { it == "primary" || it in card }
            .map { link(card[it], facts) ?: return null }
        return Announcement(
            id = card["id"].text()?.takeIf { it.isNotEmpty() } ?: return null,
            kind = kind,
            label = card["label"].localized(facts.language),
            title = card["title"].localized(facts.language) ?: return null,
            body = card["body"].localized(facts.language) ?: return null,
            links = links,
            at = starts ?: updatedAt ?: return null,
        )
    }

    private fun showsSponsors(facts: AnnouncementFacts): Boolean =
        facts.providersLimited == false && (facts.canAdminister || facts.isTeam == false)

    /** A button that opens a place of the desktop app gives null: the phone has no such place to open. */
    private fun link(raw: JsonElement?, facts: AnnouncementFacts): AnnouncementLink? {
        val button = raw as? JsonObject ?: return null
        val action = (button["action"] as? JsonObject)?.takeIf { it.keys == setOf("open_url") } ?: return null
        return AnnouncementLink(
            label = button["label"].localized(facts.language) ?: return null,
            url = action["open_url"].text()?.let(::webAddress) ?: return null,
        )
    }

    /**
     * True only when the phone can tell that each key matches. `surfaces`, `people` and `when` describe the desktop's
     * page, and `plans` other than a Team Cloud's is not known here, so a card with one of them stays out.
     */
    private fun matches(raw: JsonElement?, facts: AnnouncementFacts): Boolean {
        val audience = raw as? JsonObject ?: return false
        return audience.all { (key, value) ->
            when (key) {
                "minVersion" -> compare(facts.computerVersion, value.text())?.let { it >= 0 } ?: false
                "maxVersion" -> compare(facts.computerVersion, value.text())?.let { it <= 0 } ?: false
                "platforms" -> facts.platform in value.texts()
                "languages" -> desktopLanguage(facts.language).let { listOf(it, it.substringBefore('-')) }.any { it in value.texts() }
                "plans" -> facts.isTeam == true && "team" in value.texts()
                else -> false
            }
        }
    }

    /** Below, at or above zero as [left] is older than, the same as or newer than [right]; null when one is no version. */
    internal fun compare(left: String?, right: String?): Int? {
        val a = version(left) ?: return null
        val b = version(right) ?: return null
        return a.zip(b).map { (x, y) -> x.compareTo(y) }.firstOrNull { it != 0 } ?: 0
    }

    private fun version(text: String?): List<Int>? =
        text?.trim()?.let(VERSION::matchEntire)?.groupValues?.subList(1, 4)?.map(String::toInt)

    /** The desktop's language for this person: English for a language that it does not have. */
    private fun desktopLanguage(tag: String): String {
        val parts = tag.lowercase().replace('_', '-').split('-')
        val isTraditional = "hans" !in parts && parts.any { it in setOf("hant", "tw", "hk", "mo") }
        return when (val base = parts.first()) {
            "zh" -> if (isTraditional) "zh-tw" else "zh"
            "pt" -> "pt-br"
            in DESKTOP_LANGUAGES -> base
            else -> "en"
        }
    }

    /** The keys of a text that suit [tag], the best one first. The cards write Traditional Chinese as `zh-tw`. */
    private fun languages(tag: String): List<String> =
        listOf(desktopLanguage(tag).takeIf { it != "en" }, tag.lowercase().split('-', '_').first(), "en").filterNotNull()

    /** A text is one string, or one string per language. */
    private fun JsonElement?.localized(tag: String): String? = when (this) {
        is JsonObject -> languages(tag).firstNotNullOfOrNull { this[it].text() }
        else -> text()
    }?.takeIf { it.isNotBlank() }

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement?.texts(): List<String> = (this as? JsonArray).orEmpty().mapNotNull { it.text() }

    private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun JsonElement?.time(): Long? =
        text()?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
}
