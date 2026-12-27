package bot.seira.companion.locale

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import bot.seira.companion.R
import bot.seira.companion.core.AppLanguages
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLanguageTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val defaultLocale = Locale.getDefault()

    @After
    fun restoreDefaultLocale() = Locale.setDefault(defaultLocale)

    @Test
    fun `a wrapped context shows the text of the chosen language`() {
        val english = context.getString(R.string.mobile_settings_appearance)
        val german = AppLanguage.wrap(context, "de").getString(R.string.mobile_settings_appearance)
        val traditional = AppLanguage.wrap(context, "zh-Hant").getString(R.string.settings_language_title)

        assertEquals("Appearance", english)
        assertEquals("Darstellung", german)
        assertEquals("語言", traditional)
    }

    @Test
    @Config(sdk = [26, 34, 35])
    fun `Indonesian text resolves for the choice and for a phone set to Indonesian`() {
        val settings = { base: Context -> base.getString(R.string.settings_language_title) }

        assertEquals("Bahasa", settings(AppLanguage.wrap(context, "id")))
        for (tag in listOf("id", "id-ID", "in-ID")) {
            assertEquals("Bahasa", settings(phoneSetTo(Locale.forLanguageTag(tag))), tag)
        }
        assertEquals("Bahasa", settings(phoneSetTo(Locale("in", "ID"))))
        assertEquals("Bahasa", settings(phoneSetTo(Locale.forLanguageTag("id-ID"), Locale.US)))
        assertEquals("Language", settings(phoneSetTo(Locale.forLanguageTag("nl-NL"))))
    }

    private fun phoneSetTo(vararg locales: Locale): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocales(LocaleList(*locales))
        return context.createConfigurationContext(configuration)
    }

    @Test
    fun `Indonesian is kept as a choice and can go back to the phone`() {
        val language = AppLanguage(context)
        language.set("id")
        assertEquals("id", language.current())

        language.set(null)
        assertNull(language.current())

        val prefs = context.getSharedPreferences("app-language-indonesian-test", Context.MODE_PRIVATE)
        val older = AppLanguage(AppLanguage.PrefsBackend(prefs))
        older.set("id")
        assertEquals("id", older.current())
        older.set(null)
        assertNull(older.current())
    }

    @Test
    fun `following the phone leaves the context as it is`() {
        assertTrue(AppLanguage.wrap(context, null) === context)
    }

    @Test
    fun `on Android 13 and newer the system keeps the choice and recreates the activity`() {
        val language = AppLanguage(context)
        assertNull(language.current())

        assertFalse(language.set("pt-BR"), "the system recreates the activity itself")
        assertEquals("pt-BR", language.current())
        val manager = context.getSystemService(LocaleManager::class.java)
        assertEquals("pt-BR", manager.applicationLocales.toLanguageTags())

        language.set(null)
        assertNull(language.current())
        assertEquals(LocaleList.getEmptyLocaleList(), manager.applicationLocales)
    }

    @Test
    fun `on older phones the choice is kept in the app and the caller recreates the activity`() {
        val prefs = context.getSharedPreferences("app-language-legacy-test", Context.MODE_PRIVATE)
        val language = AppLanguage(AppLanguage.PrefsBackend(prefs))

        assertTrue(language.set("ja"), "an older phone needs the caller to recreate the activity")
        assertEquals("ja", language.current())
        assertEquals("ja", prefs.getString(AppLanguage.KEY, null))

        assertEquals("ja", AppLanguage(AppLanguage.PrefsBackend(prefs)).current())
        language.set(null)
        assertNull(language.current())
    }

    @Test
    fun `a tag the app has no text for is not stored`() {
        val prefs = context.getSharedPreferences("app-language-unknown-test", Context.MODE_PRIVATE)
        val language = AppLanguage(AppLanguage.PrefsBackend(prefs))
        language.set("xx")
        assertNull(language.current())
    }

    @Test
    fun `system tags map to the listed languages`() {
        assertEquals("en", AppLanguages.fromStored("en-US"))
        assertEquals("zh-Hans", AppLanguages.fromStored("zh-CN"))
        assertEquals("zh-Hant", AppLanguages.fromStored("zh-TW"))
        assertEquals("zh-Hant", AppLanguages.fromStored("zh-Hant-HK"))
        assertEquals("pt-BR", AppLanguages.fromStored("pt-BR"))
        assertEquals("id", AppLanguages.fromStored("id-ID"))
        assertEquals("id", AppLanguages.fromStored("in-ID"))
        assertNull(AppLanguages.fromStored("pt-PT"))
        assertNull(AppLanguages.fromStored(null))
    }

    @Test
    fun `the language list matches the translations the app ships`() {
        val res = File("src/main/res")
        val shipped = res.listFiles { file -> file.isDirectory && file.name.startsWith("values-") }
            .orEmpty()
            .map { it.name.removePrefix("values-") }
            .filter { it.matches(Regex("[a-z]{2}(-r[A-Z]{2})?|b\\+[a-z]{2}\\+[A-Za-z]+")) }
            .map { folder ->
                when {
                    folder == "in" -> "id"
                    folder.startsWith("b+") -> folder.removePrefix("b+").replace('+', '-')
                    "-r" in folder -> folder.replace("-r", "-")
                    else -> folder
                }
            }
            .toSet()
        val listed = AppLanguages.choices.map { it.tag }.filter { it != "en" }.toSet()

        assertEquals(shipped, listed)
    }
}
