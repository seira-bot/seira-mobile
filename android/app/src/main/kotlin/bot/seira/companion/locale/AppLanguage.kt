package bot.seira.companion.locale

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import bot.seira.companion.core.AppLanguages
import java.util.Locale

/**
 * The language the app draws its text in.
 *
 * Android 13 and newer keep the choice in the system, so it also shows in the
 * phone's per-app language settings. Older phones have no such setting: the
 * choice is kept here and applied to each activity in `attachBaseContext`.
 * A null tag follows the phone.
 */
class AppLanguage internal constructor(private val backend: Backend) {

    internal interface Backend {
        /** True when the system recreates the activities after [set]. */
        val recreatesActivities: Boolean
        fun get(): String?
        fun set(tag: String?)
    }

    constructor(context: Context) : this(backendFor(context.applicationContext, Build.VERSION.SDK_INT))

    /** The chosen language, or null to follow the phone. */
    fun current(): String? = AppLanguages.fromStored(backend.get())

    /** Saves the choice. Returns true when the caller must recreate its activity. */
    fun set(tag: String?): Boolean {
        backend.set(AppLanguages.fromStored(tag))
        return !backend.recreatesActivities
    }

    companion object {
        const val PREFS_NAME = "openmaus.app-language"
        const val KEY = "companion.prefs.appLanguage"

        internal fun backendFor(context: Context, sdk: Int): Backend =
            if (sdk >= Build.VERSION_CODES.TIRAMISU) {
                SystemBackend(context)
            } else {
                PrefsBackend(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
            }

        /** Apply the chosen language to an activity context on a phone older than Android 13. */
        fun wrap(base: Context): Context {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
            val stored = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY, null)
            return wrap(base, AppLanguages.fromStored(stored))
        }

        internal fun wrap(base: Context, tag: String?): Context {
            if (tag == null) return base
            val locale = Locale.forLanguageTag(tag)
            Locale.setDefault(locale)
            val configuration = Configuration(base.resources.configuration)
            configuration.setLocales(LocaleList(locale))
            return base.createConfigurationContext(configuration)
        }
    }

    internal class PrefsBackend(private val prefs: SharedPreferences) : Backend {
        override val recreatesActivities = false
        override fun get(): String? = prefs.getString(KEY, null)
        override fun set(tag: String?) {
            prefs.edit().apply { if (tag == null) remove(KEY) else putString(KEY, tag) }.commit()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    internal class SystemBackend(private val context: Context) : Backend {
        private val manager get() = context.getSystemService(LocaleManager::class.java)
        override val recreatesActivities = true
        override fun get(): String? =
            manager.applicationLocales.takeUnless { it.isEmpty }?.get(0)?.toLanguageTag()
        override fun set(tag: String?) {
            manager.applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }
}
