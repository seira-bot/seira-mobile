package bot.seira.companion.ui.published

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Bot
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.PublishedApp
import bot.seira.companion.core.PublishedAppBot
import bot.seira.companion.core.PublishedAppDeleteRefusal
import bot.seira.companion.core.PublishedAppDeleteResult
import bot.seira.companion.core.PublishedAppsIncluded
import bot.seira.companion.core.PublishedAppsList
import bot.seira.companion.core.Room
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.home.DrawerActions
import bot.seira.companion.ui.home.DrawerState
import bot.seira.companion.ui.home.HomeDrawer
import bot.seira.companion.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
class PublishedAppsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scene by lazy { WiringScene() }
    private val opened = mutableListOf<ChatTarget>()
    private val deleted = mutableListOf<String>()

    private val page = PublishedApp(
        id = "page-1", source = "page", title = "Bakery menu", url = "https://abc.seira.page/",
        bot = PublishedAppBot("b1", "Mira"), threadId = "t2", publishedAt = 1.0, access = "link", canDelete = true,
    )
    private val notLive = PublishedApp(
        id = "inc-1", source = "included", title = "Shop", url = "", status = "not_live", canDelete = false,
    )

    private fun bot(id: String, threadId: String, tasks: String = "") = CompanionJson.decodeFromString<Bot>(
        """{"id":"$id","threadId":"$threadId","name":"Mira","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}
            ${if (tasks.isEmpty()) "" else ",\"tasks\":[{\"threadId\":\"$tasks\",\"title\":\"x\",\"createdAt\":1.0}]"}}""",
    )

    private fun room(id: String, threadId: String) = CompanionJson.decodeFromString<Room>(
        """{"id":"$id","threadId":"$threadId","name":"Ops","memberIds":[],"defaultResponder":{"kind":"auto"},
            "bulletin":"","unread":false,"createdAt":1.0}""",
    )

    private fun show(
        list: PublishedAppsList?,
        failed: Boolean = false,
        answer: PublishedAppDeleteResult = PublishedAppDeleteResult.Deleted,
    ) = compose.setContent {
        CompositionLocalProvider(LocalCompanion provides scene.environment) {
            CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) {
                PublishedAppsBody(
                    list = list,
                    failed = failed,
                    chatFor = { if (it.bot.id.isEmpty()) null else ChatTarget.Bot(it.bot.id, it.threadId.orEmpty()) },
                    onRetry = {},
                    onOpenChat = { opened += it },
                    onDelete = {
                        deleted += it.id
                        answer
                    },
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun theRulesOpenOnlyHttpsAndFindTheConversation() {
        assertTrue(PublishedAppsRules.openable("https://abc.seira.page/"))
        assertFalse(PublishedAppsRules.openable("http://abc.seira.page/"))
        assertFalse(PublishedAppsRules.openable("javascript:alert(1)"))
        assertFalse(PublishedAppsRules.openable("https://user:pw@abc.seira.page/"))
        assertFalse(PublishedAppsRules.openable(""))
        assertTrue(PublishedAppsRules.online(page))
        assertFalse(PublishedAppsRules.online(notLive))

        assertEquals(ChatTarget.Bot("b1", "t2"), PublishedAppsRules.chatFor(page, listOf(bot("b1", "t1", tasks = "t2")), emptyList()))
        assertEquals(ChatTarget.Room("r1", "rt"), PublishedAppsRules.chatFor(page.copy(threadId = "rt"), listOf(bot("b1", "t1")), listOf(room("r1", "rt"))))
        assertEquals(ChatTarget.Bot("b1", "t1"), PublishedAppsRules.chatFor(page.copy(threadId = "gone"), listOf(bot("b1", "t1")), emptyList()))
        assertNull(PublishedAppsRules.chatFor(page, emptyList(), emptyList()))
    }

    @Test
    fun anOnlineAppOffersEveryActionAndAnOfflineOneOnlyItsStatus() {
        show(PublishedAppsList(listOf(page, notLive), PublishedAppsIncluded(1, 3)))

        compose.onNodeWithText("1 of 3 apps included in your plan").assertIsDisplayed()
        compose.onNodeWithTag("published-app-open-page-1").assertIsDisplayed()
        compose.onNodeWithTag("published-app-copy-page-1").assertIsDisplayed()
        compose.onNodeWithText("Ask Mira to change it").performClick()
        assertEquals(listOf<ChatTarget>(ChatTarget.Bot("b1", "t2")), opened)

        compose.onNodeWithText("Not online yet").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("published-app-open-inc-1").assertDoesNotExist()
        compose.onNodeWithTag("published-app-ask-inc-1").assertDoesNotExist()
        compose.onNodeWithTag("published-app-delete-inc-1").assertDoesNotExist()
    }

    @Test
    fun deletingAsksFirstAndShowsTheRefusal() {
        show(PublishedAppsList(listOf(page)), answer = PublishedAppDeleteResult.Refused(PublishedAppDeleteRefusal.FORBIDDEN))

        compose.onNodeWithTag("published-app-delete-page-1").performClick()
        compose.onNodeWithText("Delete “Bakery menu”?").assertIsDisplayed()
        assertTrue(deleted.isEmpty())
        compose.onNodeWithTag("published-app-delete-confirm").performClick()
        compose.waitForIdle()

        assertEquals(listOf("page-1"), deleted)
        compose.onNodeWithText("This app isn't yours to delete.").assertIsDisplayed()
    }

    @Test
    fun anEmptyListSaysSo() {
        show(PublishedAppsList())
        compose.onNodeWithText("Nothing published yet").assertIsDisplayed()
    }

    @Test
    fun aFailedFirstReadSaysSo() {
        show(null, failed = true)
        compose.onNodeWithText("Your published apps couldn't be loaded.").assertIsDisplayed()
    }

    @Test
    fun theDrawerOffersPublishedAppsInAdvancedModeOnly() {
        var advanced by androidx.compose.runtime.mutableStateOf(false)
        var tapped = 0
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) {
                    HomeDrawer(
                        state = DrawerState(
                            computerName = "Mac", connectionText = "Connected", connected = true, departments = emptyList(),
                            selectedDepartment = null, allChatsSelected = true, inboxSelected = false, inboxCount = 0,
                            canAdminister = false, showPublishedApps = advanced,
                        ),
                        actions = DrawerActions(
                            onComputer = {}, onSearch = {}, onAllChats = {}, onDepartment = {}, onAddDepartment = {},
                            onInbox = {}, onTeamMap = {}, onTeamMemory = {}, onCalendar = {}, onConnectedApps = {},
                            onAiUsage = {}, onRequestFeature = {}, onPlanUsage = {}, onSettings = {}, onNew = {},
                            onPublishedApps = { tapped++ },
                        ),
                    )
                }
            }
        }
        compose.onNodeWithTag("drawer-published-apps").assertDoesNotExist()
        advanced = true
        compose.onNodeWithTag("drawer-published-apps").performScrollTo().performClick()
        assertEquals(1, tapped)
    }
}
