package bot.seira.companion.ui.home.chats

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.HomeDot
import bot.seira.companion.ui.CharacterMood
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.RelativeStamp
import bot.seira.companion.ui.RosterFixture
import bot.seira.companion.ui.WiringScene
import java.util.Locale
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class ChatsRowsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `advanced bot and group rows align timestamps to the trailing edge regardless of name length`() {
        val now = System.currentTimeMillis()
        val lastActivity = (now - 10L * 24 * 60 * 60 * 1000).toDouble()
        val stamp = RelativeStamp.list(lastActivity, now, locale = Locale.getDefault())
        val fleet = RosterFixture.fleet(now)
        val shortBot = fleet.bots.first().copy(id = "bot-short", name = "Ada")
        val longBot = fleet.bots.first().copy(id = "bot-long", name = "Maximilian Vandermeer")
        val shortRoom = fleet.groups.first().copy(id = "room-short", name = "Ops", unread = false)
        val longRoom = fleet.groups.first().copy(id = "room-long", name = "Product and Design Team", unread = true)

        val scene = WiringScene()
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = true) {
                    Column {
                        AdvancedBotRow(
                            bot = shortBot,
                            chief = false,
                            dot = HomeDot.NONE,
                            face = CharacterMood.IDLE,
                            preview = "",
                            lastActivity = lastActivity,
                            threadCount = 1,
                            expanded = false,
                            onOpen = {},
                            onToggleThreads = {},
                            showPreview = false,
                        )
                        AdvancedBotRow(
                            bot = longBot,
                            chief = true,
                            dot = HomeDot.NONE,
                            face = CharacterMood.IDLE,
                            preview = "",
                            lastActivity = lastActivity,
                            threadCount = 2,
                            expanded = false,
                            onOpen = {},
                            onToggleThreads = {},
                            showPreview = false,
                        )
                        GroupChatRow(
                            room = shortRoom,
                            members = listOf(shortBot),
                            preview = "",
                            lastActivity = lastActivity,
                            waiting = false,
                            advanced = true,
                            onOpen = {},
                            showPreview = false,
                        )
                        GroupChatRow(
                            room = longRoom,
                            members = listOf(shortBot, longBot),
                            preview = "",
                            lastActivity = lastActivity,
                            waiting = false,
                            advanced = true,
                            onOpen = {},
                            showPreview = false,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val stamps = compose.onAllNodesWithText(stamp, useUnmergedTree = true)
        assertEquals(4, stamps.fetchSemanticsNodes().size)
        val rights = (0 until 4).map { index -> stamps[index].getBoundsInRoot().right }
        val expectedRight = rights.first()
        assertTrue(expectedRight >= 330.dp, "expected trailing timestamp near 338dp, got $expectedRight")
        rights.forEachIndexed { index, right ->
            assertTrue(
                abs(right.value - expectedRight.value) <= 1f,
                "row $index timestamp right ($right) did not match row 0 ($expectedRight)",
            )
        }
    }

    @Test
    fun `simple mode group rows align timestamps to the trailing edge regardless of name length`() {
        val now = System.currentTimeMillis()
        val lastActivity = (now - 10L * 24 * 60 * 60 * 1000).toDouble()
        val stamp = RelativeStamp.list(lastActivity, now, locale = Locale.getDefault())
        val fleet = RosterFixture.fleet(now)
        val member = fleet.bots.first()
        val shortRoom = fleet.groups.first().copy(id = "room-short", name = "Ops", unread = false)
        val longRoom = fleet.groups.first().copy(id = "room-long", name = "Product and Design Team", unread = true)

        val scene = WiringScene()
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = true) {
                    Column {
                        GroupChatRow(
                            room = shortRoom,
                            members = listOf(member),
                            preview = "Updated",
                            lastActivity = lastActivity,
                            waiting = false,
                            advanced = false,
                            onOpen = {},
                            showPreview = true,
                        )
                        GroupChatRow(
                            room = longRoom,
                            members = listOf(member),
                            preview = "Weekly review summary",
                            lastActivity = lastActivity,
                            waiting = false,
                            advanced = false,
                            onOpen = {},
                            showPreview = true,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val stamps = compose.onAllNodesWithText(stamp, useUnmergedTree = true)
        assertEquals(2, stamps.fetchSemanticsNodes().size)
        val firstRight = stamps[0].getBoundsInRoot().right
        val secondRight = stamps[1].getBoundsInRoot().right
        assertTrue(firstRight >= 336.dp, "expected trailing timestamp near 344dp, got $firstRight")
        assertTrue(
            abs(firstRight.value - secondRight.value) <= 1f,
            "short group timestamp right ($firstRight) did not match long group ($secondRight)",
        )
    }
}
