package bot.seira.companion.ui.home.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.TodoAdd
import bot.seira.companion.core.TodoDraft
import bot.seira.companion.core.Todos
import bot.seira.companion.ui.HapticCue
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.home.automations.BotChoice
import bot.seira.companion.ui.home.automations.ChosenBotRow
import bot.seira.companion.ui.home.chats.SheetPrimaryButton
import bot.seira.companion.ui.localizedMobileCopy
import bot.seira.companion.ui.rememberHaptics
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.SeiraType

/** A new todo for the Board. It closes once the computer has the todo, and stays open with the text when it does not. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewTodoSheet(onDismiss: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val add by session.todoAdd.collectAsState()
    val haptics = rememberHaptics()

    var title by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var chosenId by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    val bots = remember(state.bots) { Todos.bots(state.bots) }
    val lastUsed = remember(connection?.id) { connection?.id?.let(environment.chatPreferences::lastTodoBot) }
    val chosen = bots.firstOrNull { it.id == chosenId } ?: Todos.defaultBot(bots, lastUsed)

    LaunchedEffect(add) {
        if (add != TodoAdd.Added) return@LaunchedEffect
        connection?.let { computer -> chosen?.let { environment.chatPreferences.setLastTodoBot(computer.id, it.id) } }
        onDismiss()
    }

    val dismissGate = remember(session) {
        { value: SheetValue -> value != SheetValue.Hidden || session.todoAdd.value != TodoAdd.Sending }
    }
    ModalBottomSheet(
        onDismissRequest = { if (session.todoAdd.value != TodoAdd.Sending) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = dismissGate),
        containerColor = Seira.colors.sheet,
    ) {
        if (picking) {
            BotChoice(
                bots = bots,
                selectedId = chosen?.id,
                onPick = {
                    haptics.play(HapticCue.SELECT)
                    chosenId = it.id
                    picking = false
                },
            )
        } else {
            NewTodoForm(
                bot = chosen,
                title = title,
                note = note,
                add = add,
                onTitle = { title = it },
                onNote = { note = it },
                onPickBot = {
                    haptics.play(HapticCue.SELECT)
                    picking = true
                },
                onAdd = {
                    haptics.play(HapticCue.SELECT)
                    chosen?.let { session.addTodo(TodoDraft(title = title, botId = it.id, note = note)) }
                },
                onCheck = session::checkLostTodo,
            )
        }
    }
}

@Composable
internal fun NewTodoForm(
    bot: Bot?,
    title: String,
    note: String,
    add: TodoAdd,
    onTitle: (String) -> Unit,
    onNote: (String) -> Unit,
    onPickBot: () -> Unit,
    onAdd: () -> Unit,
    /** Looks on the Board for a todo whose answer was lost. */
    onCheck: () -> Unit,
) {
    val colors = Seira.colors
    val editable = add.canSend
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp)
            .testTag("new-todo"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.board_todo_add),
            style = SeiraType.title3,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        if (bot != null) {
            ChosenBotRow(bot = bot, onClick = onPickBot, enabled = editable, modifier = Modifier.testTag("new-todo-bot"))
        }
        OutlinedTextField(
            value = title,
            onValueChange = onTitle,
            enabled = editable,
            label = { Text(stringResource(R.string.mobile_title_768e0c1c)) },
            placeholder = { Text(stringResource(R.string.board_todo_title_hint)) },
            isError = title.trim().length > Todos.TITLE_LIMIT,
            supportingText = overLimit(title, Todos.TITLE_LIMIT),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("new-todo-title"),
        )
        OutlinedTextField(
            value = note,
            onValueChange = onNote,
            enabled = editable,
            label = { Text(stringResource(R.string.board_todo_note)) },
            isError = note.trim().length > Todos.NOTE_LIMIT,
            supportingText = overLimit(note, Todos.NOTE_LIMIT),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().testTag("new-todo-note"),
        )
        add.problem()?.let { problem ->
            Text(
                text = problem,
                style = SeiraType.callout,
                color = colors.danger,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("new-todo-problem"),
            )
        }
        if (add is TodoAdd.Unclear) {
            SheetPrimaryButton(
                label = stringResource(R.string.board_todo_check),
                enabled = true,
                tag = "new-todo-check",
                onClick = onCheck,
            )
        } else {
            SheetPrimaryButton(
                label = stringResource(R.string.mobile_add_61cc55aa),
                enabled = editable && bot != null && Todos.canAdd(title, note),
                tag = "new-todo-add",
                onClick = onAdd,
                busy = add == TodoAdd.Sending,
                busyLabel = stringResource(R.string.board_todo_adding),
            )
        }
    }
}

/** The count of a text that is too long, such as 130/120. */
private fun overLimit(text: String, limit: Int): (@Composable () -> Unit)? {
    val length = text.trim().length
    if (length <= limit) return null
    return { Text("$length/$limit") }
}

@Composable
private fun TodoAdd.problem(): String? = when (this) {
    is TodoAdd.Refused -> reason
        ?.let { stringResource(R.string.board_todo_failed_reason, localizedMobileCopy(it)) }
        ?: stringResource(R.string.board_todo_failed)
    TodoAdd.NoRoute -> stringResource(R.string.board_todo_no_route)
    TodoAdd.NotAdded -> stringResource(R.string.board_todo_not_added)
    is TodoAdd.Unclear -> stringResource(R.string.board_todo_unclear)
    TodoAdd.Idle, TodoAdd.Sending, TodoAdd.Added -> null
}
