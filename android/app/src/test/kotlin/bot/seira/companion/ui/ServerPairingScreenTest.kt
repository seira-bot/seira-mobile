package bot.seira.companion.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import bot.seira.companion.waitFor
import java.io.File
import org.robolectric.annotation.GraphicsMode
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import bot.seira.companion.core.CompanionJson
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Real pairing form, parser, Session and HTTP client against a disposable server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ServerPairingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var scene: WiringScene
    private lateinit var server: MockWebServer
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var failFirstPair = false
    private var failureStatus = 503
    private var offerEmail = false
    private var verifyStatus = 200

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                if (request.path == "/api/auth/pair") {
                    if (failFirstPair) {
                        failFirstPair = false
                        return MockResponse().setResponseCode(failureStatus).setBody("{\"error\":\"temporarily unavailable\"}")
                    }
                    return MockResponse().setBody("""{"token":"seira_sess_fixture","session":{"id":"s1","label":"Pixel","scopes":["client"]},"environment":{"environmentId":"env-fixture","label":"Headless test server"}}""")
                }
                if (request.path == "/api/auth/email/start") {
                    return MockResponse().setBody("""{"ok":true,"attempt":"attempt-fixture"}""")
                }
                if (request.path == "/api/auth/email/verify") {
                    if (verifyStatus != 200) {
                        return MockResponse().setResponseCode(verifyStatus)
                            .setBody("""{"error":"that code is wrong or has expired; request a new one"}""")
                    }
                    return MockResponse().setBody("""{"token":"seira_sess_fixture","session":{"id":"s1","label":"Pixel","scopes":["client"]},"environment":{"environmentId":"env-fixture","label":"Headless test server"}}""")
                }
                val capabilities = if (offerEmail) ""","capabilities":{"emailSignIn":true,"appEmailSignIn":true}""" else ""
                return MockResponse().setBody("""{"environmentId":"env-fixture","label":"Headless test server"$capabilities}""")
            }
        }
        server.start()
        scene = WiringScene(connection = null, token = null)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) { PairingScreen(onCancel = {}) }
            }
        }
    }

    @After
    fun stop() {
        scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun scannedServerLinkRequiresConfirmationAndPairsThroughServerApi() {
        acceptScan()
        compose.onNodeWithText("Pair with this computer").assertIsDisplayed()
        compose.onNodeWithText(server.url("/").toString().trimEnd('/')).assertIsDisplayed()
        screenshot("server-confirmation")
        assertTrue(requests.isEmpty(), "scanning must not redeem or probe before confirmation")
        compose.onNodeWithText("Pair with this computer").performClick()
        awaitPairing()
        val request = requests.single { it.path == "/api/auth/pair" }
        assertNull(request.getHeader("Authorization"))
        val sent = CompanionJson.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("ABCDEFGHJKLM", sent["code"]?.jsonPrimitive?.content)
        assertEquals("Pixel", sent["label"]?.jsonPrimitive?.content)
        assertNotNull(sent["attemptId"])
        assertTrue(requests.none { it.path == "/api/pair" })
    }

    @Test
    fun manualEntryAcceptsServerCodesAndRetainsSixDigitCompanionCodes() {
        compose.onNodeWithText("Enter a code instead").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(server.url("/").toString().trimEnd('/'))
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        screenshot("manual-code")
        val code = compose.onNode(hasSetTextAction())
        code.performTextInput("123456")
        compose.onNodeWithText("Connect").assertIsEnabled()
        code.performTextReplacement("abcd-efgh-jklm")
        compose.onNodeWithText("Connect").assertIsEnabled().performClick()
        awaitPairing()
    }

    @Test
    fun manualAddressAcceptsPastedServerPairingLink() {
        compose.onNodeWithText("Enter a code instead").performClick()
        compose.onAllNodes(hasSetTextAction())[0]
            .performTextInput(server.url("/pair#code=ABCD-EFGH-JKLM").toString())
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        compose.waitFor {
            compose.onAllNodesWithText("Pair with this computer").fetchSemanticsNodes().isNotEmpty()
        }
        // The link carried the code, so this is the scanner's confirmation, not a code to type.
        compose.onNodeWithText(server.url("/").toString().trimEnd('/')).assertIsDisplayed()
        assertTrue(requests.isEmpty(), "a pasted link must not probe or redeem before confirmation")
        compose.onNodeWithText("Pair with this computer").performScrollTo().performClick()
        awaitPairing()
        val sent = CompanionJson.parseToJsonElement(
            requests.single { it.path == "/api/auth/pair" }.body.readUtf8(),
        ).jsonObject
        assertEquals("ABCDEFGHJKLM", sent["code"]?.jsonPrimitive?.content)
    }

    @Test
    fun serverCodeWithLookalikeSymbolsSaysWhyConnectIsDisabled() {
        val hint = "A server's code is 12 letters and digits, never 0, O, 1 or I."
        compose.onNodeWithText("Enter a code instead").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(server.url("/").toString().trimEnd('/'))
        compose.onNodeWithText("Continue").performScrollTo().performClick()
        val code = compose.onNode(hasSetTextAction())
        code.performTextInput("abcd-efgh-jkl")
        compose.onNodeWithText(hint).assertDoesNotExist()
        code.performTextReplacement("abcd-efgh-jkl0")
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText(hint).assertIsDisplayed()
        code.performTextReplacement("abcd-efgh-jklm")
        compose.onNodeWithText(hint).assertDoesNotExist()
        compose.onNodeWithText("Connect").assertIsEnabled()
    }

    @Test
    fun temporaryServerFailureRetainsTheScannedCodeAndAttemptIdForRetry() {
        failFirstPair = true
        acceptScan()
        compose.onNodeWithText("Pair with this computer").performClick()
        compose.waitFor { scene.session.actionError == null && requests.any { it.path == "/api/auth/pair" } }
        compose.waitFor { compose.onAllNodesWithText("Could not finish connecting to the server. Try again with the same code.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Pair with this computer").performScrollTo().performClick()
        awaitPairing()
        val posts = requests.filter { it.path == "/api/auth/pair" }.map { it.body.readUtf8() }
        assertEquals(2, posts.size)
        assertEquals(posts[0], posts[1])
    }

    @Test
    fun rateLimitRetainsScannedCodeAndAttemptId() {
        failureStatus = 429
        retryAfterRateLimit(manual = false)
    }

    @Test
    fun rateLimitRetainsTypedCodeAndAttemptId() {
        failureStatus = 429
        retryAfterRateLimit(manual = true)
    }

    private fun retryAfterRateLimit(manual: Boolean) {
        failFirstPair = true
        val button = if (manual) {
            compose.onNodeWithText("Enter a code instead").performClick()
            compose.onAllNodes(hasSetTextAction())[0].performTextInput(server.url("/").toString().trimEnd('/'))
            compose.onNodeWithText("Continue").performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).performTextInput("abcd-efgh-jklm")
            "Connect"
        } else {
            acceptScan()
            "Pair with this computer"
        }
        compose.onNodeWithText(button).performScrollTo().performClick()
        compose.waitFor {
            compose.onAllNodesWithText("temporarily unavailable").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(button).performScrollTo().performClick()
        awaitPairing()
        val posts = requests.filter { it.path == "/api/auth/pair" }.map { it.body.readUtf8() }
        assertEquals(2, posts.size)
        assertEquals(posts[0], posts[1])
    }

    @Test
    fun emailSignInIsHiddenWhenTheServerDoesNotOfferIt() {
        chooseTypedServer()
        compose.waitFor { requests.any { it.path?.contains("well-known") == true } }
        compose.waitForIdle()
        compose.onNodeWithText("Sign in with email").assertDoesNotExist()
    }

    @Test
    fun emailSignInSendsACodeAndSignsIn() {
        offerEmail = true
        chooseTypedServer()
        compose.waitFor { compose.onAllNodesWithText("Sign in with email").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Sign in with email").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("dana@example.com")
        compose.onNodeWithText("Send code").performScrollTo().performClick()
        compose.waitFor { requests.any { it.path == "/api/auth/email/start" } }
        compose.waitFor { compose.onAllNodesWithText("Enter the 8-digit code we sent to dana@example.com").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("1234 5678")
        compose.onNodeWithText("Sign in").performScrollTo().performClick()
        awaitPairing()
        val sent = CompanionJson.parseToJsonElement(
            requests.single { it.path == "/api/auth/email/verify" }.body.readUtf8(),
        ).jsonObject
        assertEquals("12345678", sent["code"]?.jsonPrimitive?.content)
        assertEquals("attempt-fixture", sent["attempt"]?.jsonPrimitive?.content)
        assertEquals("dana@example.com", sent["email"]?.jsonPrimitive?.content)
        assertTrue(requests.none { it.path == "/api/auth/pair" })
    }

    @Test
    fun aWrongEmailCodeShowsTheMessageAndKeepsTheAddress() {
        offerEmail = true
        verifyStatus = 401
        chooseTypedServer()
        compose.waitFor { compose.onAllNodesWithText("Sign in with email").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Sign in with email").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("dana@example.com")
        compose.onNodeWithText("Send code").performScrollTo().performClick()
        compose.waitFor { compose.onAllNodesWithText("Enter the 8-digit code we sent to dana@example.com").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("12345678")
        compose.onNodeWithText("Sign in").performScrollTo().performClick()
        compose.waitFor {
            compose.onAllNodesWithText("that code is wrong or has expired; request a new one").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("Enter the 8-digit code we sent to dana@example.com").assertCountEquals(1)
        assertNull(scene.session.connection.value)
    }

    private fun chooseTypedServer() {
        compose.onNodeWithText("Enter a code instead").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(server.url("/").toString().trimEnd('/'))
        compose.onNodeWithText("Continue").performScrollTo().performClick()
    }

    private fun screenshot(name: String) {
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val file = File("build/outputs/server-pairing-screenshots/$name.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun acceptScan() {
        compose.runOnIdle { scene.session.receivePairingURL(server.url("/pair#code=ABCD-EFGH-JKLM").toString()) }
        compose.waitForIdle()
    }

    private fun awaitPairing() {
        compose.waitFor { scene.session.connection.value?.serverEnvironmentId == "env-fixture" }
        assertEquals("Headless test server", scene.session.connection.value?.name)
    }
}
