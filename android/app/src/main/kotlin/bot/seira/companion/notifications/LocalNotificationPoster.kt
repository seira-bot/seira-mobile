package bot.seira.companion.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import bot.seira.companion.R
import bot.seira.companion.avatar.AvatarImageStore
import bot.seira.companion.core.CloudComputerNotice
import bot.seira.companion.core.NotificationFrame
import bot.seira.companion.core.NotificationSink
import bot.seira.companion.core.PushAlert
import bot.seira.companion.core.Session
import bot.seira.companion.shortcuts.BotIdentity
import bot.seira.companion.shortcuts.BotShortcuts
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Local-only notifications from live/replayed notify frames. No FCM.
 * PendingIntent carries both `botId` and `threadId` — the same pair iOS puts
 * in `userInfo` — so a tap opens the exact task (the one allowed quality
 * delta vs iOS, which only presents the banner).
 */
class LocalNotificationPoster(
    context: Context,
) : NotificationSink {
    private val appContext = context.applicationContext
    private val manager = NotificationManagerCompat.from(appContext)

    init {
        ensureChannels()
    }

    private var integration: Integration? = null

    /** What a notification needs from the running app: the roster, avatars, shortcuts and a scope to wait in. */
    class Integration(
        val session: Session,
        val avatars: AvatarImageStore,
        val shortcuts: BotShortcuts,
        val scope: CoroutineScope,
    )

    fun bind(session: Session, avatars: AvatarImageStore, shortcuts: BotShortcuts, scope: CoroutineScope) {
        integration = Integration(session, avatars, shortcuts, scope)
        scope.launch(Dispatchers.Default) {
            session.state.map(ClosedAsks::signal).distinctUntilChanged().conflate().collect { clearClosedAsks(session) }
        }
    }

    /** The notifications whose own button answered them: each shows what became of the answer, so it is not cleared. */
    private val answered = ConcurrentHashMap.newKeySet<String>()

    /** Call before the answer leaves, because the answer settles the request at once. */
    fun keepForOutcome(tag: String) {
        answered.add(tag)
    }

    /** An approval or a question that was answered on any device must not stay in the shade. */
    private fun clearClosedAsks(session: Session) {
        val pairing = session.connection.value?.id ?: return
        val posted = try {
            appContext.getSystemService(NotificationManager::class.java)?.activeNotifications.orEmpty()
        } catch (_: RuntimeException) {
            return
        }
        for (entry in posted) {
            val extras = entry.notification.extras ?: continue
            val tag = entry.tag ?: continue
            if (extras.getString(EXTRA_PAIRING) != pairing) continue
            val ask = PostedAsk(
                requestId = extras.getString(EXTRA_REQUEST_ID) ?: continue,
                threadId = extras.getString(EXTRA_THREAD_ID) ?: continue,
                postedAt = entry.postTime,
            )
            if (ClosedAsks.isClosed(session.state.value, ask) && tag !in answered) manager.cancel(tag, entry.id)
        }
    }

    private fun askExtras(kind: String, threadId: String, requestId: String?, pairing: String?): Bundle = Bundle().apply {
        if (requestId == null || pairing == null || (kind != KIND_APPROVAL && kind != KIND_QUESTION)) return@apply
        putString(EXTRA_REQUEST_ID, requestId)
        putString(EXTRA_THREAD_ID, threadId)
        putString(EXTRA_PAIRING, pairing)
    }

    override fun deliver(notification: NotificationFrame, sequence: Int?) {
        if (!canPost()) return
        val bound = integration
        // The frame came from the computer on screen right now. Read it here, before
        // anything waits: the person may switch computers before the banner is tapped,
        // and the tap has to return to the computer that spoke.
        val pairing = bound?.session?.connection?.value?.id
        val tag = NotificationMapping.dedupeId(notification, sequence, pairing)
        if (bound != null && NotificationMapping.channelId(notification) == NotificationMapping.CHANNEL_DONE) {
            bound.scope.launch { postConversation(bound, notification, tag, pairing) }
            return
        }
        val builder = baseBuilder(notification, pairing)
        if (notification.kind == KIND_APPROVAL) {
            addApprovalActions(builder, notification, tag, bound, pairing)
        }
        post(tag, builder.build())
    }

    /**
     * A remote push names a title and a destination, nothing more. It offers
     * Review only: the phone holds no card for it, so Approve has nothing to answer.
     */
    fun deliverPush(alert: PushAlert) {
        if (!canPost()) return
        val channelId = NotificationMapping.channelId(alert)
        val blocking = alert.kind == KIND_APPROVAL || alert.kind == KIND_QUESTION
        val builder = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(NotificationText.anchored(alert.title))
            .setContentIntent(
                NotificationIntents.openPending(appContext, alert.botId, alert.threadId, alert.kind, alert.pairing),
            )
            .setAutoCancel(true)
            .setPriority(
                if (channelId == NotificationMapping.CHANNEL_BLOCKING) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_DEFAULT
                },
            )
            .setCategory(if (blocking) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .addExtras(askExtras(alert.kind, alert.threadId, alert.requestId, alert.pairing))
            .addAction(
                NotificationActions.reviewAction(
                    appContext,
                    appContext.getString(R.string.notification_action_review),
                    alert.botId,
                    alert.threadId,
                    alert.kind,
                    alert.pairing,
                ),
            )
        post(alert.tag, builder.build())
    }

    private fun baseBuilder(notification: NotificationFrame, pairing: String?): NotificationCompat.Builder {
        val channelId = NotificationMapping.channelId(notification)
        // Identity lives in Intent data (botId + threadId), not a hashed
        // requestCode — extras alone cannot distinguish PendingIntents.
        val intent = NotificationIntents.contentIntent(appContext, notification, pairing)
        val pending = PendingIntent.getActivity(
            appContext,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // The shade is SystemUI's window, so the app's reading-direction policy
        // has to travel inside the string. See NotificationText.
        val title = NotificationText.anchored(notification.title)
        val body = NotificationText.anchored(CloudComputerNotice.words(notification.body))
        return NotificationCompat.Builder(appContext, channelId)
            // The app's own mark, monochrome as the status bar requires.
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .addExtras(askExtras(notification.kind, notification.threadId, notification.requestId, pairing))
            .setNumber(lastBadge)
            .setPriority(
                if (NotificationMapping.isHighImportance(notification)) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_DEFAULT
                },
            )
            .setCategory(
                if (notification.isBlocking) NotificationCompat.CATEGORY_ALARM
                else NotificationCompat.CATEGORY_STATUS,
            )
    }

    private fun addApprovalActions(
        builder: NotificationCompat.Builder,
        notification: NotificationFrame,
        tag: String,
        bound: Integration?,
        pairing: String?,
    ) {
        val found = bound?.let {
            NotificationApproval.find(
                it.session.state.value,
                notification.botId,
                notification.threadId,
                notification.requestId,
            )
        }
        val requestId = found?.card?.requestId
        if (found != null && requestId != null && pairing != null) {
            builder.addAction(
                NotificationActions.approveAction(
                    appContext,
                    appContext.getString(R.string.notification_action_approve),
                    ApproveRequest(tag, notification.botId, notification.threadId, requestId, notification.title, pairing),
                ),
            )
        }
        builder.addAction(
            NotificationActions.reviewAction(
                appContext,
                appContext.getString(R.string.notification_action_review),
                notification.botId,
                notification.threadId,
                notification.kind,
                pairing,
            ),
        )
    }

    private suspend fun postConversation(
        bound: Integration,
        notification: NotificationFrame,
        tag: String,
        pairing: String?,
    ) {
        val state = bound.session.state.value
        val bot = state.bot(notification.botId)
        val inRoom = state.roomOwningTask(notification.threadId) != null
        val identity = bot?.let(BotIdentity::of)?.takeIf { !inRoom }
            ?: BotIdentity(
                botId = notification.botId,
                threadId = notification.threadId,
                name = notification.botName,
                color = bot?.color,
                avatarUrl = bot?.avatarUrl,
            )
        val avatar = bot?.let { withTimeoutOrNull(AVATAR_WAIT_MS) { bound.avatars.bitmapFor(it) } }
        val computerId = pairing
        val shortcutId = computerId?.takeIf { !inRoom }?.let { bound.shortcuts.shortcutId(it, identity.botId) }
        val person = bound.shortcuts.person(identity, shortcutId ?: "bot:${identity.botId}", avatar)
        if (shortcutId != null && computerId != null) bound.shortcuts.push(computerId, identity, avatar)

        val style = NotificationCompat.MessagingStyle(userPerson())
            .addMessage(NotificationText.anchored(CloudComputerNotice.words(notification.body)), System.currentTimeMillis(), person)
        val builder = baseBuilder(notification, pairing)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        if (pairing != null) {
            builder.addAction(
                NotificationActions.replyAction(
                    appContext,
                    appContext.getString(R.string.notification_action_reply),
                    ReplyRequest(tag, notification.botId, notification.threadId, identity.name, pairing),
                ),
            )
        }
        if (shortcutId != null) {
            builder.setShortcutId(shortcutId).setLocusId(LocusIdCompat(shortcutId))
        }
        if (canPost()) post(tag, builder.build())
    }

    private fun userPerson(): Person =
        Person.Builder().setName(appContext.getString(R.string.notification_sender_you)).build()

    fun showApprovalOutcome(request: ApproveRequest, outcome: ApprovalOutcome, failure: String? = null) {
        if (!canPost()) return
        val builder = outcomeBuilder(
            NotificationMapping.CHANNEL_BLOCKING,
            request.title.ifBlank { appContext.getString(R.string.app_name) },
            failure?.takeIf { outcome == ApprovalOutcome.FAILED } ?: appContext.getString(
                when (outcome) {
                    ApprovalOutcome.APPROVED -> R.string.notification_approved
                    ApprovalOutcome.SETTLED -> R.string.notification_approve_settled
                    ApprovalOutcome.FAILED -> R.string.notification_approve_failed
                },
            ),
            request.botId,
            request.threadId,
            KIND_APPROVAL,
            request.pairing,
        )
        if (outcome == ApprovalOutcome.APPROVED) {
            builder.setTimeoutAfter(OUTCOME_TIMEOUT_MS)
        } else {
            builder.addAction(
                NotificationActions.reviewAction(
                    appContext,
                    appContext.getString(R.string.notification_action_review),
                    request.botId,
                    request.threadId,
                    KIND_APPROVAL,
                    request.pairing,
                ),
            )
        }
        post(request.tag, builder.build())
    }

    fun showReplySent(request: ReplyRequest, text: String) {
        if (!canPost()) return
        val active = activeNotification(request.tag)
        val style = active?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
            ?: NotificationCompat.MessagingStyle(userPerson())
        style.addMessage(text, System.currentTimeMillis(), null as Person?)
        val builder = NotificationCompat.Builder(appContext, NotificationMapping.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(NotificationText.anchored(request.botName.ifBlank { appContext.getString(R.string.app_name) }))
            .setContentText(NotificationText.anchored(text))
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(NotificationIntents.openPending(appContext, request.botId, request.threadId, pairing = request.pairing))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .addAction(
                NotificationActions.replyAction(
                    appContext,
                    appContext.getString(R.string.notification_action_reply),
                    request,
                ),
            )
        active?.shortcutId?.let { builder.setShortcutId(it).setLocusId(LocusIdCompat(it)) }
        post(request.tag, builder.build())
    }

    fun showReplyFailed(request: ReplyRequest, failure: String? = null) {
        if (!canPost()) return
        val builder = outcomeBuilder(
            NotificationMapping.CHANNEL_DONE,
            request.botName.ifBlank { appContext.getString(R.string.app_name) },
            failure ?: appContext.getString(R.string.notification_reply_failed),
            request.botId,
            request.threadId,
            null,
            request.pairing,
        )
        post(request.tag, builder.build())
    }

    /**
     * Replaces a banner whose Approve or Reply cannot run because it names no computer.
     * Without this the tap does nothing and reads as a bug. The banner opens its chat
     * when it knows one.
     */
    fun showActionUnavailable(action: UnrunnableAction) {
        if (!canPost()) return
        val text = NotificationText.anchored(appContext.getString(R.string.notification_action_unavailable))
        val builder = NotificationCompat.Builder(appContext, NotificationMapping.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(NotificationText.anchored(action.title.ifBlank { appContext.getString(R.string.app_name) }))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        if (action.botId != null && action.threadId != null) {
            builder.setContentIntent(NotificationIntents.openPending(appContext, action.botId, action.threadId))
        }
        post(action.tag ?: UNAVAILABLE_TAG, builder.build())
    }

    private fun outcomeBuilder(
        channelId: String,
        title: String,
        text: String,
        botId: String,
        threadId: String,
        kind: String?,
        pairing: String,
    ): NotificationCompat.Builder {
        val anchoredText = NotificationText.anchored(text)
        return NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(NotificationText.anchored(title))
            .setContentText(anchoredText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(anchoredText))
            .setContentIntent(NotificationIntents.openPending(appContext, botId, threadId, kind, pairing))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
    }

    private fun activeNotification(tag: String): Notification? =
        try {
            appContext.getSystemService(NotificationManager::class.java)
                ?.activeNotifications
                ?.firstOrNull { it.tag == tag && it.id == NOTIFICATION_ID }
                ?.notification
        } catch (_: RuntimeException) {
            null
        }

    private fun post(tag: String, notification: Notification) {
        try {
            manager.notify(tag, NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission can be revoked between canPost() and notify(). A missed
            // local banner is safer than crashing the live companion session.
        }
    }

    override fun setBadge(count: Int) {
        // No universal launcher-badge API without a posted notification. The
        // count is attached via setNumber on real notify posts; badge-only updates
        // are a no-op so we never leave a phantom notification in the shade.
        lastBadge = maxOf(0, count)
    }

    @Volatile
    var lastBadge: Int = 0
        private set

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val system = appContext.getSystemService(NotificationManager::class.java) ?: return

        // Re-creating a channel that already exists is supposed to be a no-op
        // for anything but name/description, but a plain process restart on
        // Kate's S26+ (2026-09-09) reset a custom sound she had picked for
        // `bot_messages` — the channel's own mUserLockedFields showed
        // visibility+lights locked but *not* sound, so this call's freshly
        // built (soundless) NotificationChannel object was silently winning.
        // Only ever create each channel once; leave an existing one alone,
        // full stop, so nothing this call passes can clobber a real pick.
        if (system.getNotificationChannel(NotificationMapping.CHANNEL_BLOCKING) == null) {
            system.createNotificationChannel(
                NotificationChannel(
                    NotificationMapping.CHANNEL_BLOCKING,
                    appContext.getString(R.string.notification_channel_blocking),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = appContext.getString(R.string.notification_channel_blocking_desc)
                },
            )
        }

        if (system.getNotificationChannel(NotificationMapping.CHANNEL_DONE) == null) {
            // The legacy channel could only ever be at DEFAULT or something the
            // user explicitly lowered it to in system settings (Android caps a
            // channel at what the app first declared, so DEFAULT is the
            // ceiling). A lower importance is therefore a deliberate mute, not
            // a default — starting fresh at HIGH would silently override that
            // choice. Carry it forward; only a fresh install or an untouched
            // legacy channel gets the HIGH bump Kate asked for. This whole
            // branch only runs the one time `bot_messages` doesn't exist yet,
            // so it can't re-fire on every launch and re-decide anything.
            val legacyDone = system.getNotificationChannel(LEGACY_CHANNEL_DONE)
            val doneImportance = if (legacyDone != null &&
                legacyDone.importance < NotificationManager.IMPORTANCE_DEFAULT
            ) {
                legacyDone.importance
            } else {
                // HIGH so this pops up (heads-up banner + lock screen) with sound,
                // the way a normal messaging app does — DEFAULT only shows quietly
                // in the shade. Kate's ask (2026-09-08): every bot message, not just
                // approvals, should read as "interesting app noise" rather than sit
                // unnoticed until she happens to pull the shade down.
                NotificationManager.IMPORTANCE_HIGH
            }
            system.createNotificationChannel(
                NotificationChannel(
                    NotificationMapping.CHANNEL_DONE,
                    appContext.getString(R.string.notification_channel_done),
                    doneImportance,
                ).apply {
                    description = appContext.getString(R.string.notification_channel_done_desc)
                    // Importance isn't the only thing a person can customize on a
                    // channel — a picked sound, an intentionally silent one
                    // (sound=null), vibration, and lock-screen visibility all
                    // deserve the same carry-forward as importance above: copy
                    // them straight off the legacy channel rather than letting
                    // this constructor's plain defaults silently win. A fresh
                    // install has no legacy channel, so this is a no-op there.
                    if (legacyDone != null) {
                        setSound(legacyDone.sound, legacyDone.audioAttributes)
                        enableVibration(legacyDone.shouldVibrate())
                        vibrationPattern = legacyDone.vibrationPattern
                        lockscreenVisibility = legacyDone.lockscreenVisibility
                    }
                },
            )
        }
        // The old channel this replaced. Deleting it (rather than leaving it
        // orphaned) keeps Settings -> App notifications from showing a dead
        // "Finished work" entry alongside the new one; harmless no-op once
        // it's already gone.
        system.deleteNotificationChannel(LEGACY_CHANNEL_DONE)

        if (system.getNotificationChannel(NotificationMapping.CHANNEL_ROUTINE_FAILED) == null) {
            system.createNotificationChannel(
                NotificationChannel(
                    NotificationMapping.CHANNEL_ROUTINE_FAILED,
                    appContext.getString(R.string.notification_channel_routine),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = appContext.getString(R.string.notification_channel_routine_desc)
                },
            )
        }
    }

    /** True when the platform will accept a notification post right now. */
    fun canPost(): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** True when a runtime POST_NOTIFICATIONS request is still required. */
    fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= 33 && !canPost()

    companion object {
        const val EXTRA_THREAD_ID = "openmaus.threadId"
        const val EXTRA_BOT_ID = "openmaus.botId"
        const val EXTRA_KIND = "openmaus.kind"
        const val EXTRA_PAIRING = "openmaus.pairing"
        const val EXTRA_REQUEST_ID = "openmaus.requestId"

        /** Where the message goes when the tapped banner carried no tag to replace. */
        const val UNAVAILABLE_TAG = "openmaus.action-unavailable"

        private const val KIND_APPROVAL = "approval"
        private const val KIND_QUESTION = "question"
        private const val NOTIFICATION_ID = 0
        private const val AVATAR_WAIT_MS = 1_500L
        private const val OUTCOME_TIMEOUT_MS = 5_000L

        /** Permission string for the UI pass's launcher contract. */
        const val POST_NOTIFICATIONS_PERMISSION = Manifest.permission.POST_NOTIFICATIONS

        /** The channel id [NotificationMapping.CHANNEL_DONE] replaced. See its kdoc. */
        private const val LEGACY_CHANNEL_DONE = "done"
    }
}
