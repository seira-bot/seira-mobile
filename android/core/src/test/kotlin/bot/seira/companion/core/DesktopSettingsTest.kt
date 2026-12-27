package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSettingsTest {
    private fun settings(body: String) = DesktopSettings.from(CompanionJson.decodeFromString(body))

    private fun notice(on: Boolean, engine: String): BrowserNotice? =
        settings("""{"features":{"browser":$on},"browserEngine":$engine}""").browserNotice

    @Test
    fun aFullAnswerFillsEveryRow() {
        val full = settings(
            """{"features":{"browser":true,"savedSteps":false,"savedStepsHere":true},
                "browserEngine":{"kind":"engine","myChrome":true,"engine":"chrome"},
                "browserProfiles":[{"id":"work","name":"Work"},{"id":"home","name":"Home","browser":"chrome"}],
                "localVm":{"mode":"per-bot","maxInstances":4},"vps":{"configured":true},"box":{"configured":false}}""",
        )
        assertEquals(
            DesktopSettings(
                builtInBrowser = true,
                browserNotice = null,
                privateDesktops = PrivateDesktops.PER_BOT,
                ownServers = true,
                cloudVm = false,
                browserProfiles = listOf("Work", "Home"),
                savedSteps = false,
            ),
            full,
        )
        assertFalse(full.isEmpty)
    }

    @Test
    fun theCapturedAnswerHasNoCloudVmAndNoSavedStepsOffAMac() {
        assertEquals(
            DesktopSettings(
                builtInBrowser = true,
                privateDesktops = PrivateDesktops.SHARED,
                ownServers = false,
                browserProfiles = emptyList(),
            ),
            DesktopSettings.from(decodeFixture("config-desktop-settings")),
        )
    }

    @Test
    fun anOlderAnswerHidesWhatItDoesNotSend() {
        assertEquals(
            DesktopSettings(privateDesktops = PrivateDesktops.SHARED, ownServers = false, cloudVm = false),
            DesktopSettings.from(decodeFixture("config")),
        )
        assertTrue(settings("{}").isEmpty)
        assertTrue(settings("""{"features":{"skillAuthoring":true}}""").isEmpty)
    }

    @Test
    fun anUnknownShapeHidesItsRowAndKeepsTheConfig() {
        for (shape in listOf("null", "3", "\"on\"", "[1]", "{\"later\":true}", "[{\"id\":\"work\"}]", "[{\"name\":4}]")) {
            val config = CompanionJson.decodeFromString<ConfigStatus>(
                """{"features":{"skillAuthoring":false,"browser":$shape,"savedSteps":$shape,"savedStepsHere":$shape},
                    "browserEngine":$shape,"browserProfiles":$shape,"localVm":$shape,"cloudHome":$shape}""",
            )
            assertEquals(false, config.features?.skillAuthoring, shape)
            assertTrue(DesktopSettings.from(config).isEmpty, shape)
        }
        assertNull(settings("""{"localVm":{"mode":"later"}}""").privateDesktops)
        assertNull(settings("""{"browserProfiles":[{"name":"Work"},{"id":"home"}]}""").browserProfiles)
        assertNull(settings("""{"features":{"savedSteps":"on","savedStepsHere":true}}""").savedSteps)
    }

    @Test
    fun theBrowserNoticeSaysWhyTheBrowserDoesNotRun() {
        val installable = """{"kind":"unavailable","installable":true}"""
        assertEquals(BrowserNotice.INSTALLS_FIRST, notice(on = true, installable))
        assertEquals(BrowserNotice.NOT_INSTALLED, notice(on = false, installable))
        for (engine in listOf("""{"kind":"unavailable","installable":false}""", """{"kind":"unavailable"}""")) {
            assertEquals(BrowserNotice.UNAVAILABLE, notice(on = true, engine))
        }
        assertNull(notice(on = false, """{"kind":"engine"}"""))
        assertNull(notice(on = true, """{"kind":"later","installable":true}"""))
    }

    @Test
    fun rowsThatTheDesktopHidesStayHidden() {
        assertNull(settings("""{"localVm":{"mode":"shared"},"cloudHome":true}""").privateDesktops)
        assertNull(settings("""{"features":{"savedSteps":true,"savedStepsHere":false}}""").savedSteps)
        assertNull(settings("""{"features":{"browser":false},"browserProfiles":[]}""").browserProfiles)
        assertEquals(
            listOf("Work"),
            settings("""{"features":{"browser":false},"browserProfiles":[{"name":"Work"}]}""").browserProfiles,
        )
        assertEquals(PrivateDesktops.SHARED, settings("""{"localVm":{"mode":"pool"}}""").privateDesktops)
    }
}
