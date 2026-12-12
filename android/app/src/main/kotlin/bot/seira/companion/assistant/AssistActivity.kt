package bot.seira.companion.assistant

import android.app.Activity
import android.os.Bundle
import bot.seira.companion.tile.NewTaskIntents

/**
 * The assistant gesture of Android: opens a new message to the chief of staff.
 *
 * Any app can send `ACTION_ASSIST`, and Android does not say who sent it. So this reads nothing from the intent, never
 * turns on the microphone, never sends a message and never starts a call. The person taps the microphone in the chat.
 */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(NewTaskIntents.intent(this))
        finish()
    }
}
