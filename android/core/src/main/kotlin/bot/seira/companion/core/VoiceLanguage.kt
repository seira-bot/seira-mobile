package bot.seira.companion.core

import java.util.Locale

/** A language the person can pick for dictation or for the app text. */
data class LanguageChoice(val tag: String, val name: String)

/**
 * The speech languages that Settings offers for dictation. A name is written in
 * its own language, so a person finds theirs in a list that they cannot read.
 * The phone decides which of these its recognizer can use.
 */
object VoiceLanguages {
    val choices: List<LanguageChoice> = listOf(
        LanguageChoice("en-US", "English (US)"),
        LanguageChoice("en-GB", "English (UK)"),
        LanguageChoice("id-ID", "Bahasa Indonesia"),
        LanguageChoice("de-DE", "Deutsch"),
        LanguageChoice("es-ES", "Español (España)"),
        LanguageChoice("es-MX", "Español (México)"),
        LanguageChoice("fr-FR", "Français"),
        LanguageChoice("hi-IN", "हिन्दी"),
        LanguageChoice("it-IT", "Italiano"),
        LanguageChoice("ja-JP", "日本語"),
        LanguageChoice("ko-KR", "한국어"),
        LanguageChoice("pl-PL", "Polski"),
        LanguageChoice("pt-BR", "Português (Brasil)"),
        LanguageChoice("pt-PT", "Português (Portugal)"),
        LanguageChoice("ru-RU", "Русский"),
        LanguageChoice("tr-TR", "Türkçe"),
        LanguageChoice("uk-UA", "Українська"),
        LanguageChoice("vi-VN", "Tiếng Việt"),
        LanguageChoice("zh-CN", "简体中文"),
        LanguageChoice("zh-TW", "繁體中文"),
        LanguageChoice("ar-SA", "العربية"),
        LanguageChoice("nl-NL", "Nederlands"),
        LanguageChoice("th-TH", "ไทย"),
    )

    /** A stored value that this build does not list reads as "follow the phone" (null). */
    fun fromStored(stored: String?): String? =
        choices.firstOrNull { it.tag == stored }?.tag
}

/**
 * The languages the Android app ships text in, matching the `values-*` folders.
 * Tags are BCP-47 as Android reads them. No stored language means "follow the phone".
 */
object AppLanguages {
    val choices: List<LanguageChoice> = listOf(
        LanguageChoice("en", "English"),
        LanguageChoice("de", "Deutsch"),
        LanguageChoice("es", "Español"),
        LanguageChoice("fr", "Français"),
        LanguageChoice("hi", "हिन्दी"),
        LanguageChoice("id", "Bahasa Indonesia"),
        LanguageChoice("it", "Italiano"),
        LanguageChoice("ja", "日本語"),
        LanguageChoice("ko", "한국어"),
        LanguageChoice("pl", "Polski"),
        LanguageChoice("pt-BR", "Português (Brasil)"),
        LanguageChoice("ru", "Русский"),
        LanguageChoice("tr", "Türkçe"),
        LanguageChoice("uk", "Українська"),
        LanguageChoice("vi", "Tiếng Việt"),
        LanguageChoice("zh-Hans", "简体中文"),
        LanguageChoice("zh-Hant", "繁體中文"),
    )

    private val TRADITIONAL_REGIONS = setOf("TW", "HK", "MO")

    /**
     * The listed tag for a stored or system tag, or null when the app has no
     * text in that language. `en-US` reads as `en`, `zh-TW` as `zh-Hant`.
     */
    fun fromStored(stored: String?): String? {
        if (stored.isNullOrBlank()) return null
        choices.firstOrNull { it.tag == stored }?.let { return it.tag }
        val given = Locale.forLanguageTag(stored)
        val givenScript = given.script.ifEmpty {
            when {
                given.language != "zh" -> ""
                given.country in TRADITIONAL_REGIONS -> "Hant"
                else -> "Hans"
            }
        }
        return choices.firstOrNull { choice ->
            val listed = Locale.forLanguageTag(choice.tag)
            listed.language == given.language &&
                (listed.script.isEmpty() || listed.script == givenScript) &&
                (listed.country.isEmpty() || listed.country == given.country)
        }?.tag
    }
}
