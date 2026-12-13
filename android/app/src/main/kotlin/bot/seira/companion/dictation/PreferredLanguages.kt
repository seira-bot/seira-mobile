package bot.seira.companion.dictation

import android.content.Context
import androidx.core.app.LocaleManagerCompat

/** The languages of the phone, the most wanted first. The language of the app does not change them. */
internal fun preferredLanguageTags(context: Context): List<String> {
    val list = LocaleManagerCompat.getSystemLocales(context)
    return buildList(list.size()) {
        for (i in 0 until list.size()) list[i]?.let { add(it.toLanguageTag()) }
    }
}
