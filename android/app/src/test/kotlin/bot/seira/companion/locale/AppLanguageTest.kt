package bot.seira.companion.locale

import android.app.LocaleManager
import android.content.Context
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
