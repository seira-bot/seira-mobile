package bot.seira.companion.assistant

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/** The digital assistant app of the phone. Only the person can choose it, on a page of the system settings. */
internal object DefaultAssistant {
    /** The setting that names the assistant before Android 10, which has no roles. */
    const val LEGACY_SETTING = "assistant"

    /** False on a phone without assistant apps, for example a low-memory phone. */
    fun available(context: Context): Boolean =
        Build.VERSION.SDK_INT < 29 || roles(context)?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true

    fun isSeira(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return roles(context)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        val chosen = Settings.Secure.getString(context.contentResolver, LEGACY_SETTING) ?: return false
        return ComponentName.unflattenFromString(chosen)?.packageName == context.packageName
    }

    /** Opens the page where the person chooses the assistant. Android refuses a direct request for this role. */
    fun openSystemPage(context: Context) {
        for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) {
            val intent = Intent(action)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                return context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                // Some phones have only the general page.
            }
        }
    }

    private fun roles(context: Context): RoleManager? =
        if (Build.VERSION.SDK_INT >= 29) context.getSystemService(RoleManager::class.java) else null
}
