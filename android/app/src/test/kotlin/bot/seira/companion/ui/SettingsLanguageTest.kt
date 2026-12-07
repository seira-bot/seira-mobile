package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.locale.AppLanguage
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsLanguageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun mount(): WiringScene {
        val scene = WiringScene()
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    SettingsScreen(onBack = {})
                }
            }
        }
        compose.waitForIdle()
        return scene
    }

    @Test
    fun `picking a voice language stores it for dictation`() {
        val scene = mount()
        assertNull(scene.environment.chatPreferences.voiceLanguage.value)

        compose.onNodeWithText("Voice language").performScrollTo().performClick()
        compose.onNodeWithTag("voice-language-sheet-id-ID").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals("id-ID", scene.environment.chatPreferences.voiceLanguage.value)
    }

    @Test
    fun `picking follow the phone clears the voice language`() {
        val scene = mount()
        scene.environment.chatPreferences.setVoiceLanguage("de-DE")

        compose.onNodeWithText("Voice language").performScrollTo().performClick()
        compose.onNodeWithTag("voice-language-sheet-follow").performScrollTo().performClick()
        compose.waitForIdle()

        assertNull(scene.environment.chatPreferences.voiceLanguage.value)
    }

    @Test
    fun `picking a display language hands it to the system`() {
        mount()
        val context = RuntimeEnvironment.getApplication()
        assertNull(AppLanguage(context).current())

        compose.onNodeWithText("Language").performScrollTo().performClick()
        compose.onNodeWithTag("display-language-sheet-de").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals("de", AppLanguage(context).current())
    }
}
