package bot.seira.companion.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.TestWaits
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Frame
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.storage.ChatPreferences
import bot.seira.companion.ui.home.HomeShell
import bot.seira.companion.waitFor
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The drawer, Settings and Computers offer the admin-only pages only to a pairing that may open them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class HomeDrawerScopeTest {
    @get:Rule val compose = createComposeRule(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val paths = ConcurrentLinkedQueue<String>()

    @Volatile
    private var config = """{"threads":{"maxConcurrentPerBot":3},"continueAfterLimit":{"enabled":true}}"""

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                paths.add(path)
                return when (path) {
                    "/.well-known/seira/environment", "/.well-known/openmausbot/environment" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"environmentId":"environment-1","label":"Fixture"}""")
                    "/api/config" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody(config)
                    "/api/instances" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"instances":[{"instanceId":"codex","displayName":"Codex","snapshot":{"state":"available"}}]}""")
                    "/api/limit-resets" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"checkedAt":1,"engines":[{"engine":"a","name":"A","driver":"claude","usedPercent":1}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun stop() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun requestAFeatureShowsForEveryPairingAndOpensTheIdeasPage() {
        openDrawer(listOf("client"))
        assertEquals(1, rows("Request a feature"))
        compose.onNodeWithTag("home-drawer-request-feature").performClick()
        compose.waitForIdle()
        val opened = Shadows.shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(SettingsPolicy.FEATURE_REQUEST_URL, opened.dataString)
    }

    @Test
    fun aClientOnlyPairingHidesTheAdminOnlyPages() {
        openDrawer(listOf("client"))
        assertEquals(0, rows("Department memory"))
        assertEquals(0, rows("Connected apps"))
        assertEquals(0, rows("AI usage"))
        assertEquals(1, rows("Team map"))
        assertEquals(1, rows("Routine calendar"))
    }

    @Test
    fun anAdminPairingKeepsTheAdminOnlyPages() {
        openDrawer(listOf("admin", "client"))
        assertEquals(1, rows("Department memory"))
        assertEquals(1, rows("Connected apps"))
        assertEquals(1, rows("AI usage"))
        assertEquals(1, rows("Team map"))
    }

    @Test
    fun aClientOnlyPairingLeavesConnectedAppsAndAiUsageOutOfSettingsAndComputers() {
        openDrawer(listOf("client"), wholeApp = true)

        openSettings()
        assertEquals(0, count("Connected apps"))
        assertEquals(0, count("AI usage"))

        openComputers()
        assertEquals(0, count("Connected apps"))
        assertEquals(0, count("AI usage"))
        assertFalse("/api/limit-resets" in paths, "a client-only pairing asked for the admin-only AI usage")
    }

    @Test
    fun anAdminPairingKeepsConnectedAppsInSettingsAndAiUsageInTheDrawerAndComputers() {
        openDrawer(listOf("admin", "client"), wholeApp = true)

        openSettings()
        compose.waitFor { "/api/limit-resets" in paths }
        compose.waitFor { count("AI usage") == 0 }
        assertEquals(1, count("Connected apps"))

        openComputers()
        assertEquals(1, count("Connected apps"))
        assertEquals(1, count("AI usage"))
    }

    @Test
    fun advancedModeOpensYouAndYourBotsFromSettings() {
        openDrawer(listOf("client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("You and your bots"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("You and your bots") == 1 }
        compose.onNodeWithText("You and your bots").performScrollTo().performClick()
        compose.waitFor { count("These are changed on the computer.") == 1 }
        compose.onNodeWithText("Parallel threads").assertExists()
    }

    @Test
    fun advancedModeOpensTheAiPageForAnAdminPairing() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("AI"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("AI") == 1 }
        compose.onNodeWithText("AI").performScrollTo().performClick()
        compose.waitFor { count("Continue work after the limit resets") == 1 }
        assertEquals(1, count("Codex"))
    }

    @Test
    fun aClientOnlyPairingHasNoAiPage() {
        openDrawer(listOf("client"), wholeApp = true)
        openSettings()
        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("You and your bots") == 1 }
        assertEquals(0, count("AI"))
        assertEquals(0, count("Data"))
        assertEquals(0, count("Vault"))
        assertEquals(0, count("Spending"))
        assertEquals(0, count("Import & export"))

        // The People row waits for an answer of the computer, so its absence shows only after a while.
        val quiet = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TestWaits.QUIET_MS)
        compose.waitFor { count("People") > 0 || System.nanoTime() > quiet }
        assertEquals(0, count("People"))
        assertFalse("/api/people/summary" in paths, "a client-only pairing asked who can sign in")
    }

    @Test
    fun advancedModeOpensTheImportAndExportPageForAnAdminPairing() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("Import & export"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("Import & export") == 1 }
        compose.onNodeWithText("Import & export").performScrollTo().performClick()
        compose.waitFor { count("Export full backup") == 1 }
    }

    @Test
    fun advancedModeOpensThePhoneAndDevicesPageForEveryPairing() {
        openDrawer(listOf("client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("Phone & devices"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("Phone & devices") == 1 }
        compose.onNodeWithText("Phone & devices").performScrollTo().performClick()
        compose.waitFor {
            count(
                "This computer does not send its paired phones. Update Seira on the computer to see them. " +
                    "If they still do not show, pair this phone again.",
            ) == 1
        }
    }

    @Test
    fun advancedModeOpensTheVaultPageForAnAdminPairing() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("Vault"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("Vault") == 1 }
        compose.onNodeWithText("Vault").performScrollTo().performClick()
        compose.waitFor {
            count("This computer does not send the names in its Vault. Update Seira on the computer to see them.") == 1
        }
    }

    @Test
    fun advancedModeOpensTheSpendingPageForAnAdminPairing() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("Spending"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("Spending") == 1 }
        compose.onNodeWithText("Spending").performScrollTo().performClick()
        compose.waitFor { count("This computer does not send its spending. Update Seira on the computer to see it.") == 1 }
    }

    @Test
    fun advancedModeOpensTheDataPageForAnAdminPairing() {
        config = """{"threads":{"cleanupDays":90}}"""
        openDrawer(listOf("admin", "client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("Data"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("Data") == 1 }
        compose.onNodeWithText("Data").performScrollTo().performClick()
        compose.waitFor { count("After 90 days") == 1 }
    }

    @Test
    fun advancedModeOpensThePeoplePageForAnAdminPairing() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        openSettings()
        assertEquals(0, count("People"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("People") == 1 }
        compose.onNodeWithText("People").performScrollTo().performClick()
        compose.waitFor {
            count("This computer does not send its people. Update Seira on the computer and this app to see them.") == 1
        }
    }

    @Test
    fun aTeamMemberWhoIsNoAdminSeesNoLimits() {
        config = """{"team":{"id":"t1","name":"Studio"},"profile":{"name":"Ada Lovelace","email":""},
            "threads":{"maxConcurrentPerBot":3}}"""
        openDrawer(listOf("client"), wholeApp = true)
        openSettings()
        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { count("You and your bots") == 1 }
        compose.onNodeWithText("You and your bots").performScrollTo().performClick()
        compose.waitFor { count("Ada Lovelace") == 1 }
        assertEquals(0, count("Limits"))
        assertEquals(0, count("Parallel threads"))
    }

    @Test
    fun newChatOpensWalkieAndBackReturnsHome() {
        openDrawer(listOf("client"), wholeApp = true)
        compose.onNodeWithTag("home-drawer-new").performClick()
        compose.onNodeWithTag("new-chat-walkie").performClick()
        compose.waitFor { compose.onAllNodes(hasTestTag("walkie-screen")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("walkie-bot.${RosterFixture.CHIEF}").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitFor { compose.onAllNodes(hasTestTag("home-menu")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun newChatOpensImportAfterTemplatesAndBackReturnsHome() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.onNodeWithTag("home-drawer-new").performClick()
        compose.waitFor { tagged("new-chat-import") == 1 }
        val tops = listOf("new-chat-templates", "new-chat-import", "new-chat-with.${RosterFixture.CHIEF}")
            .map { compose.onNodeWithTag(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onNodeWithTag("new-chat-import").performClick()
        compose.waitFor { count("Export full backup") == 1 }

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitFor { tagged("home-menu") == 1 }
        assertEquals(0, count("Export full backup"))
        assertEquals(0, count("Your computer"))
    }

    @Test
    fun newChatHasNoImportInSimpleMode() {
        openDrawer(listOf("admin", "client"), wholeApp = true)
        compose.onNodeWithTag("home-drawer-new").performClick()
        compose.waitFor { tagged("new-chat-group") == 1 }
        assertEquals(0, tagged("new-chat-import"))

        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.waitFor { tagged("new-chat-import") == 1 }
    }

    @Test
    fun newChatHasNoImportForAClientOnlyPairing() {
        openDrawer(listOf("client"), wholeApp = true)
        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(true) }
        compose.onNodeWithTag("home-drawer-new").performClick()
        compose.waitFor { tagged("new-chat-group") == 1 }
        assertEquals(0, tagged("new-chat-import"))
    }

    private fun openDrawer(scopes: List<String>, wholeApp: Boolean = false) {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(ChatPreferences.NAME, Context.MODE_PRIVATE).edit().clear().commit()
        scene = WiringScene(
            connection = Connection(
                id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "environment-1",
                serverScopes = scopes,
            ),
            fleet = RosterFixture.fleet(),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        compose.setContent {
            val navigator = remember { CompanionNavigator() }
            val state by scene.session.state.collectAsState()
            CompositionLocalProvider(
                LocalCompanion provides scene.environment,
                LocalHomeHour provides { 9 },
            ) {
                CompanionTheme(darkTheme = false) {
                    if (state.bots.isNotEmpty()) {
                        if (wholeApp) {
                            PairedScreen(resolution = null, bondGeneration = 0, onCommit = { _, _ -> })
                        } else {
                            HomeShell(navigator)
                        }
                    }
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { compose.onAllNodes(hasTestTag("home-menu")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("home-menu").performClick()
        compose.waitFor { rows("Team map") > 0 }
    }

    private fun openSettings() {
        compose.onNodeWithTag("home-drawer-settings").performClick()
        compose.waitFor { count("Your computer") > 0 }
    }

    private fun openComputers() {
        compose.onAllNodes(hasText("Fixture") and hasClickAction()).onFirst().performClick()
        compose.waitFor { compose.onAllNodes(hasTestTag("computers-screen")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun count(label: String): Int = compose.onAllNodes(hasText(label)).fetchSemanticsNodes().size

    private fun tagged(tag: String): Int = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun rows(label: String): Int = compose
        .onAllNodes(hasText(label) and hasAnyAncestor(hasTestTag("home-drawer")))
        .fetchSemanticsNodes()
        .size
}
