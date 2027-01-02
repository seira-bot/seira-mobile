package bot.seira.companion.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.widget.Toast
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import bot.seira.companion.core.Routine
import bot.seira.companion.core.RoutineRunLocation
import bot.seira.companion.core.RoutineSchedule
import bot.seira.companion.core.Session
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import bot.seira.companion.ui.theme.GlassCircleButton
import bot.seira.companion.ui.theme.SeiraIcons
import bot.seira.companion.ui.theme.BottomFade
import bot.seira.companion.ui.theme.Seira
import androidx.compose.ui.res.stringResource

import androidx.activity.compose.BackHandler
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import bot.seira.companion.BuildConfig
import bot.seira.companion.R
import bot.seira.companion.audio.MicrophoneAccess
import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.AttachmentPolicy
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotSkill
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.CallModeRules
import bot.seira.companion.core.Chat
import bot.seira.companion.core.SignInOpenTarget
import bot.seira.companion.core.ComposerMention
import bot.seira.companion.core.ComposerQuestion
import bot.seira.companion.core.TeachGate
import bot.seira.companion.core.TypedAnswerResult
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.LocalMessageLink
import bot.seira.companion.core.PendingMessageAttachment
import bot.seira.companion.core.QueuedSend
import bot.seira.companion.core.NextMessage
import bot.seira.companion.core.QuickReplyContext
import bot.seira.companion.core.SuggestedReplies
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Dictation
import bot.seira.companion.core.DisplayedMessageAttachment
import bot.seira.companion.core.DownloadedFile
import bot.seira.companion.core.FailedTurnActions
import bot.seira.companion.core.Message
import bot.seira.companion.core.ThreadRef
import bot.seira.companion.core.TranscriptRow
import bot.seira.companion.core.liveNarration
import bot.seira.companion.core.showsTyping
import bot.seira.companion.core.target
import bot.seira.companion.core.ModelSelection
import bot.seira.companion.core.transcriptRows
import bot.seira.companion.ui.chat.ChatAdvanced
import bot.seira.companion.ui.chat.RoomThreadRules
import bot.seira.companion.ui.chat.RoomThreadPills
import bot.seira.companion.ui.chat.LocalRoomThreadPills
import bot.seira.companion.ui.chat.ChatDaySeparators
import bot.seira.companion.ui.chat.ChatFindBar
import bot.seira.companion.ui.chat.ChatFindRules
import bot.seira.companion.ui.chat.ChatMembers
import bot.seira.companion.ui.chat.ChatMembersSheet
import bot.seira.companion.ui.chat.ChatMenuItem
import bot.seira.companion.ui.chat.ChatMenuRules
import bot.seira.companion.ui.chat.ChatMenuSheet
import bot.seira.companion.ui.chat.ComposerTool
import bot.seira.companion.ui.chat.ContextPanel
import bot.seira.companion.ui.chat.RenameThreadDialog
import bot.seira.companion.ui.chat.composer.ComposerCommands
import bot.seira.companion.ui.chat.DayKind
import bot.seira.companion.ui.chat.FindHighlight
import bot.seira.companion.ui.chat.LocalFindHighlights
import bot.seira.companion.ui.chat.LocalReplyHandler
import bot.seira.companion.ui.chat.LocalReplyQuotes
import bot.seira.companion.ui.chat.ReplyQuotes
import bot.seira.companion.ui.chat.ReplyQuote
import bot.seira.companion.ui.chat.ReplyTarget
import bot.seira.companion.ui.chat.composer.ApprovalModeSheet
import bot.seira.companion.ui.chat.composer.CallModeSheet
import bot.seira.companion.ui.chat.composer.ComposerHint
import bot.seira.companion.ui.chat.composer.ComposerPlus
import bot.seira.companion.ui.chat.composer.GoalChip
import bot.seira.companion.ui.chat.composer.ModeChip
import bot.seira.companion.ui.chat.composer.QueuedSteering
import bot.seira.companion.ui.chat.composer.WorksOnSheet
import bot.seira.companion.ui.chat.composer.rememberWorksOnRow
import bot.seira.companion.core.approvalModeIn
import bot.seira.companion.ui.chat.WorkFold
import bot.seira.companion.ui.usage.PlanUsageRules
import bot.seira.companion.ui.usage.PlanUsageSheet
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One conversation: the transcript, the approval cards, and the composer — the
 * port of `ios/App/ChatView.swift`.
 *
 * The transcript is whatever the harness folded — settled text, tool chips,
 * option cards, screenshots. This renders those and nothing else; it does not
 * re-derive anything from provider events, because the server already did that
 * and having two folds is how two clients start disagreeing.
 *
 * The chrome floats: back and the bot's computer on a strip that fades into the
 * transcript, the bot's face and name over it, and the composer below. Everything
 * else scrolls underneath, which is what makes the conversation the screen.
 */
@Composable
fun ChatScreen(
    destination: Destination.Conversation,
    onResolved: (ChatTarget) -> Unit,
    onBack: () -> Unit,
    onOpenComputer: (String) -> Unit,
    onOpenOverview: (String) -> Unit,
    /**
     * True while this conversation is still on the navigator stack (including
     * under Computer). Used on dispose to keep the in-memory draft across a
     * push and drop it after a pop that removed the chat.
     */
    retainsDraft: (chatId: String) -> Boolean = { false },
    /** An "Opened thread" chip pointing at another bot pushes that chat. */
    onOpenChat: (Chat) -> Unit = {},
    /** "Threads" in the + sheet, the menu or the header pill opens the owner's thread list. */
    onOpenThreads: (Chat) -> Unit = {},
    callsEnabled: Boolean = BuildConfig.LIVE_CALLS,
    /** A sign-in card for the built-in browser opens that bot's browser screen. */
    onOpenBrowser: (String) -> Unit = {},
    /** The menu's Activity row opens the bot's profile on its Activity tab. */
    onOpenActivity: (String) -> Unit = {},
    onOpenAiUsage: () -> Unit = {},
    /** Open on a place card; null draws the card without the button. */
    onOpenPlace: ((Destination) -> Unit)? = null,
) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()

    // A notification tap at a cold start arrives before the fleet is hydrated,
    // and so does a navigation stack restored after the process was killed: wait
    // for it rather than concluding the chat is gone and bouncing back to the
    // roster, which would make the tap open nothing.
    val resolution = remember(state, destination) {
        ThreadResolution.resolve(state, destination)
    }
    when (resolution) {
        ThreadResolution.Result.Waiting -> OpeningThread(onBack)
        ThreadResolution.Result.Gone -> LaunchedEffect(destination) { onBack() }
        // The live chat record, so busy/unread stay current as frames land.
        is ThreadResolution.Result.Open -> {
            // Resolve the owner without changing the task named by the destination.
            val resolved = (destination as? Destination.Thread)?.let { resolution.chat.target }
            LaunchedEffect(resolved) { if (resolved != null) onResolved(resolved) }
            val signInOpen = remember(onOpenBrowser, onOpenComputer) {
                SignInOpen { botId, target ->
                    when (target) {
                        SignInOpenTarget.BrowserScreen -> onOpenBrowser(botId)
                        SignInOpenTarget.ComputerScreen -> onOpenComputer(botId)
                    }
                }
            }
            CompositionLocalProvider(LocalSignInOpen provides signInOpen, LocalUiPlaceOpener provides onOpenPlace) {
                LoadedChat(resolution.chat, state, onBack, onOpenComputer, onOpenOverview, retainsDraft, onResolved, onOpenChat, onOpenThreads, callsEnabled, onOpenActivity, onOpenAiUsage)
            }
        }
    }
}

