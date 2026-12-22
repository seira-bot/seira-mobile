package bot.seira.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.seira.companion.R
import bot.seira.companion.core.Chat
import bot.seira.companion.core.DisplayedMessageAttachment
import bot.seira.companion.core.DownloadedFile
import bot.seira.companion.core.Message
import bot.seira.companion.core.ThreadRef
import bot.seira.companion.ui.chat.LocalReplyHandler
import bot.seira.companion.ui.chat.LocalRoomThreadPills
import bot.seira.companion.ui.chat.RoomThreadRules
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraSwitch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val ROOM_THREAD_VIEW_TAG = "room-thread-view"
internal const val ROOM_THREAD_BACK_TAG = "room-thread-back"
internal const val ROOM_THREAD_BOX_TAG = "room-thread-box"
internal const val ROOM_THREAD_SEND_TAG = "room-thread-send"
internal const val ROOM_THREAD_ALSO_ROOM_TAG = "room-thread-also-room"

private const val WINDOW_FOCUS_WAIT_MS = 1_000L

/**
 * One room thread over the room: the message that started it pinned at the
 * top, its replies under it, and a reply box that sends into the thread and,
 * with "Also send to room" on, to the room as well.
 * Back, the system back and "Back to room" all return to the room.
 */
@Composable
internal fun RoomThreadView(
    chat: Chat.RoomChat,
    rootId: String,
    messages: List<Message>,
    onBack: () -> Unit,
    openLink: (String, Message) -> Unit,
    openAttachment: (DisplayedMessageAttachment, Message, DownloadedFile?) -> Unit,
    openThread: (ThreadRef) -> Unit,
    modifier: Modifier = Modifier,
    /** Opened from "Reply in thread": the reply box takes the keyboard at once. */
    takesFocus: Boolean = false,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val colors = Seira.colors
    val lines = remember(messages, rootId) { RoomThreadRules.lines(messages, rootId) }
    val root = lines.root
    var draft by rememberSaveable(rootId) { mutableStateOf("") }
    var alsoInRoom by rememberSaveable(rootId) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val boxFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current

    BackHandler(onBack = onBack)

    LaunchedEffect(lines.replies.size) {
        if (lines.replies.isNotEmpty()) listState.animateScrollToItem(lines.replies.lastIndex)
    }

    LaunchedEffect(rootId, takesFocus, root != null) {
        if (!takesFocus || root == null) return@LaunchedEffect
        // Android ignores a keyboard request until the closing actions sheet has given the window its focus back.
        withTimeoutOrNull(WINDOW_FOCUS_WAIT_MS) { snapshotFlow { windowInfo.isWindowFocused }.first { it } }
        runCatching { boxFocus.requestFocus() }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || root == null) return
        val copyToRoom = alsoInRoom
        draft = ""
        alsoInRoom = false
        scope.launch {
            // Keep the words and the choice when the send fails, as the main composer does.
            val sent = session.send(text, emptyList(), chat, threadRootId = rootId, alsoInRoom = copyToRoom)
            if (!sent && draft.isBlank()) {
                draft = text
                alsoInRoom = copyToRoom
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.app)
            // The view covers the room, so a tap here must not reach the rows under it.
            .pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } }
            .testTag(ROOM_THREAD_VIEW_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                .fillMaxSize()
                .windowInsetsPadding(chatTopInsets()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, modifier = Modifier.testTag(ROOM_THREAD_BACK_TAG)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.room_thread_back),
                        color = colors.ink,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.room_thread_title),
                    color = colors.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    textAlign = TextAlign.End,
                )
            }

            CompositionLocalProvider(
                LocalRoomThreadPills provides null,
                LocalReplyHandler provides null,
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (root != null) {
                        MessageRow(
                            chat = chat,
                            message = root,
                            openLink = openLink,
                            openAttachment = openAttachment,
                            openThread = openThread,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.room_thread_missing),
                            color = colors.ink2,
                            fontSize = 14.sp,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.room_thread_replies, lines.replies.size, lines.replies.size),
                        color = colors.ink3,
                        fontSize = 12.sp,
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f), color = colors.hairline)
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(lines.replies, key = Message::id) { reply ->
                        MessageRow(
                            chat = chat,
                            message = reply,
                            openLink = openLink,
                            openAttachment = openAttachment,
                            openThread = openThread,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = root != null,
                    placeholder = { Text(stringResource(R.string.room_thread_reply_hint)) },
                    maxLines = 5,
                    shape = RoundedCornerShape(22.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.hairline,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(boxFocus)
                        .testTag(ROOM_THREAD_BOX_TAG),
                )
                val canSend = root != null && draft.isNotBlank()
                TouchTarget(
                    onClick = ::send,
                    enabled = canSend,
                    contentDescription = stringResource(R.string.mobile_send_9bc2575c),
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .testTag(ROOM_THREAD_SEND_TAG),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(if (canSend) colors.ink else colors.hairline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            AlsoSendToRoomRow(
                checked = alsoInRoom,
                enabled = root != null,
                onChange = { alsoInRoom = it },
                modifier = Modifier.windowInsetsPadding(chatBottomInsets()),
            )
        }
    }
}

/** One switch: the whole row toggles, and the switch only draws the state. */
@Composable
private fun AlsoSendToRoomRow(
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.room_thread_also_room)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(start = 20.dp, end = 12.dp)
            .testTag(ROOM_THREAD_ALSO_ROOM_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = Seira.colors.ink2,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.clearAndSetSemantics {}) {
            SeiraSwitch(checked = checked, onCheckedChange = null, contentDescription = label, enabled = enabled, accent = true)
        }
    }
}
