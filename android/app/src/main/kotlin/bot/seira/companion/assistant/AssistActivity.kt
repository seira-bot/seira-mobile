package bot.seira.companion.assistant

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.Chat
import bot.seira.companion.dictation.SpeechDictation
import bot.seira.companion.dictation.preferredLanguageTags
import bot.seira.companion.locale.AppLanguage
import bot.seira.companion.notifications.LocalNotificationPoster
import bot.seira.companion.notifications.NotificationIntents
import bot.seira.companion.tile.NewTaskIntents
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.walkie.WalkieTarget
import bot.seira.companion.widget.WidgetSnapshotStore

/**
 * The assistant gesture of Android: a panel on top of the current app for a message to the chief of staff.
 *
 * Any app can send `ACTION_ASSIST`, and Android does not say who sent it. So this reads nothing from the intent, turns on
 * the microphone only when the person taps Talk, sends nothing before Send and never starts a call. It shows nothing on a
 * locked phone.
 */
class AssistActivity : ComponentActivity() {
    /** The panel was on the screen, so leaving it closes it. Behind the lock screen it waits for the unlock. */
    private var shown = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val composer = NewTaskIntents.intent(this)
        val threadId = composer.getStringExtra(LocalNotificationPoster.EXTRA_THREAD_ID)
        val app = applicationContext as? SeiraApp
        val ready = threadId != null && DefaultAssistant.isSeira(this) && app?.permissions?.recordAudioGranted() == true
        if (app == null || !ready) {
            startActivity(composer)
            finish()
            return
        }
        // The system restores a panel whose words are gone.
        if (savedInstanceState != null) return finish()
        if (locked()) unlock()
        showPanel(app)
    }

    private fun showPanel(app: SeiraApp) {
        enableEdgeToEdge()
        val dictation = SpeechDictation(
            context = this,
            hasRecordAudio = { app.permissions.recordAudioGranted() },
            requestRecordAudio = { it(app.permissions.recordAudioGranted()) },
            preferredLanguages = { preferredLanguageTags(this) },
            chosenLanguage = { app.chatPreferences.voiceLanguage.value },
        )
        val saved = WidgetSnapshotStore.forContext(this).read()?.let { snapshot ->
            snapshot.chief?.let { WalkieTarget(snapshot.connectionId, it.botId, it.threadId, it.name) }
        }
        setContent {
            val themeMode by app.chatPreferences.themeMode.collectAsState()
            CompanionTheme(mode = themeMode) {
                AssistPanel(
                    session = app.session,
                    dictation = dictation,
                    calls = app.liveCalls.state,
                    preferences = app.chatPreferences,
                    avatars = app.avatars,
                    saved = saved,
                    onOpenChat = ::openChat,
                    onClose = ::finish,
                )
            }
        }
    }

    private fun openChat(chat: Chat.BotChat) {
        startActivity(
            NotificationIntents.openIntent(this, chat.bot.id, chat.bot.threadId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }

    private fun locked() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun unlock() {
        getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissCancelled() = finish()
                override fun onDismissError() = finish()
            },
        )
    }

    /** The gesture again closes the panel. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (!locked()) shown = true
    }

    override fun onStop() {
        super.onStop()
        if (shown) finish()
    }
}
