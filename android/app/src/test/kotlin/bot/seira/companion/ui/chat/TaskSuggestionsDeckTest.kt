package bot.seira.companion.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import bot.seira.companion.core.TaskSuggestion
import bot.seira.companion.core.TaskSuggestionAction
import bot.seira.companion.core.TaskSuggestionState
import bot.seira.companion.core.TaskSuggestionsCard
import bot.seira.companion.ui.CARD_SWIPE_FRAME_TAG
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.SwipeSide
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskSuggestionsDeckTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scene by lazy { WiringScene() }
    private val asked = mutableListOf<Pair<String, TaskSuggestionAction>>()
    private var answer = true

    private fun entry(id: String, title: String, state: TaskSuggestionState = TaskSuggestionState.OPEN) =
        TaskSuggestion(id, title, description = "Why it helps", icon = "calendar", state = state)

    private var card by mutableStateOf(
        TaskSuggestionsCard(
            intro = null,
            suggestions = listOf(entry("s1", "Plan tomorrow"), entry("s2", "Sort the email"), entry("s3", "Draft the summary")),
        ),
    )

    /** Plays the computer: a good answer changes the state, as the `message.patch` frame would. */
    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalCompanion provides scene.environment) {
            CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) {
                TaskSuggestionsDeck(
                    card = card,
                    enabled = true,
                    act = { suggestion, action ->
                        asked += suggestion.id to action
                        if (answer) {
                            val next = when (action) {
                                TaskSuggestionAction.START -> TaskSuggestionState.STARTED
                                TaskSuggestionAction.HIDE -> TaskSuggestionState.HIDDEN
                                TaskSuggestionAction.SHOW -> TaskSuggestionState.OPEN
                            }
                            card = card.copy(suggestions = card.suggestions.map { if (it.id == suggestion.id) it.copy(state = next) else it })
                        }
                        answer
                    },
                )
            }
        }
    }

    @Test
    fun `the deck shows the heading and the first task on top`() {
        show()
        compose.onNodeWithText("Tasks I could help with:").assertExists()
        compose.onNodeWithText("Plan tomorrow").assertExists()
        compose.onAllNodesWithText("Sort the email").assertCountEquals(0)
    }

    @Test
    fun `Start sends the task and the next one comes up`() {
        show()
        compose.onNodeWithTag(TASK_SUGGESTION_START_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf("s1" to TaskSuggestionAction.START), asked)
        compose.onNodeWithText("Started · Plan tomorrow").assertExists()
        compose.onNodeWithText("Sort the email").assertExists()
    }

    @Test
    fun `Hide offers Undo and Undo brings the task back`() {
        show()
        compose.onNodeWithTag(TASK_SUGGESTION_HIDE_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Hidden · Plan tomorrow").assertExists()
        compose.onNodeWithTag(TASK_SUGGESTION_UNDO_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf("s1" to TaskSuggestionAction.HIDE, "s1" to TaskSuggestionAction.SHOW), asked)
        compose.onNodeWithText("Plan tomorrow").assertExists()
        compose.onAllNodesWithTag(TASK_SUGGESTION_UNDO_TAG).assertCountEquals(0)
    }

    @Test
    fun `a swipe right starts and a swipe left hides, through the same path`() {
        show()
        compose.onNodeWithTag(CARD_SWIPE_FRAME_TAG).performTouchInput { swipeRight(startX = centerX - width * 0.3f, endX = right - 40f) }
        compose.waitForIdle()
        compose.onNodeWithTag(CARD_SWIPE_FRAME_TAG).performTouchInput { swipeLeft(startX = centerX + width * 0.3f, endX = left + 40f) }
        compose.waitForIdle()
        assertEquals(listOf("s1" to TaskSuggestionAction.START, "s2" to TaskSuggestionAction.HIDE), asked)
    }

    @Test
    fun `a vertical drag does not decide anything`() {
        show()
        compose.onNodeWithTag(CARD_SWIPE_FRAME_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `screen readers get Start and Hide as actions`() {
        show()
        val actions = compose.onNodeWithTag(CARD_SWIPE_FRAME_TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Start", "Hide"), actions.map { it.label })
    }

    @Test
    fun `a failed ask puts the task back and says so`() {
        answer = false
        show()
        compose.onNodeWithTag(TASK_SUGGESTION_START_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("That did not work. Try again.").assertExists()
        compose.onNodeWithText("Plan tomorrow").assertExists()
    }

    @Test
    fun `the rules keep the order and the local Undo list`() {
        val mixed = TaskSuggestionsCard(
            intro = "Hi",
            suggestions = listOf(
                entry("s1", "A", TaskSuggestionState.HIDDEN),
                entry("s2", "B"),
                entry("s3", "C", TaskSuggestionState.STARTED),
                entry("s4", "D"),
            ),
        )
        assertEquals(listOf("s2", "s4"), TaskSuggestionDeckRules.deck(mixed, busy = emptySet()).map { it.id })
        assertEquals(listOf("s4"), TaskSuggestionDeckRules.deck(mixed, busy = setOf("s2")).map { it.id })
        assertEquals(emptyList(), TaskSuggestionDeckRules.undoable(mixed, hiddenHere = emptySet(), busy = emptySet()))
        assertEquals(listOf("s1"), TaskSuggestionDeckRules.undoable(mixed, hiddenHere = setOf("s1"), busy = emptySet()).map { it.id })
        assertEquals(TaskSuggestionAction.START, TaskSuggestionDeckRules.action(SwipeSide.ALLOW))
        assertEquals(TaskSuggestionAction.HIDE, TaskSuggestionDeckRules.action(SwipeSide.DENY))
        val allHiddenElsewhere = mixed.copy(suggestions = listOf(entry("s1", "A", TaskSuggestionState.HIDDEN)))
        assertEquals(false, TaskSuggestionDeckRules.drawsAnything(allHiddenElsewhere, hiddenHere = emptySet()))
    }
}