/** The transcript is on its way. Leaving is still possible while it is. */
@Composable
private fun OpeningThread(onBack: () -> Unit) {
    val latestOnBack by rememberUpdatedState(onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            // The wait answers the swipe too: the reader changed their mind
            // about this thread, and should not have to wait for it to load
            // to say so.
            .horizontalBackSwipe(onBack = { latestOnBack() }),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassCircleButton(
                icon = SeiraIcons.ChevronLeft,
                contentDescription = stringResource(R.string.mobile_back_b52b36b7),
                onClick = onBack,
            )
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun LoadedChat(
    chat: Chat,
    state: CompanionState,
    onBack: () -> Unit,
    onOpenComputer: (String) -> Unit,
    onOpenOverview: (String) -> Unit,
    retainsDraft: (chatId: String) -> Boolean,
    onSelectTask: (ChatTarget) -> Unit,
    onOpenChat: (Chat) -> Unit,
    onOpenThreads: (Chat) -> Unit,
    callsEnabled: Boolean,
    onOpenActivity: (String) -> Unit,
    onOpenAiUsage: () -> Unit,
) {
    // This screen's selected task, independent of the desktop's selection.
    val threadId = chat.threadId
    val chatId = chat.id
    val draftKey = chat.threadId
    val environment = LocalCompanion.current
    val session = environment.session
    val dictation = environment.dictation
    val chatDrafts = environment.chatDrafts
    val liveCalls = environment.liveCalls
    val liveCall by liveCalls.state.collectAsState()
    var showingLiveSettings by remember { mutableStateOf(false) }
    // The call that waits on this phone's first-call disclosure.
    var pendingLiveCall by remember(chatId, threadId) { mutableStateOf<PendingLiveCall?>(null) }
    fun startLiveCall(call: PendingLiveCall) =
        liveCalls.start(call.botId, call.threadId, call.botName, MicrophoneAccess { environment.mic.ensure(it) }, call.runtime, call.access)
    val callEpoch by session.runtimeEpoch.collectAsState()
    LaunchedEffect(callEpoch) { pendingLiveCall = pendingLiveCall?.takeIf { call -> call.stillServed(session) } }
    // A call holds the microphone in every chat, not only its own: the manager
    // is app-scoped and the call runs on while the person reads another chat,
    // where dictation's audio focus would end it as "another app took the audio".
    val callHoldsMic = liveCall.holdsMedia
    LaunchedEffect(callHoldsMic) { if (callHoldsMic) dictation.stop() }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var threadOpenJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(threadId) {
        onDispose { threadOpenJob?.cancel() }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    // Words this computer is holding until the running turn settles.
    val queuedSends = state.pendingQueued[threadId].orEmpty()
    val steeringInstanceIds by session.steeringInstanceIds.collectAsState()
    // Whether this bot's engine can take a message INTO the running turn.
    // Unknown reads as false, which is the promise that is always safe to
    // make: the message will be sent, just not necessarily right now.
    val steerTarget = (chat as? Chat.BotChat)?.bot
    val engineCanSteer = steerTarget?.modelSelection?.instanceId
        ?.let { it in steeringInstanceIds }
        ?: false
    val planSnapshot by environment.planUsage.snapshot.collectAsState()
    val planConnection by session.connection.collectAsState()
    val planEngines = planSnapshot?.takeIf { it.connectionId == planConnection?.id }?.report?.engines.orEmpty()
    val limitWarning = remember(planEngines, steerTarget?.modelSelection?.instanceId) {
        PlanUsageRules.warning(planEngines, steerTarget?.modelSelection?.instanceId)
    }
    var showingPlanUsage by remember(threadId) { mutableStateOf(false) }
    val planStatus by session.status.collectAsState()
    LaunchedEffect(threadId, planConnection?.id, planStatus == Session.Status.Live) {
        if (planStatus == Session.Status.Live && session.canAdminister && !session.aiUsageHidden) {
            environment.planUsage.refresh(planConnection?.id) { session.aiUsage() }
        }
    }
    var steering by remember(threadId) { mutableStateOf(false) }
    LaunchedEffect(queuedSends.size, chat.busy) {
        if (queuedSends.isEmpty() || !chat.busy) steering = false
    }
    LaunchedEffect(steering) {
        if (steering) {
            delay(20_000)
            steering = false
        }
    }
    var showingTasks by remember { mutableStateOf(false) }
    var showingSchedule by remember(chatId) { mutableStateOf(false) }
    var creatingThread by remember(chatId) { mutableStateOf(false) }
    var showingPlus by remember(threadId) { mutableStateOf(false) }
    var showingMode by remember(threadId) { mutableStateOf(false) }
    var modeShownFor by remember(threadId) { mutableStateOf<Session.RuntimeBinding?>(null) }
    var worksOnShownFor by remember(threadId) { mutableStateOf<Session.RuntimeBinding?>(null) }
    var callModeShownFor by remember(threadId) { mutableStateOf<Session.RuntimeBinding?>(null) }
    val advanced by environment.chatPreferences.advancedMode.collectAsState()
    val formatRow by environment.chatPreferences.formatRow.collectAsState()
    var renaming by remember(threadId) { mutableStateOf<RenameDraft?>(null) }
    var contextShownFor by remember(chatId, threadId) { mutableStateOf<Session.AccessBinding?>(null) }
    val clipboard = LocalClipboard.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val attachmentDraft = remember(draftKey, chatDrafts) {
        chatDrafts.register(chatId, draftKey)
        chatDrafts.attachments(draftKey)
    }
    val attachments = attachmentDraft.items
    var preparingAttachments by attachmentDraft.preparing
    var sendingMessage by attachmentDraft.sending
    var attachmentError by attachmentDraft.error
    val steerResources = LocalContext.current.resources
    val steerNow: (QueuedSend) -> Unit = { queued ->
        haptics.play(HapticCue.SELECT)
        dictation.stop()
        steering = true
        scope.launch {
            val outcome = try {
                QueuedSteering.steer(queued, chat, session::steerQueued)
            } finally {
                steering = false
            }
            QueuedSteering.messageRes(outcome)?.let { attachmentError = steerResources.getString(it) }
        }
    }
    // A notification can change owners while the system picker is open.
    // Its result still belongs to the draft that launched it.
    var pickerDraft by remember { mutableStateOf(attachmentDraft) }
    // A bot-linked file on its way from the computer, and where it landed.
    var openingFileName by remember(threadId) { mutableStateOf<String?>(null) }
    var fileOpenError by remember(threadId) { mutableStateOf<String?>(null) }
    var filePreview by remember(threadId) { mutableStateOf<FilePreviewItem?>(null) }
    var fileDownloadJob by remember(threadId) { mutableStateOf<Job?>(null) }
    val filePreviews = remember(context) { FilePreviews(context) }
    DisposableEffect(filePreviews) {
        onDispose {
            fileDownloadJob?.cancel()
            filePreviews.clear()
        }
    }
    DisposableEffect(filePreviews, threadId) {
        onDispose {
            // LoadedChat follows the bot when its task changes. Invalidate the
            // old request and its published preview as one lifecycle step; a
            // late completion can no longer write into the next task's UI.
            filePreviews.invalidateCurrent()
            fileDownloadJob?.cancel()
        }
    }
    val canAddAttachment = AttachmentImportRules.canAdd(attachments.size, preparingAttachments, sendingMessage)

    suspend fun importInto(target: ChatDraftHolder.Attachments, count: Int, read: suspend (Int, Int) -> PendingMessageAttachment) {
        if (target.preparing.value || target.sending.value) return
        val existing = target.items.toList()
        if (count > AttachmentPolicy.MAXIMUM_ITEMS - existing.size) {
            target.error.value = AttachmentImportRules.TOO_MANY
            return
        }
        target.preparing.value = true
        target.error.value = null
        val imported = mutableListOf<PendingMessageAttachment>()
        var kept = false
        try {
            for (index in 0 until count) {
                val remaining = AttachmentImportRules.remainingBytes(existing + imported)
                withContext(Dispatchers.IO) { imported += read(index, remaining) }
                AttachmentPolicy.validate(existing + imported)
            }
            target.items += imported
            kept = true
            haptics.play(HapticCue.SELECT)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            target.error.value = error.message ?: "Couldn't add that attachment."
        } finally {
            if (!kept) imported.forEach(PendingMessageAttachment::discard)
            target.preparing.value = false
        }
    }

    val videoCopies = remember(context) { ComposerVideos.directory(context.cacheDir) }
    val pickPhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AttachmentPolicy.MAXIMUM_ITEMS),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val target = pickerDraft
        scope.launch {
            importInto(target, uris.size) { index, remaining ->
                AttachmentImport.readPicked(context.contentResolver, uris, index, remaining, videoCopies)
            }
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pickerDraft
        scope.launch {
            importInto(target, 1) { _, remaining ->
                AttachmentImport.readDocument(context.contentResolver, uri, remaining, videoCopies)
            }
        }
    }

    // The camera writes into the app's own cache through the file provider, so
    // no storage permission is asked for and the photo is deleted once it is attached.
    val hasCamera = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    var captureUri by remember { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val uri = captureUri
        captureUri = null
        val target = pickerDraft
        if (!taken || uri == null) {
            CameraCapture.clear(context)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                importInto(target, 1) { index, remaining ->
                    AttachmentImport.readPhoto(context.contentResolver, uri, index, 1, remaining)
                }
            } finally {
                CameraCapture.clear(context)
            }
        }
    }
    fun capturePhoto() {
        pickerDraft = attachmentDraft
        val uri = CameraCapture.newUri(context)
        captureUri = uri
        try {
            takePicture.launch(uri)
        } catch (_: ActivityNotFoundException) {
            captureUri = null
            CameraCapture.clear(context)
        }
    }

    /** Every computer-local attachment takes the authenticated message-file route. */
    fun openFile(
        path: String,
        message: Message,
        prepared: DownloadedFile? = null,
        preferredName: String? = null,
        cacheResult: Boolean = false,
    ) {
        val requestGeneration = filePreviews.beginRequest()
        val requestedThreadId = threadId
        fileDownloadJob?.cancel()
        fileOpenError = null
        openingFileName = preferredName ?: prepared?.filename ?: FilePreviewRules.nameForOpening(path)
        fileDownloadJob = scope.launch {
            val fetched = prepared ?: session.downloadFile(
                requestedThreadId,
                message.id,
                path,
                cacheResult = cacheResult,
            )
            if (!filePreviews.isCurrent(requestGeneration)) return@launch
            openingFileName = null
            if (fetched == null) {
                fileOpenError = session.actionError ?: "Couldn't open that file. Try again."
                session.actionError = null
                return@launch
            }
            val item = try {
                // The tag's display name labels the card only. Materialising
                // and sharing must use the canonical Content-Disposition name
                // returned by the scoped download route.
                withContext(Dispatchers.IO) { filePreviews.store(fetched, requestGeneration) }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Throwable) {
                if (!filePreviews.isCurrent(requestGeneration)) return@launch
                fileOpenError = "The downloaded file couldn't be previewed."
                return@launch
            } ?: return@launch
            if (!filePreviews.isCurrent(requestGeneration)) return@launch
            filePreview = item
        }
    }

    // A tapped link in a bot reply: the web goes to the system, a desktop path
    // comes back through the computer, anything else is refused out loud.
    fun openLink(url: String, message: Message) {
        when (val target = LocalMessageLink.resolve(url)) {
            is LocalMessageLink.Web -> runCatching { uriHandler.openUri(target.url) }
                .onFailure { fileOpenError = "This link can't be opened on this phone." }
            is LocalMessageLink.DesktopFile -> openFile(target.path, message)
            null -> fileOpenError = "This link can't be opened securely."
        }
    }

    fun openAttachment(
        attachment: DisplayedMessageAttachment,
        message: Message,
        downloaded: DownloadedFile?,
    ) = openFile(
        attachment.path,
        message,
        downloaded,
        preferredName = attachment.name,
        cacheResult = attachment.fileFamily != DisplayedMessageAttachment.FileFamily.VIDEO,
    )

    // A chip that opened a thread on this bot switches this screen in place,
    // the way a thread row does; one that opened a thread on a teammate pushes
    // that chat.
    fun openThread(ref: ThreadRef) {
        threadOpenJob?.cancel()
        threadOpenJob = scope.launch {
            val bot = session.openThread(ref) ?: return@launch
            if (bot.id == chatId) onSelectTask(ChatTarget.Bot(bot.id, bot.threadId)) else onOpenChat(Chat.BotChat(bot))
        }
    }
    val focusedMessageId by session.focusedMessageId.collectAsState()

    val dictationListening by dictation.isListening.collectAsState()
    val dictationStarting by dictation.isStarting.collectAsState()
    val dictationError by dictation.error.collectAsState()
    val dictationLocked = dictationListening || dictationStarting

    val rawTranscript = remember(state, threadId) { state.visibleTranscript(threadId) }
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val quickReplies by environment.chatPreferences.quickReplies.collectAsState()
    // The source transcript stays intact for approvals, mascot state and
    // pagination. Only the rendered rows fold activity according to the local
    // preference, so changing the choice never mutates server state.
    // At Hidden, what a working bot has said so far in this turn is left out of
    // the rows and shown as one grey status line above the composer instead.
    val live = remember(rawTranscript, activityDetail, chat.busy) {
        liveNarration(rawTranscript, chat.busy, activityDetail)
    }
    val isRoom = chat is Chat.RoomChat
    // A room shows a thread reply only when it was also sent to the room; the rest live in the thread view.
    fun roomLines(lines: List<Message>): List<Message> =
        if (isRoom) lines.filter(RoomThreadRules::shownInRoom) else lines
    val transcript = remember(rawTranscript, activityDetail, live, isRoom) {
        WorkFold.rows(
            roomLines(if (live.hiddenIds.isEmpty()) rawTranscript else rawTranscript.filterNot { it.id in live.hiddenIds }),
            activityDetail,
        )
    }
    var openThreadRoot by rememberSaveable(threadId) { mutableStateOf<String?>(null) }
    var threadTakesFocus by remember(threadId) { mutableStateOf(false) }
    fun openRoomThread(rootId: String, takesFocus: Boolean = false) {
        focusManager.clearFocus()
        threadTakesFocus = takesFocus
        openThreadRoot = rootId
    }
    val startsThreads = isRoom && (chat as? Chat.RoomChat)?.room?.dm != true
    val threadPills = remember(threadId, rawTranscript, isRoom, startsThreads) {
        if (isRoom) {
            RoomThreadPills(
                loaded = RoomThreadRules.loadedReplies(rawTranscript),
                open = { openRoomThread(it) },
                reply = if (startsThreads) { { openRoomThread(it, takesFocus = true) } } else null,
            )
        } else {
            null
        }
    }
    var expandedTurns by remember(threadId) { mutableStateOf(emptySet<String>()) }
    var replyTarget by remember(threadId) { mutableStateOf<ReplyTarget?>(null) }
    var finding by remember(threadId) { mutableStateOf(false) }
    var findQuery by remember(threadId) { mutableStateOf("") }
    var findIndex by remember(threadId) { mutableIntStateOf(-1) }
    var showingMenu by remember(threadId) { mutableStateOf(false) }
    var showingMembers by remember(threadId) { mutableStateOf(false) }
    var showingModel by remember(threadId) { mutableStateOf(false) }
    val findHits = remember(transcript, findQuery, finding) {
        if (finding) ChatFindRules.hits(ChatFindRules.shownMessages(transcript), findQuery) else emptyList()
    }
    val findHighlights = remember(findHits, findIndex) {
        findHits.mapIndexed { position, id ->
            id to if (position == findIndex) FindHighlight.ACTIVE else FindHighlight.MATCH
        }.toMap()
    }
    var revealedTurnMessageId by remember(threadId) { mutableStateOf<String?>(null) }
    val codeActivity = remember(rawTranscript) { QuickReplyContext.hasCodeActivity(rawTranscript) }
    val suggestedReplies = remember(rawTranscript) { SuggestedReplies.forTranscript(rawTranscript) }
    val predictiveChips = remember(quickReplies, codeActivity, suggestedReplies) {
        PredictiveChip.row(
            SuggestedReplies.composerChips(emptyList(), QuickReplyContext.chips(quickReplies, codeActivity))
                .filterNot { c -> suggestedReplies.any { it.prompt.trim().equals(c.prompt.trim(), true) } },
        )
    }
    val streaming = state.streaming[threadId]
    val reasoning = state.reasoning[threadId]
    // The typing bubble's rule, shared with iOS (core TurnTail): busy, not
    // waiting on you, and the last row on screen is not a finished reply.
    val typing = remember(chat, rawTranscript, live, streaming.isNullOrEmpty(), reasoning.isNullOrEmpty()) {
        chat.showsTyping(
            rawTranscript, live.hiddenIds,
            streaming = !streaming.isNullOrEmpty() || !reasoning.isNullOrEmpty(),
        )
    }
    // Stream, then reasoning, then the typing bubble — the order in
    // `ChatView.swift`, and the reason it is a rule rather than three `if`s here.
    val tail = LiveTail.of(
        streaming = streaming, reasoning = reasoning, busy = chat.busy, detail = activityDetail, typing = typing,
    )
    val liveText = streaming?.takeIf { tail == TranscriptTail.STREAM }
    val liveStatus = if (chat.busy && activityDetail == ActivityDetail.HIDDEN) {
        live.latest
    } else {
        null
    }
    val liveReasoning = reasoning?.takeIf { tail == TranscriptTail.REASONING }
    val hasMore = state.hasMore[threadId] == true
    // What stops the predictive chips from covering the one question on screen
    // that only a person can answer.
    val pendingApproval = remember(rawTranscript) {
        ComposerAccessories.hasPendingApproval(rawTranscript)
    }
    val lastTurnFailed = remember(rawTranscript) { FailedTurnActions.lastTurnFailed(rawTranscript) }
    val nextMessages = remember(rawTranscript, chat.busy, pendingApproval, lastTurnFailed) {
        if (pendingApproval || lastTurnFailed) emptyList() else NextMessage.choices(rawTranscript, chat.busy)
    }
    // The one open question a typed line answers. A bot blocked on its
    // question never reads a line steered into its turn, so while exactly one
    // question waits (and nothing is attached) Send answers it instead.
    val composerQuestion = remember(rawTranscript, chat.name, attachments.isEmpty()) {
        ComposerQuestion.target(rawTranscript, chat.name, hasAttachments = attachments.isNotEmpty())
    }

    // One live composer per thread, including when an upload finishes after
    // switching away and back. Only typed text enters saved instance state;
    // dictation and attachments remain memory-only. Back clears this owner's
    // drafts, while a Computer push retains them.
    val heldOnEntry = remember(draftKey, chatDrafts) { chatDrafts.get(draftKey) }
    // Hoist the saver: building it inline in rememberSaveable reallocates the
    // Saver + both lambdas on every LoadedChat recomposition (partials included).
    val composerSaver = remember(draftKey, chatDrafts) {
        ChatComposerDraft.saver(draftKey, chatDrafts)
    }
    val composer = rememberSaveable(draftKey, chatDrafts, saver = composerSaver) {
        chatDrafts.composer(
            draftKey,
            initialSaveable = heldOnEntry?.typedSnapshot.orEmpty(),
        )
    }
    val draft = composer.text
    // The command HUD opens from the button *or* from a draft that starts with a
    // slash — and typing anything else closes it again. iOS drives that from
    // `onChange(of: draft)`, which fires however the draft moved, so the rule
    // lives in the one funnel every draft change goes through rather than in the
    // text field's callback alone.
    //
    // Seeded from the restored draft rather than from `false`: coming back from
    // Computer, or from a process death, is a mount and not an edit, so nothing
    // would ever re-apply the rule to a `/dif` that is already in the field.
    // Closing the HUD by hand still sticks — the seed runs once per mount, and
    // `remember` does not re-run it.
    var hudOpen by remember(draftKey, chatDrafts) {
        mutableStateOf(SlashCommands.openOnEntry(composer.text))
    }
    val threadReplies = rememberSaveable(
        draftKey, chatDrafts, saver = remember(draftKey, chatDrafts) { ThreadReplyDrafts.saver(draftKey, chatDrafts) },
    ) { chatDrafts.threadReplies(draftKey) }
    val listState = rememberLazyListState()

    fun publishFrom(composerDraft: ChatComposerDraft) {
        hudOpen = SlashCommands.opensOnDraft(composerDraft.text)
    }

    // Bind dictation to this chat's lifecycle: leaving the screen (including
    // pushing Computer) and process background both stop capture.
    DisposableEffect(lifecycleOwner, threadId) {
        dictation.bind(lifecycleOwner)
        onDispose { dictation.unbind(lifecycleOwner) }
    }

    // Drop the in-memory entry when the chat leaves the stack (roster pop or
    // stack rewrite). Keep it when Computer is pushed on top.
    DisposableEffect(chatId) {
        onDispose {
            if (!retainsDraft(chatId)) {
                chatDrafts.clearOwner(chatId)
            }
        }
    }

    // Always join against the text frozen at capture start. A newer partial
    // then replaces the older partial instead of duplicating it. Skip the
    // first emission: StateFlow replays a sticky transcript from a prior
    // session, and applying that on open would clobber this chat's draft.
    // Merged text stays in the volatile draft / holder — never in the
    // saveable typed snapshot.
    LaunchedEffect(threadId, dictation) {
        var first = true
        dictation.transcript.collect { next ->
            if (first) {
                first = false
                return@collect
            }
            val merged = Dictation.draft(base = dictation.base, transcript = next)
            composer.onDictation(merged)
            publishFrom(composer)
        }
    }
    LaunchedEffect(dictationListening) {
        if (dictationListening) focusManager.clearFocus()
    }
    // Stop when computer / tasks / profile / plus open — matching ChatView.swift.
    LaunchedEffect(showingPlus) { if (showingPlus) dictation.stop() }
    LaunchedEffect(showingTasks) { if (showingTasks) dictation.stop() }
    LaunchedEffect(showingSchedule) { if (showingSchedule) dictation.stop() }

    val connection by session.connection.collectAsState()
    LaunchedEffect(threadId, connection?.id) { session.noteOpenChat(threadId) }
    LaunchedEffect(chatId, threadId, connection?.id) {
        environment.chatPreferences.rememberThread(chat, connection?.id)
    }

    // Opening a chat is what marks it read, exactly as on the desktop — and a
    // message can arrive while it is already on screen, so this keys on the bit
    // rather than running once.
    LaunchedEffect(threadId, chat.unread) {
        if (chat.unread) session.markRead(chat)
    }
    // A non-resumable reconnect replaces the fleet snapshot and invalidates
    // history for nonactive threads. The open chat's ID has not changed, but
    // it must fetch its page again instead of waiting for the user to reopen it.
    LaunchedEffect(threadId, state.hasLoadedPage(threadId)) {
        session.loadThreadIfNeeded(threadId)
    }

    val headerCount = if (hasMore) 1 else 0
    // One slot at the bottom, whichever of the three is in it — iOS gives all of
    // them the same `.id(Self.liveBubbleId)` for the same reason: they replace
    // one another, they do not stack.
    val liveCount = if (tail == TranscriptTail.NONE) 0 else 1
    val itemCount = headerCount + transcript.size + liveCount

    // A conversation grows from the bottom: opening a chat starts on the newest
    // message rather than the oldest.
    var settled by remember(threadId) { mutableStateOf(false) }
    LaunchedEffect(threadId, itemCount) {
        if (settled || itemCount == 0) return@LaunchedEffect
        listState.scrollToItem(itemCount - 1)
        settled = true
    }
    LaunchedEffect(threadId, transcript.lastOrNull()?.id) {
        if (!settled || itemCount == 0) return@LaunchedEffect
        listState.animateScrollToItem(itemCount - 1)
    }
    // Follow the live row: its arrival, its change of kind, and the text inside
    // it. Keyed on length rather than the string so this fires once per delta
    // batch, and without animation — animating every token turns a smooth stream
    // into a stutter. [tail] is a key of its own because the working row appears
    // with no text at all, and a row nobody scrolls to is a row nobody is told
    // about.
    LaunchedEffect(threadId, tail, liveText?.length ?: 0) {
        if (liveCount == 0 || itemCount == 0) return@LaunchedEffect
        listState.scrollToItem(itemCount - 1)
    }
    // The call bar sits over the transcript's end and changes height as a call
    // goes on: a caption line once it is live, a second line on the remote
    // bar. The list gets shorter from the bottom then, and a LazyColumn keeps
    // its top where it was, so the newest message would slide out of sight
    // under the bar. A list that showed its end keeps showing it, whatever
    // made it shorter; one the reader has scrolled up stays where it is.
    LaunchedEffect(listState) {
        var height = -1
        snapshotFlow { listState.layoutInfo }.collect { info ->
            // The list runs under the bar and the composer, so the bar grows
            // its bottom padding and the viewport itself stays the same size.
            val room = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
            val shrunkBy = if (height < 0) 0 else height - room
            height = room
            val by = TranscriptLayout.keepEndInView(info.endHiddenBelow(), shrunkBy)
            if (by == 0 || listState.isScrollInProgress) return@collect
            try {
                listState.scrollBy(by.toFloat())
            } catch (taken: CancellationException) {
                // A drag took the list first: the reader is in charge.
                currentCoroutineContext().ensureActive()
            }
        }
    }
    /** Scrolls to a message, and opens the fold that holds it. Null when no row shows it. */
    suspend fun revealRow(target: String): TranscriptRow? {
        val index = transcript.indexOfFirst { row -> row.id == target || row.containsMessage(target) }
        val row = transcript.getOrNull(index) ?: return null
        val folded = row as? TranscriptRow.AssistantTurn
        if (folded != null) expandedTurns = expandedTurns + folded.turnId
        listState.scrollToItem(headerCount + index)
        // The fold can span several screens. Its child brings the message itself into view.
        if (folded != null) revealedTurnMessageId = target
        return row
    }
    // A search hit lands on its message.
    LaunchedEffect(focusedMessageId, transcript.size) {
        val target = focusedMessageId ?: return@LaunchedEffect
        val row = revealRow(target) ?: return@LaunchedEffect
        if (row !is TranscriptRow.AssistantTurn) session.consumeFocus(target)
        settled = true
    }
    // A new search starts at the newest match.
    LaunchedEffect(findQuery, findHits.size) {
        findIndex = if (findHits.isEmpty()) -1 else findHits.lastIndex
    }
    LaunchedEffect(findHits, findIndex) {
        revealRow(findHits.getOrNull(findIndex) ?: return@LaunchedEffect)
    }

    val bot = (chat as? Chat.BotChat)?.bot
    var slashSkills by remember(bot?.id) { mutableStateOf<List<BotSkill>>(emptyList()) }
    // The built-in commands show at once. Skills join them when the fetch ends, and a failed fetch leaves only the built-ins.
    LaunchedEffect(hudOpen, bot?.id, threadId) {
        slashSkills = emptyList()
        val target = bot
        if (!hudOpen || target == null) return@LaunchedEffect
        val loaded = session.slashSkills(target, threadId)
        slashSkills = loaded.orEmpty()
    }
    val commands = SlashCommands.forChat(chat, skills = slashSkills)
    val contextMeter = remember(bot) { bot?.let { ChatAdvanced.contextMeter(ChatAdvanced.currentTask(it)) } }
    val goalRunning = remember(rawTranscript) { GoalChip.text(rawTranscript) != null }
    val teachEngines = remember(chat, state.bots) {
        when (chat) {
            is Chat.BotChat -> listOf(chat.bot.modelSelection.instanceId)
            is Chat.RoomChat -> chat.room.memberIds.mapNotNull { id -> state.bots.firstOrNull { it.id == id }?.modelSelection?.instanceId }
        }
    }
    var learnAllowed by remember(teachEngines) { mutableStateOf(false) }
    LaunchedEffect(advanced, teachEngines) {
        if (!advanced) return@LaunchedEffect
        learnAllowed = TeachGate.allows(session.configStatus(), session.modelInstances(), teachEngines)
    }
    val worksOn = rememberWorksOnRow(session, bot?.takeIf { advanced }, threadId, sheetOpen = showingPlus)
    val composerTools = remember(chat, advanced, learnAllowed, goalRunning, contextMeter) {
        ChatAdvanced.tools(chat, advanced, learnAllowed = learnAllowed, goalRunning = goalRunning, context = contextMeter)
    }
    val density = LocalDensity.current
    var headerPx by remember { mutableIntStateOf(0) }
    var composerPx by remember { mutableIntStateOf(0) }
    val logTop = if (headerPx > 0) with(density) { headerPx.toDp() } + LOG_TOP_GAP else LOG_TOP_FALLBACK
    val logBottom = if (composerPx > 0) with(density) { composerPx.toDp() } + LOG_BOTTOM_GAP else LOG_BOTTOM_FALLBACK
    val callAction = ChatCallRules.of(liveCall, state.liveCall, isBotChat = bot != null, callsEnabled = callsEnabled)

    // The one way a call starts: the header, the composer's ink circle, the
    // sheet, and a tap on Home all come through here. An intent from outside
    // the app never starts a call: it only opens this chat.
    fun beginCall(runtime: Session.RuntimeBinding?, access: Session.AccessBinding? = null) {
        val target = bot ?: return
        // MicPermissionController holds one pending callback:
        // dictation must be off before the call asks.
        dictation.stop()
        focusManager.clearFocus()
        val call = PendingLiveCall(target.id, threadId, target.name, access?.runtime ?: runtime, access)
        // A phone's first Live call says first what a call sends to OpenAI.
        if (liveCalls.disclosureDue) pendingLiveCall = call else startLiveCall(call)
    }
    fun callOrOpen(runtime: Session.RuntimeBinding? = session.runtimeBinding(), access: Session.AccessBinding? = null) {
        if (!callsEnabled) return
        if (callAction == ChatCallAction.OPEN) environment.callUi.expand() else beginCall(runtime, access)
    }
    val requestedCall by environment.callUi.requested.collectAsState()
    LaunchedEffect(requestedCall, bot?.id, threadId) {
        val target = bot ?: return@LaunchedEffect
        val request = requestedCall ?: return@LaunchedEffect
        if (!environment.callUi.take(request, session, target.id, threadId)) return@LaunchedEffect
        callOrOpen(request.runtime ?: session.runtimeBinding(), request.access)
    }

    val onAction: (ChatActionId) -> Unit = { action ->
        when (action) {
            ChatActionId.PHOTOS -> {
                pickerDraft = attachmentDraft
                pickPhotos.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                )
            }
            ChatActionId.FILES -> {
                pickerDraft = attachmentDraft
                pickFiles.launch(
                    (AttachmentPolicy.IMAGE_MIME_TYPES + AttachmentPolicy.FILE_MIME_TYPES).toTypedArray(),
                )
            }
            ChatActionId.CAMERA -> capturePhoto()
            ChatActionId.LIVE_CALL -> callOrOpen()
            ChatActionId.SCHEDULE -> if (bot != null) showingSchedule = true
            ChatActionId.NEW_TASK -> if (!creatingThread && TaskRules.canCreate(chat)) {
                creatingThread = true
                scope.launch {
                    try {
                        val created = when (chat) {
                            is Chat.BotChat -> session.createTask(chat.bot, null)?.let(Chat::BotChat)
                            is Chat.RoomChat -> if (chat.supportsTasks) session.createTask(chat.room, null)
                                ?.let(Chat::RoomChat) else null
                        }
                        if (created == null) {
                            attachmentError = session.actionError ?: "Couldn't create this thread. Try again."
                            session.actionError = null
                        } else onSelectTask(created.target)
                    } finally {
                        creatingThread = false
                    }
                }
            }
            ChatActionId.TASKS -> showingTasks = true
            ChatActionId.WATCH_COMPUTER -> {
                // iOS stops on showingComputer; Android leaves ChatScreen when
                // Computer is pushed, but stop here too so capture ends before
                // the navigation frame, not only on dispose.
                dictation.stop()
                if (bot != null) onOpenComputer(bot.id)
            }
            ChatActionId.SETTINGS -> if (bot != null) {
                dictation.stop()
                onOpenOverview(bot.id)
            }
            ChatActionId.SHARE_MARKDOWN -> share(scope, environment, threadId, ShareFormat.MARKDOWN)
            ChatActionId.SHARE_JSON -> share(scope, environment, threadId, ShareFormat.JSON)
            ChatActionId.INTERRUPT -> if (bot != null) scope.launch { session.interrupt(bot) }
            // The composer tools act on the field, so the sheet below handles them.
            ChatActionId.GOAL, ChatActionId.TEACH, ChatActionId.WORKS_ON, ChatActionId.APPROVAL,
            ChatActionId.CALL_MODE, ChatActionId.FORMATTING,
            -> Unit
        }
        Unit
    }

    // A slash command that navigates clears the draft the way emptying the
    // field does — including its provenance, so a spoken word cannot outlive it.
    fun clearDraft() {
        composer.onTypedChange("")
        publishFrom(composer)
    }

    fun recordPrompt(text: String) {
        val bot = (chat as? Chat.BotChat)?.bot ?: return
        (context.applicationContext as? SeiraApp)?.promptHistory?.record(text, bot.id, bot.name)
    }

    /**
     * The port of iOS `submit(_ explicitText:)`. A command or a chip sends its
     * own prompt and still clears the composer, exactly as the Swift does: the
     * `/dif` you had half-typed is what you were asking for, and leaving it
     * behind would send it again on the next tap of the send button.
     */
    fun submit(explicitText: String? = null) {
        // Cancels an in-flight permission prompt before it can open the
        // microphone after the message has already been sent.
        dictation.stop()
        val text = (explicitText ?: draft).trim()
        // Only the typed line carries a reply; a chip or a command is its own ask.
        val replied = replyTarget?.takeIf { explicitText == null }
        val replyToId = replied?.messageId?.takeIf { !text.startsWith("/") }
        fun withReply(line: String) = ReplyQuote.outgoing(replied?.text, line)
        // With attachments waiting, the message is the attachments plus
        // whatever was typed; the draft is cleared only once they are sent.
        if (attachments.isNotEmpty()) {
            if (preparingAttachments || sendingMessage) return
            val outgoing = attachments.toList()
            val draftAtSend = draft
            sendingMessage = true
            attachmentError = null
            showingPlus = false
            val target = attachmentDraft
            val total = outgoing.sumOf { it.bytes.toLong() }
            target.uploadPercent.value = AttachmentImportRules.uploadPercent(0, total)
            target.sendJob = scope.launch {
                val job = coroutineContext.job
                val sent = try {
                    session.send(withReply(text), outgoing, chat, replyToId = replyToId) { bytes ->
                        if (job.isActive) target.uploadPercent.value = AttachmentImportRules.uploadPercent(bytes, total)
                    }
                } finally {
                    target.sending.value = false
                    target.uploadPercent.value = null
                    target.sendJob = null
                }
                if (!sent) {
                    attachmentError = session.actionError ?: "Couldn't send this message. Try again."
                    session.actionError = null
                    return@launch
                }
                recordPrompt(text)
                if (replied != null && replyTarget == replied) replyTarget = null
                // Compare with what was in the field at tap time, so a newer
                // edit made while uploading survives the clear.
                if (composer.text == draftAtSend) {
                    composer.onSend()
                    publishFrom(composer)
                }
                if (attachments.map { it.id } == outgoing.map { it.id }) {
                    attachments.clear()
                    outgoing.forEach(PendingMessageAttachment::discard)
                }
                haptics.play(HapticCue.SEND)
            }
            return
        }
        if (text.isEmpty()) return
        // Only the typed line answers; a chip or a command is its own ask.
        val question = composerQuestion.takeIf { explicitText == null }
        if (question != null) {
            if (sendingMessage) return
            val target = composer
            sendingMessage = true
            attachmentError = null
            composer.onSend()
            publishFrom(composer)
            if (replied != null) replyTarget = null
            haptics.play(HapticCue.SEND)
            scope.launch {
                val result = try {
                    session.answerInWords(chat, question.card, question.answer(text))
                } finally {
                    sendingMessage = false
                }
                when (result) {
                    TypedAnswerResult.Answered -> Unit
                    // The question closed before the line reached it: say it
                    // as an ordinary message rather than lose it.
                    TypedAnswerResult.Gone -> {
                        if (!session.send(text, emptyList(), chat) && target.text.isBlank()) {
                            target.onTypedChange(text)
                            publishFrom(target)
                        }
                    }
                    // Hand the words back, with the reason under them.
                    is TypedAnswerResult.Failed -> {
                        if (target.text.isBlank()) {
                            target.onTypedChange(text)
                            publishFrom(target)
                        }
                        attachmentError = result.message
                    }
                }
            }
            return
        }
        composer.onSend()
        // Clearing the draft closes the HUD through the rule above, which is
        // how iOS's `showCommandHUD = false` on submit happens as well.
        publishFrom(composer)
        // Where iOS plays `SoundEffects.playSent()` and a medium impact. The
        // motor only: the sound there is an Apple system id with no counterpart
        // here, and the keyboard already owns that job on this platform.
        haptics.play(HapticCue.SEND)
        // Deliberately not disabled while the bot is busy: the harness answers
        // 409 and Session surfaces "The bot is busy — stop it first." That is a
        // clearer answer than a dead button.
        if (replied != null) replyTarget = null
        recordPrompt(text)
        scope.launch { session.send(withReply(text), chat, replyToId = replyToId) }
    }

    fun sendThreadReply(reply: ThreadReply) {
        scope.launch {
            var sent = false
            try {
                sent = session.send(reply.text, emptyList(), chat, threadRootId = reply.rootId, alsoInRoom = reply.alsoInRoom)
            } finally {
                if (!sent) threadReplies.restore(reply)
            }
        }
    }

    fun insertCommand(command: SlashCommand) {
        val effect = command.effect as? SlashEffect.Insert ?: return
        composer.onTypedChange(ChatAdvanced.insertion(draft, effect.text))
        publishFrom(composer)
    }

    fun selectCommand(command: SlashCommand) {
        // Null for a command that sends: `submit` below plays the send cue, and
        // two effects back to back on one gesture are one muddled buzz.
        CompanionHaptics.forCommand(command.effect)?.let { haptics.play(it) }
        when (val effect = command.effect) {
            SlashEffect.OpenComputer -> {
                // Stop before clearing, not after: a partial still in flight
                // would land on the draft this just emptied. iOS stops on
                // `showingComputer`; Android leaves ChatScreen when Computer is
                // pushed, so stop here too — before the navigation frame, not
                // only on dispose.
                dictation.stop()
                clearDraft()
                if (bot != null) onOpenComputer(bot.id)
            }

            SlashEffect.OpenTasks -> {
                dictation.stop()
                clearDraft()
                showingTasks = true
            }

            is SlashEffect.Send -> submit(effect.prompt)

            is SlashEffect.Insert -> {
                composer.onTypedChange(effect.text)
                publishFrom(composer)
            }
        }
        hudOpen = false
    }

    /**
     * Closing takes back the `/` that opened the HUD and nothing else. Routed
     * around [publishFrom] when the draft did not change, because re-applying
     * the open rule to an unchanged `/dif` would reopen what was just closed.
     */
    fun closeHud() {
        val next = SlashCommands.draftAfterClose(draft)
        if (next != draft) {
            composer.onTypedChange(next)
            publishFrom(composer)
        }
        hudOpen = false
    }

    // Clear draft while still composed so rememberSaveable does not resurrect
    // it after a roster pop. Computer push never takes this path. Back may land
    // on the owner's thread list, which keeps the draft: the pop runs first, and
    // the draft goes only when nothing of this owner is left on the stack. The
    // pop and the clear share one frame, so the composer is still composed.
    fun leaveToRoster() {
        onBack()
        if (!retainsDraft(chatId)) {
            composer.onLeaveToRoster()
            threadReplies.clear()
            publishFrom(composer)
        }
    }

    BackHandler(enabled = showingPlus) { showingPlus = false }
    // Back dismisses an open panel before it leaves the screen — the platform's
    // own gesture, applied to the HUD the way it already was to the + sheet.
    BackHandler(enabled = !showingPlus && hudOpen) { closeHud() }
    fun closeFind() {
        finding = false
        findQuery = ""
        findIndex = -1
    }
    BackHandler(enabled = !showingPlus && !hudOpen && finding) { closeFind() }
    BackHandler(enabled = !showingPlus && !hudOpen && !finding) { leaveToRoster() }
    fun closeRoomThread() {
        focusManager.clearFocus()
        openThreadRoot = null
    }

    // A swipe across the conversation is the platform's back gesture carried
    // to the body of the screen — one exit chain, so the pill, the system's
    // back, and the swipe can never disagree about what leaving means.
    fun backBySwipe() {
        when {
            openThreadRoot != null -> closeRoomThread()
            showingPlus -> showingPlus = false
            hudOpen -> closeHud()
            finding -> closeFind()
            else -> leaveToRoster()
        }
    }

    // Live chat state recomposes this scope mid-drag; the latest state-backed
    // exit decision keeps the detector running without restarting it.
    val latestBackBySwipe = rememberUpdatedState(::backBySwipe)

    val youLabel = stringResource(R.string.chat2_reply_you)
    val targetOf: (Message) -> ReplyTarget? = remember(chat.name, youLabel) {
        { message ->
            MessageActions.copyableText(message)?.let { text ->
                val author = if (message.role == Message.Role.USER) youLabel else message.from?.name ?: chat.name
                ReplyTarget(message.id, author, text)
            }
        }
    }
    val replyHandler: ((Message) -> Unit)? = remember(targetOf, startsThreads) {
        if (startsThreads) {
            null
        } else {
            { message: Message ->
                val target = targetOf(message)
                if (target != null) replyTarget = target
            }
        }
    }
    val latestRevealRow = rememberUpdatedState(::revealRow)
    val replyQuotes = remember(rawTranscript, targetOf, isRoom) {
        ReplyQuotes(
            original = { id -> rawTranscript.firstOrNull { it.id == id }?.let(targetOf) },
            open = { id ->
                val original = rawTranscript.firstOrNull { it.id == id }
                if (isRoom && original != null && !RoomThreadRules.shownInRoom(original)) {
                    openRoomThread(RoomThreadRules.rootId(original))
                } else {
                    scope.launch { latestRevealRow.value(id) }
                }
            },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .horizontalBackSwipe(onBack = { latestBackBySwipe.value() }),
    ) {
        CompositionLocalProvider(
            LocalFindHighlights provides findHighlights,
            LocalReplyHandler provides replyHandler,
            LocalReplyQuotes provides replyQuotes,
            LocalRoomThreadPills provides threadPills,
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                .fillMaxSize()
                // Tapping the transcript puts the keyboard away, the way
                // it does on iOS. `detectTapGestures` and not `clickable`:
                // the transcript is not a button, so it should not answer
                // to TalkBack as one, and a tap a row has already taken —
                // a link, a card button — never reaches this far.
                .pointerInput(Unit) {
                    detectTapGestures { focusManager.clearFocus() }
                },
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = logTop, bottom = logBottom),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
                if (hasMore) {
                    item(key = LOAD_EARLIER_KEY) {
                        TextButton(
                            onClick = {
                                // Keep the reader where they were: after older
                                // messages are prepended, sit back on the one
                                // that used to be at the top.
                                val anchor = transcript.firstOrNull()?.id
                                scope.launch {
                                    session.loadOlder(threadId)
                                    if (anchor == null) return@launch
                                    val fresh = session.state.value
                                    val freshRows = WorkFold.rows(
                                        roomLines(fresh.visibleTranscript(threadId)),
                                        activityDetail,
                                    )
                                    val index = freshRows.indexOfFirst { row ->
                                        row.id == anchor || row.containsMessage(anchor)
                                    }
                                    if (index < 0) return@launch
                                    // The "load earlier" row is item 0 for as
                                    // long as there is still more to fetch.
                                    val offset = if (fresh.hasMore[threadId] == true) 1 else 0
                                    listState.scrollToItem(index + offset)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.mobile_load_earlier_messages_4ac08d16), fontSize = 13.sp)
                        }
                    }
                }

                itemsIndexedKeyed(transcript) { index, message ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val day = remember(transcript, index) {
                            ChatDaySeparators.label(transcript, index, System.currentTimeMillis())
                        }
                        if (day != null) {
                            Text(
                                text = when (day.kind) {
                                    DayKind.TODAY -> stringResource(R.string.chat2_day_today)
                                    DayKind.YESTERDAY -> stringResource(R.string.chat2_day_yesterday)
                                    DayKind.DATE -> ChatDaySeparators.dateText(day.date, Locale.getDefault())
                                },
                                fontSize = 12.sp,
                                color = Seira.colors.ink3,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                textAlign = TextAlign.Center,
                            )
                        }
                        when (message) {
                            is TranscriptRow.Single -> MessageRow(
                                chat = chat,
                                message = message.message,
                                // One tail per run of bubbles from the same author,
                                // not one per bubble.
                                startsRun = TranscriptLayout.startsRowRun(transcript, index),
                                openLink = ::openLink,
                                openAttachment = ::openAttachment,
                                openThread = ::openThread,
                            )
                            is TranscriptRow.ActivityRun -> ActivityRunChip(
                                message.items,
                                ::openThread,
                                startsOpen = WorkFold.startsOpen(activityDetail),
                            )
                            is TranscriptRow.AssistantTurn -> AssistantTurnChip(
                                turn = message,
                                chat = chat,
                                expanded = message.turnId in expandedTurns,
                                revealMessageId = revealedTurnMessageId,
                                onRevealed = { target ->
                                    session.consumeFocus(target)
                                    if (revealedTurnMessageId == target) revealedTurnMessageId = null
                                },
                                onToggle = {
                                    expandedTurns = if (message.turnId in expandedTurns) expandedTurns - message.turnId
                                        else expandedTurns + message.turnId
                                },
                                openLink = ::openLink,
                                openAttachment = ::openAttachment,
                                openThread = ::openThread,
                            )
                        }
                    }
                }

                if (liveCount == 1) {
                    item(key = LIVE_BUBBLE_KEY) {
                        if (tail == TranscriptTail.WORKING) {
                            WorkingBubble(name = chat.name, bot = bot)
                        } else {
                            StreamingBubble(text = liveText, reasoning = liveReasoning, bot = bot, name = chat.name)
                        }
                    }
                }
        }
        }

        BottomFade(CHAT_HEADER_FADE, modifier = Modifier.align(Alignment.BottomCenter))

        if (finding) {
            ChatFindBar(
                query = findQuery,
                count = findHits.size,
                onQueryChange = { findQuery = it },
                onPrevious = { findIndex = ChatFindRules.step(findIndex, findHits.size, forward = false) },
                onNext = { findIndex = ChatFindRules.step(findIndex, findHits.size, forward = true) },
                onClose = ::closeFind,
                onHeight = { headerPx = it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH),
            )
        } else {
            ChatHeader(
                chat = chat,
                face = remember(chat, rawTranscript) {
                    CharacterMood.forChat(chat, rawTranscript.lastOrNull())
                },
                status = ChatStatusRules.of(busy = chat.busy, pendingApproval = pendingApproval),
                unreadElsewhere = remember(state, chat) {
                    (state.unreadCount - if (chat.unread) 1 else 0).coerceAtLeast(0)
                },
                showScreen = ChatMenuRules.showsScreenButton(chat),
                onBack = { backBySwipe() },
                onOpenScreen = {
                    dictation.stop()
                    if (bot != null) onOpenComputer(bot.id)
                },
                onOpenMenu = {
                    dictation.stop()
                    focusManager.clearFocus()
                    showingMenu = true
                },
                onOpenPill = when {
                    bot != null -> ({ onOpenOverview(bot.id) })
                    chat.supportsTasks -> ({
                        dictation.stop()
                        focusManager.clearFocus()
                        showingTasks = true
                    })
                    else -> null
                },
                onHeight = { headerPx = it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .onSizeChanged { composerPx = it.height },
        ) {
            LiveCallBarHost(
                chat = chat,
                onSettings = { showingLiveSettings = true },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            )

            ChatComposer(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                name = chat.name,
                draft = draft,
                accessory = ComposerAccessories.accessory(
                    hudOpen = hudOpen,
                    draft = draft,
                    busy = chat.busy,
                    pendingApproval = pendingApproval,
                    hasQuickReplies = predictiveChips.isNotEmpty(),
                    hasAttachments = attachments.isNotEmpty(),
                    lastTurnFailed = lastTurnFailed,
                ),
                commands = commands,
                chips = predictiveChips,
                suggestions = nextMessages,
                plusOpen = showingPlus,
                dictationListening = dictationListening,
                dictationLocked = dictationLocked,
                dictationError = dictationError,
                attachments = attachments,
                sending = sendingMessage,
                uploadPercent = attachmentDraft.uploadPercent.value,
                onCancelUpload = { attachmentDraft.sendJob?.cancel() },
                preparing = preparingAttachments,
                busy = chat.busy,
                engineCanSteer = engineCanSteer,
                questionAsker = composerQuestion?.asker,
                queuedSends = queuedSends,
                steering = steering,
                onSteer = steerNow,
                isGroup = ComposerHint.isGroup(chat),
                showMode = ModeChip.visible(chat),
                mode = bot?.approvalModeIn(threadId),
                onMode = {
                    dictation.stop()
                    focusManager.clearFocus()
                    modeShownFor = session.runtimeBinding()
                    showingMode = modeShownFor != null
                },
                goal = remember(rawTranscript) { GoalChip.text(rawTranscript) },
                tools = composerTools,
                contextPercent = contextMeter?.percent,
                limitWarning = limitWarning,
                onLimitWarning = {
                    dictation.stop()
                    focusManager.clearFocus()
                    showingPlanUsage = true
                },
                onTool = { tool ->
                    haptics.play(HapticCue.SELECT)
                    when (tool) {
                        ComposerTool.TEACH -> insertCommand(ComposerCommands.LEARN)
                        ComposerTool.GOAL -> insertCommand(ComposerCommands.GOAL)
                        ComposerTool.CONTEXT -> {
                            dictation.stop()
                            focusManager.clearFocus()
                            contextShownFor = session.accessBinding()
                        }
                    }
                },
                onCancelQueued = { queued ->
                    scope.launch { session.cancelQueued(queued, chat) }
                },
                onEditQueued = { queued ->
                    // The computer drops it from the queue first; only a
                    // confirmed removal hands the words back, so a send that
                    // already joined the turn is never resent. The composer is
                    // this conversation's cached draft, so a thread switch
                    // mid-request still lands the words in the right place.
                    val target = composer
                    scope.launch {
                        if (session.cancelQueued(queued, chat)) {
                            target.onTypedChange(queued.editDraft(keeping = target.text))
                            publishFrom(target)
                        }
                    }
                },
                openingFileName = openingFileName,
                attachmentError = fileOpenError ?: attachmentError,
                onRemoveAttachment = { attachment ->
                    if (!preparingAttachments && !sendingMessage) {
                        attachments.removeAll { it.id == attachment.id }
                        attachment.discard()
                        attachmentError = null
                    }
                },
                onDismissError = {
                    fileOpenError = null
                    attachmentError = null
                },
                // Who the @ being typed can tag; empty while none is, which
                // keeps the picker closed. Not over the command HUD or a dictation.
                mentions = if (hudOpen || dictationListening) emptyList()
                    else ComposerMention.choicesFor(draft, ComposerMention.pool(chat, state.bots)),
                mentionBots = state.bots,
                onSelectMention = { choice ->
                    if (dictationLocked) return@ChatComposer
                    val completed = ComposerMention.complete(draft, choice) ?: return@ChatComposer
                    composer.onTypedChange(completed)
                    publishFrom(composer)
                },
                stoppable = chat.canStop,
                liveStatus = liveStatus,
                onStop = {
                    haptics.play(HapticCue.SELECT)
                    scope.launch { session.interrupt(chat) }
                },
                onTogglePlus = {
                    // iOS drops the composer's focus before the sheet rises; a
                    // keyboard under it would leave the sheet nowhere to go.
                    dictation.stop()
                    if (!showingPlus) focusManager.clearFocus()
                    showingPlus = !showingPlus
                },
                onDraftChange = { next ->
                    if (dictationLocked) return@ChatComposer
                    composer.onTypedChange(next)
                    publishFrom(composer)
                },
                onToggleDictation = {
                    if (callHoldsMic) return@ChatComposer
                    focusManager.clearFocus()
                    dictation.toggle(capturing = draft)
                },
                onSend = { submit() },
                onToggleHud = {
                    dictation.stop()
                    haptics.play(HapticCue.SELECT)
                    hudOpen = !hudOpen
                },
                // The button, not the back gesture — `closeHud` is also what the
                // BackHandler calls, and Android already gives back its own feel.
                onCloseHud = {
                    haptics.play(HapticCue.SELECT)
                    closeHud()
                },
                onSelectCommand = { selectCommand(it) },
                // A saved chip is the whole message, sent on the tap. A server chip always fills the composer and the person
                // presses Send: no layout proves the whole title was visible.
                onSelectChip = { chip ->
                    if (chip.fillsComposer) {
                        composer.onTypedChange(chip.prompt)
                        publishFrom(composer)
                    } else {
                        submit(chip.prompt)
                    }
                },
                callAction = callAction,
                onCall = { callOrOpen() },
                reply = replyTarget,
                onClearReply = { replyTarget = null },
                formatOpen = formatRow,
            )
        }

        ChatPlusSheet(
            open = showingPlus,
            chat = chat,
            actions = remember(chat, pendingApproval, canAddAttachment, hasCamera, advanced, learnAllowed, goalRunning, worksOn, callsEnabled) {
                ComposerPlus.actions(
                    chat,
                    hasPendingApproval = pendingApproval,
                    canAddAttachment = canAddAttachment,
                    hasCamera = hasCamera,
                    offersSchedule = bot != null,
                    advanced = advanced,
                    learnAllowed = learnAllowed,
                    goalRunning = goalRunning,
                    worksOn = worksOn,
                    callsEnabled = callsEnabled,
                )
            },
            approvalMode = bot?.approvalModeIn(threadId),
            worksOn = worksOn,
            formatOpen = formatRow,
            onDismiss = { showingPlus = false },
            onAction = {
                showingPlus = false
                when (it) {
                    ChatActionId.GOAL -> insertCommand(ComposerCommands.GOAL)
                    ChatActionId.TEACH -> insertCommand(ComposerCommands.LEARN)
                    ChatActionId.WORKS_ON -> {
                        dictation.stop()
                        focusManager.clearFocus()
                        worksOnShownFor = session.runtimeBinding()
                    }
                    ChatActionId.APPROVAL -> {
                        dictation.stop()
                        focusManager.clearFocus()
                        modeShownFor = session.runtimeBinding()
                        showingMode = modeShownFor != null
                    }
                    ChatActionId.CALL_MODE -> {
                        dictation.stop()
                        focusManager.clearFocus()
                        callModeShownFor = session.runtimeBinding()
                    }
                    ChatActionId.FORMATTING -> {
                        environment.chatPreferences.setFormatRow(!formatRow)
                        // The + took the focus from the field. The buttons act on it, so it gets the focus back.
                        if (!formatRow) ComposerFocusRequest.request()
                    }
                    else -> onAction(it)
                }
            },
        )

        if (chat is Chat.RoomChat) {
            // Kept through the slide out, after the thread has closed.
            val lastRoot = remember(threadId) { mutableStateOf<String?>(null) }
            SideEffect { openThreadRoot?.let { lastRoot.value = it } }
            AnimatedVisibility(
                visible = openThreadRoot != null,
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                (openThreadRoot ?: lastRoot.value)?.let { rootId ->
                    RoomThreadView(
                        chat = chat,
                        rootId = rootId,
                        messages = rawTranscript,
                        replies = threadReplies,
                        onSend = ::sendThreadReply,
                        takesFocus = threadTakesFocus,
                        onBack = ::closeRoomThread,
                        openLink = ::openLink,
                        openAttachment = ::openAttachment,
                        openThread = ::openThread,
                    )
                }
            }
        }
    }

    val shownFor = modeShownFor
    if (showingMode && bot != null && shownFor != null) {
        // The sheet belongs to the computer that was paired when the chip was pressed. When the phone serves another
        // one (switch, unpair, re-pair or workspace change) the sheet closes with its pending answer and confirmation,
        // and a change it still sends is refused before any request leaves the phone.
        val liveEpoch by session.runtimeEpoch.collectAsState()
        val liveConnection by session.connection.collectAsState()
        val sameRuntime = liveEpoch == shownFor.epoch && liveConnection?.id == shownFor.connectionId
        LaunchedEffect(sameRuntime) {
            if (!sameRuntime) {
                showingMode = false
                modeShownFor = null
            }
        }
        if (sameRuntime) {
            ApprovalModeSheet(
                current = session.approvalMode(bot, threadId),
                change = { mode, acknowledged ->
                    session.setApprovalMode(bot, threadId, mode, acknowledged, expected = shownFor)
                },
                onDismiss = {
                    showingMode = false
                    modeShownFor = null
                },
            )
        }
    }

    worksOnShownFor?.let { runtime ->
        val sameRuntime = callEpoch == runtime.epoch && connection?.id == runtime.connectionId
        LaunchedEffect(sameRuntime) { if (!sameRuntime) worksOnShownFor = null }
        if (sameRuntime && bot != null && worksOn != null) {
            WorksOnSheet(
                name = bot.name,
                row = worksOn,
                change = { ownServer -> session.setWorksOn(bot, ownServer, expected = runtime) },
                onDismiss = { worksOnShownFor = null },
            )
        }
    }

    callModeShownFor?.let { runtime ->
        val sameRuntime = callEpoch == runtime.epoch && connection?.id == runtime.connectionId
        LaunchedEffect(sameRuntime) { if (!sameRuntime) callModeShownFor = null }
        if (sameRuntime && bot != null) {
            var configured by remember(runtime) { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(runtime) { configured = session.liveSettings()?.configured }
            CallModeSheet(
                block = CallModeRules.block(
                    canStart = callAction == ChatCallAction.START,
                    onThisPhone = callAction == ChatCallAction.OPEN,
                    line = state.liveCall,
                    configured = configured,
                ),
                onSettings = {
                    callModeShownFor = null
                    showingLiveSettings = true
                },
                onDismiss = { callModeShownFor = null },
            )
        }
    }

    if (showingSchedule && bot != null) {
        val seed = remember(bot.id) {
            val now = System.currentTimeMillis().toDouble()
            Routine(
                id = "",
                name = "",
                prompt = "",
                botId = bot.id,
                runOn = RoutineRunLocation.MAUS.wireValue,
                enabled = true,
                schedule = RoutineSchedule(RoutineSchedule.Kind.DAILY),
                durationMinutes = RoutineRules.LEGACY_DURATION_MINUTES,
                createdAt = now,
                updatedAt = now,
            )
        }
        val target = remember(seed) { RoutineEditorTarget(routineId = null, enabled = null, seed = seed) }
        key(target.stateKey) {
            RoutineEditorSheet(
                target = target,
                onSaved = { showingSchedule = false },
                onDismiss = { showingSchedule = false },
            )
        }
    }

    if (showingMenu) {
        ChatMenuSheet(
            chat = chat,
            newThreadReason = ChatMenuRules.newThreadReason(
                canCreate = TaskRules.canCreate(chat),
                creating = creatingThread,
                decisionWaiting = chat is Chat.RoomChat && pendingApproval,
            ),
            advanced = advanced,
            onPick = { item ->
                showingMenu = false
                when (item) {
                    ChatMenuItem.FIND -> finding = true
                    ChatMenuItem.NEW_THREAD -> onAction(ChatActionId.NEW_TASK)
                    ChatMenuItem.ALL_THREADS -> showingTasks = true
                    ChatMenuItem.MODEL -> showingModel = true
                    ChatMenuItem.MEMBERS -> showingMembers = true
                    ChatMenuItem.BOT_SCREEN -> onAction(ChatActionId.WATCH_COMPUTER)
                    ChatMenuItem.SHARE_MARKDOWN -> share(scope, environment, threadId, ShareFormat.MARKDOWN)
                    ChatMenuItem.SHARE_JSON -> share(scope, environment, threadId, ShareFormat.JSON)
                    ChatMenuItem.RENAME -> if (bot != null) {
                        renaming = RenameDraft(ChatAdvanced.currentTask(bot)?.title.orEmpty())
                    }
                    ChatMenuItem.COPY_MARKDOWN -> scope.launch {
                        val shown = session.runtimeBinding() ?: return@launch
                        val exported = session.export(threadId, ShareFormat.MARKDOWN.wire) ?: return@launch
                        if (!session.isCurrent(shown)) return@launch
                        clipboard.setClipEntry(
                            ClipEntry(ClipData.newPlainText(TRANSCRIPT_CLIP_LABEL, exported.data.toString(Charsets.UTF_8))),
                        )
                        haptics.play(HapticCue.SUCCESS)
                        Toast.makeText(context, R.string.chat3_copied, Toast.LENGTH_SHORT).show()
                    }
                    ChatMenuItem.DOWNLOAD_MARKDOWN -> scope.launch {
                        val shown = session.runtimeBinding() ?: return@launch
                        val exported = session.export(threadId, ShareFormat.MARKDOWN.wire) ?: return@launch
                        if (!session.isCurrent(shown)) return@launch
                        val named = exported.copy(
                            filename = ChatAdvanced.markdownFileName(
                                (chat as? Chat.BotChat)?.bot?.let { ChatAdvanced.currentTask(it)?.title },
                            ),
                        )
                        environment.shareTranscript(named, ShareFormat.MARKDOWN)?.let { session.actionError = it }
                    }
                    ChatMenuItem.ACTIVITY -> if (bot != null) onOpenActivity(bot.id)
                }
            },
            onDismiss = { showingMenu = false },
        )
    }

    renaming?.let { draft ->
        RenameThreadDialog(
            title = draft.title,
            saving = draft.saving,
            failed = draft.failed,
            onTitleChange = { renaming = draft.copy(title = it, failed = false) },
            onSave = {
                val target = bot?.let { ChatAdvanced.currentTask(it) }
                if (bot == null || target == null) {
                    renaming = draft.copy(failed = true)
                } else {
                    renaming = draft.copy(saving = true, failed = false)
                    scope.launch {
                        val saved = session.renameTask(target, bot, ChatAdvanced.renameTitle(draft.title))
                        renaming = if (saved) null else draft.copy(saving = false, failed = true)
                    }
                }
            },
            onCancel = { renaming = null },
        )
    }

    if (showingPlanUsage) {
        PlanUsageSheet(
            engines = planEngines,
            onDetails = {
                showingPlanUsage = false
                onOpenAiUsage()
            },
            onDismiss = { showingPlanUsage = false },
        )
    }

    contextShownFor?.let { shown ->
        if (bot != null && contextMeter != null) {
            key(shown, bot.id, bot.threadId) {
                ContextPanel(
                    session = session,
                    binding = shown,
                    bot = bot,
                    messages = rawTranscript,
                    meter = contextMeter,
                    onSuccess = { haptics.play(HapticCue.SUCCESS) },
                    onDismiss = { contextShownFor = null },
                )
            }
        } else {
            LaunchedEffect(shown) { contextShownFor = null }
        }
    }

    if (showingMembers && chat is Chat.RoomChat) {
        ChatMembersSheet(
            members = remember(chat.room, state.bots) { ChatMembers.of(chat.room, state.bots) },
            onDismiss = { showingMembers = false },
        )
    }

    if (showingModel && bot != null) {
        ModelPickerSheet(
            bot = bot,
            unavailable = remember { ModelSelection("", "", null) },
            updatesBotDefault = session.canAdminister,
            onSwitched = { showingModel = false },
            onDismiss = { showingModel = false },
        )
    }

    // The thread list is a screen now: every entry point sets the flag, and the
    // flag hands over to the navigator once. A chat without threads shows nothing.
    if (showingTasks) {
        LaunchedEffect(Unit) {
            showingTasks = false
            if (chat.supportsTasks) onOpenThreads(chat)
        }
    }

    if (showingLiveSettings) {
        LiveCallSettingsSheet(onDismiss = { showingLiveSettings = false })
    }

    pendingLiveCall?.let { call ->
        LiveCallDisclosureDialog(
            onStart = {
                pendingLiveCall = null
                liveCalls.acceptDisclosure()
                // Access can end while the notice is up, on the same computer: then nothing starts.
                if (call.stillServed(session)) startLiveCall(call)
            },
            // Records nothing: the next tap shows it again.
            onCancel = { pendingLiveCall = null },
        )
    }

    filePreview?.let { item ->
        FilePreviewSheet(
            item = item,
            onDismiss = {
                filePreview = null
                scope.launch(Dispatchers.IO) { filePreviews.dismiss(item) }
            },
            onShare = { filePreviews.share(item) },
            onOpen = { filePreviews.openWithSystem(item) },
        )
    }
}

private fun share(
    scope: kotlinx.coroutines.CoroutineScope,
    environment: CompanionEnvironment,
    threadId: String,
    format: ShareFormat,
) {
    scope.launch {
        val session = environment.session
        val shown = session.runtimeBinding() ?: return@launch
        val exported = session.export(threadId, format.wire) ?: return@launch
        if (!session.isCurrent(shown)) return@launch
        environment.shareTranscript(exported, format)?.let { session.actionError = it }
    }
}

/** The title field of the rename dialog, with what the save is doing. */
private data class RenameDraft(val title: String, val saving: Boolean = false, val failed: Boolean = false)

private const val TRANSCRIPT_CLIP_LABEL = "Seira transcript"

private val LOG_TOP_GAP = 12.dp
private val LOG_TOP_FALLBACK = 116.dp
private val LOG_BOTTOM_GAP = 24.dp
private val LOG_BOTTOM_FALLBACK = 140.dp
private const val LOAD_EARLIER_KEY = "companion.loadEarlier"
private const val LIVE_BUBBLE_KEY = "companion.live"
internal val CHAT_CONTENT_MAX_WIDTH = 840.dp

/** `itemsIndexed` with the message id as the key — one call site, one helper. */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedKeyed(
    messages: List<TranscriptRow>,
    content: @Composable (Int, TranscriptRow) -> Unit,
) {
    items(
        count = messages.size,
        key = { messages[it].id },
        itemContent = { index -> content(index, messages[index]) },
    )
}

/** A Live call the phone button asked for, while the first-call disclosure is up. */
private data class PendingLiveCall(
    val botId: String,
    val threadId: String,
    val botName: String,
    /** The computer that the person called. */
    val runtime: Session.RuntimeBinding?,
    /** The access that the person answered a scheduled call with; null for a call from a tap. */
    val access: Session.AccessBinding? = null,
) {
    fun stillServed(session: Session): Boolean =
        access?.let(session::isServing) ?: (runtime?.let(session::isCurrent) != false)
}

/**
 * How much of the list's end — its last item and the padding after it — lies
 * below the viewport, in px: 0 while the end shows, and [Int.MAX_VALUE] when
 * the last item is not even laid out (the end is a screen or more away).
 */
private fun LazyListLayoutInfo.endHiddenBelow(): Int {
    val last = visibleItemsInfo.lastOrNull() ?: return 0
    if (last.index < totalItemsCount - 1) return Int.MAX_VALUE
    return (last.offset + last.size + afterContentPadding - viewportEndOffset).coerceAtLeast(0)
}
