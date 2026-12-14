package bot.seira.companion.phoneapps

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.seira.companion.MainActivity
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import bot.seira.companion.character.SeiraCharacter
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.SeiraLook
import bot.seira.companion.locale.AppLanguage
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.SeiraType
import kotlinx.coroutines.delay

/**
 * The ring screen of a call that a bot set, also over the lock screen. Not exported: only the notification of this app
 * opens it, so no other app can answer.
 */
class IncomingCallActivity : ComponentActivity() {
    private val center: ReminderCenter? get() = (application as? SeiraApp)?.phoneApps?.reminders
    private var answering = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        enableEdgeToEdge()
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (this.intent.data != intent.data) answering = false
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent) {
        val center = center
        val id = intent.data?.lastPathSegment
        val due = intent.data?.reminderDue()
        if (center == null || id == null || due == null) return finish()
        if (intent.action == ACTION_ANSWER) return answer(center, id, due)
        val saved = center.reminders.value.firstOrNull { it.id == id && it.due == due } ?: return finish()
        val bot = (application as? SeiraApp)?.session?.state?.value?.talkChief()?.takeIf { otherComputer(this, saved) == null }
        val caller = callerName(this, saved)
        setContent {
            val ringing by center.ringing.collectAsState()
            val call = ringing?.takeIf { it.id == id && it.due == due }
            LaunchedEffect(id, due, call == null) { if (call == null && !answering) finish() }
            LaunchedEffect(id, due) {
                delay(ReminderCenter.RING_MS)
                if (!answering) center.missed(id, due)
            }
            CompanionTheme {
                IncomingCallScreen(
                    caller = caller,
                    look = bot?.let(SeiraLook::from) ?: SeiraLook.SEIRA,
                    reason = call?.title?.takeIf { !locked() },
                    onAnswer = { answer(center, id, due) },
                    onDecline = { center.done(id, due) },
                )
            }
        }
    }

    /**
     * Stops the ring at once. The call counts as answered only when the phone is unlocked. A bot can cancel or move the
     * call before that, so the answer is for the call that rang at [due] and for no other.
     */
    private fun answer(center: ReminderCenter, id: String, due: Long) {
        if (answering) return
        if (!center.silenceCall(id, due)) return finish()
        answering = true
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isKeyguardLocked) return openCall(center, id, due)
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = openCall(center, id, due)

                override fun onDismissCancelled() = miss(center, id, due)

                override fun onDismissError() = miss(center, id, due)
            },
        )
    }

    private fun openCall(center: ReminderCenter, id: String, due: Long) {
        if (intent.data != reminderUri(id, due)) return
        val computer = center.answer(id, due)?.connectionId ?: return finish()
        IncomingCallAnswer.request(computer)
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    private fun miss(center: ReminderCenter, id: String, due: Long) {
        center.missed(id, due)
        if (intent.data == reminderUri(id, due)) finish()
    }

    private fun locked(): Boolean = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    @Suppress("DEPRECATION")
    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        const val ACTION_RING = "bot.seira.companion.call.RING"
        const val ACTION_ANSWER = "bot.seira.companion.call.ANSWER"

        fun intent(context: Context, action: String, call: PhoneReminder): Intent =
            Intent(context, IncomingCallActivity::class.java)
                .setAction(action)
                .setData(reminderUri(call.id, call.due))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
internal fun IncomingCallScreen(caller: String, look: SeiraLook, reason: String?, onAnswer: () -> Unit, onDecline: () -> Unit) {
    val colors = Seira.colors
    Column(
        modifier = Modifier.fillMaxSize().background(colors.call.app).safeDrawingPadding().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        SeiraCharacter(look = look, size = 156.dp, sway = true)
        Spacer(Modifier.height(16.dp))
        Text(caller, style = SeiraType.title2, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.phone_call_incoming), style = SeiraType.body, color = colors.ink2)
        if (reason != null) {
            Spacer(Modifier.height(16.dp))
            Text(
                reason,
                style = SeiraType.body,
                color = colors.ink,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.weight(2f))
        Row(Modifier.fillMaxWidth().padding(bottom = 44.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            CallButton(stringResource(R.string.phone_call_decline), SeiraIcons.PhoneOff, colors.call.danger, onDecline)
            CallButton(stringResource(R.string.phone_call_answer), SeiraIcons.Phone, colors.success, onAnswer)
        }
    }
}

@Composable
private fun CallButton(label: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(72.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Text(label, style = SeiraType.callout, color = Seira.colors.ink)
    }
}
