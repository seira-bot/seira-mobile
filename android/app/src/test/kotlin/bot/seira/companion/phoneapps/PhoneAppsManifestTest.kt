package bot.seira.companion.phoneapps

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

class PhoneAppsManifestTest {
    private val android = "http://schemas.android.com/apk/res/android"

    @Test
    fun declaresWhatCalendarAndAlarmsNeed() {
        val names = elements("main", "uses-permission").map { it.getAttributeNS(android, "name").substringAfterLast('.') }
        assertTrue(
            names.containsAll(
                listOf("READ_CALENDAR", "WRITE_CALENDAR", "SCHEDULE_EXACT_ALARM", "RECEIVE_BOOT_COMPLETED", "POST_NOTIFICATIONS"),
            ),
        )
    }

    /** Without this permission every alarm is gone after the phone restarts. */
    @Test
    fun theReleaseBuildKeepsTheRestartPermission() {
        val removed = elements("release", "uses-permission").map { it.getAttributeNS(android, "name") }
        assertTrue("android.permission.RECEIVE_BOOT_COMPLETED" !in removed)
    }

    @Test
    fun noOtherAppReachesTheReceiver() {
        val receiver = elements("main", "receiver").single { it.getAttributeNS(android, "name") == ".phoneapps.ReminderReceiver" }
        assertEquals("false", receiver.getAttributeNS(android, "exported"))
    }

    /** Answer starts a Live call, so only the notification of this app may open the ring screen. */
    @Test
    fun noOtherAppAnswersACall() {
        val screen = elements("main", "activity").single { it.getAttributeNS(android, "name") == ".phoneapps.IncomingCallActivity" }
        assertEquals("false", screen.getAttributeNS(android, "exported"))
        assertEquals(0, screen.getElementsByTagName("intent-filter").length)
    }

    private fun elements(sourceSet: String, tag: String): List<Element> {
        val file = generateSequence(File(".").absoluteFile) { it.parentFile }
            .flatMap { sequenceOf(File(it, "src/$sourceSet/AndroidManifest.xml"), File(it, "app/src/$sourceSet/AndroidManifest.xml")) }
            .first { it.isFile }
        val nodes = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file)
            .getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }
}
