package bot.seira.companion.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Message
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.core.UiPlace
import bot.seira.companion.storage.ChatPreferences
import bot.seira.companion.ui.profile.ProfileTab
import bot.seira.companion.waitFor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class UiPlaceCardTest {
    @get:Rule val compose = createComposeRule(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private val bot: Bot = bot()
    private val opened = mutableListOf<Destination>()
    private var server: MockWebServer? = null
    private var scene: WiringScene? = null

    @Before
    fun clearPreferences() {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(ChatPreferences.NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun stop() {
        scene?.session?.disconnect()
        server?.shutdown()
    }

    private fun line(id: String?, text: String?, role: Message.Role = Message.Role.BOT) =
        Message("m1", role, Message.Kind.TEXT, 1.0, text = text, uiPlace = id?.let(::UiPlace))

    private fun show(message: Message, opener: ((Destination) -> Unit)? = { opened += it }) {
        val wiring = WiringScene(fleet = Fleet(listOf(bot), emptyList()))
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides wiring.environment, LocalUiPlaceOpener provides opener) {
                CompanionTheme(darkTheme = false) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { MessageRow(Chat.BotChat(bot), message) }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The message row merges its descendants, so the tag of the card is only in the unmerged tree. */
    private fun count(tag: String): Int = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun aPlaceThatThisAppLacksShowsItsPathAndNoOpen() {
        show(line("page:ai", "Settings → AI."))
        compose.onNodeWithTag(UI_PLACE_CARD_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Settings → AI").assertIsDisplayed()
        assertEquals(0, count(UI_PLACE_OPEN_TAG))
    }

    @Test
    fun aPlaceWithClicksShowsThemAsSteps() {
        show(line("board.new-todo", BOARD_TODO))
        compose.onNodeWithText("New todo").assertIsDisplayed()
        compose.onNodeWithText("top right of the Board page, a filled button").assertIsDisplayed()
        compose.onNodeWithText("1. Click Board in the sidebar").assertIsDisplayed()
        compose.onNodeWithText("2. Click New todo, at the top right of the page").assertIsDisplayed()
        assertEquals(0, count(UI_PLACE_OPEN_TAG))
    }

    @Test
    fun openGoesToTheScreenOfThisApp() {
        show(line("sidebar.automations", AUTOMATIONS))
        compose.onNodeWithText("Automations").assertIsDisplayed()
        compose.onNodeWithTag(UI_PLACE_OPEN_TAG).performClick()
        assertEquals(listOf<Destination>(Destination.Routines), opened)
    }

    @Test
    fun withoutNavigationTheCardHasNoOpen() {
        show(line("sidebar.automations", AUTOMATIONS), opener = null)
        compose.onNodeWithText("1. Click Automations in the sidebar").assertIsDisplayed()
        assertEquals(0, count(UI_PLACE_OPEN_TAG))
    }

    @Test
    fun anUnknownPlaceShowsTheMessageTextInTheCard() {
        show(line("future.place", "A place that only a newer computer knows."))
        compose.onNodeWithTag(UI_PLACE_CARD_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("A place that only a newer computer knows.").assertIsDisplayed()
        assertEquals(0, count(UI_PLACE_OPEN_TAG))
    }

    @Test
    fun aNormalMessageStaysText() {
        show(line(null, "Settings → AI."))
        compose.onNodeWithText("Settings → AI.").assertIsDisplayed()
        assertEquals(0, count(UI_PLACE_CARD_TAG))
    }

    @Test
    fun onlyABotLineWithTextDrawsTheCard() {
        assertTrue(UiPlaceRules.drawsCard(line("page:ai", "Settings → AI.")))
        assertFalse(UiPlaceRules.drawsCard(line("page:ai", "Settings → AI.", role = Message.Role.USER)))
        assertFalse(UiPlaceRules.drawsCard(line("page:ai", " ")))
        assertFalse(UiPlaceRules.drawsCard(line("page:ai", null)))
        assertFalse(UiPlaceRules.drawsCard(line(null, "Settings → AI.")))
    }

    @Test
    fun theFixedFormsOfTheServerSplitIntoParts() {
        assertEquals(UiPlaceCopy("Settings → AI → Other services"), UiPlaceRules.copy("Settings → AI → Other services."))
        assertEquals(
            UiPlaceCopy("Estates", "in the menu. Formerly called Published apps", listOf("Click your name", "Click Estates")),
            UiPlaceRules.copy("Estates: in the menu. Formerly called Published apps. Clicks: Click your name → Click Estates."),
        )
        assertEquals(UiPlaceCopy("Note: no clicks here."), UiPlaceRules.copy("Note: no clicks here."))
    }

    @Test
    fun adminAndAdvancedPlacesFollowThePairingAndTheMode() {
        fun at(id: String?, botId: String? = "b1", admin: Boolean = false, advanced: Boolean = false) =
            UiPlaceRules.destination(id, botId, admin, advanced)
        assertNull(at("sidebar.apps"))
        assertEquals(Destination.ConnectedApps, at("sidebar.apps", admin = true))
        assertNull(at("sidebar.published-apps"))
        assertEquals(Destination.PublishedApps, at("sidebar.published-apps", advanced = true))
        assertEquals(Destination.BotProfile("b1", ProfileTab.LIBRARY.key), at("panel.tab-library"))
        assertNull(at("panel.tab-library", botId = null))
        assertEquals(Destination.Settings, at("page:appearance"))
        listOf(null, "", "page:ai", "providers", "page:usage", "future.place").forEach {
            assertNull(at(it, admin = true, advanced = true), "$it")
        }
    }

    @Test
    fun inTheWholeAppOpenPushesTheScreenAboveTheChat() {
        val computer = MockWebServer()
        computer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404)
        }
        computer.start()
        server = computer
        val asked = bot.copy(messages = listOf(line("sidebar.settings", SETTINGS)))
        val wiring = WiringScene(
            connection = Connection(id = "fx", name = "Fixture", host = "127.0.0.1", port = computer.port),
            fleet = Fleet(listOf(asked), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene = wiring
        compose.setContent {
            val state by wiring.session.state.collectAsState()
            CompositionLocalProvider(LocalCompanion provides wiring.environment, LocalHomeHour provides { 9 }) {
                CompanionTheme(darkTheme = false) {
                    if (state.bots.isNotEmpty()) PairedScreen(resolution = null, bondGeneration = 0, onCommit = { _, _ -> })
                }
            }
        }
        compose.runOnIdle { wiring.session.connect() }
        compose.waitFor { wiring.environment.callUi.navigator.value != null }
        val navigator = checkNotNull(wiring.environment.callUi.navigator.value)
        val chat = Destination.Chat(ChatTarget.Bot(asked.id, asked.threadId))
        compose.runOnIdle { navigator.push(chat) }
        compose.waitFor { count(UI_PLACE_OPEN_TAG) == 1 }
        compose.onNodeWithTag(UI_PLACE_OPEN_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(Destination.Roster, chat, Destination.Settings), navigator.stack)
    }

    private companion object {
        const val AUTOMATIONS = "Automations: sidebar, a row under Board. Clicks: Click Automations in the sidebar."
        const val SETTINGS = "Settings: in the menu under your name at the bottom of the sidebar. " +
            "Clicks: Click your name at the bottom of the sidebar → Click Settings."
        const val BOARD_TODO = "New todo: top right of the Board page, a filled button. " +
            "Clicks: Click Board in the sidebar → Click New todo, at the top right of the page."
    }
}
