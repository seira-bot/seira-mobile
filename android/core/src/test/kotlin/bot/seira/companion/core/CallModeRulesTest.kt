package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CallModeRulesTest {
    private val direct = Chat.BotChat(
        Bot(
            id = "bot-1", threadId = "t1", name = "Scout", title = "", description = "",
            notifications = true, color = "#3366ff", unread = false,
            modelSelection = ModelSelection("codex", "gpt-5"), createdAt = 1.0,
        ),
    )

    private fun group(dm: Boolean? = null) = Chat.RoomChat(
        Room(
            id = "room-1", threadId = "rt", name = "Channel", memberIds = emptyList(),
            defaultResponder = GroupResponder("all"), bulletin = "", unread = false, createdAt = 1.0, dm = dm,
        ),
    )

    private fun line(status: LiveCallStatus = LiveCallStatus.LIVE) = LiveCallState(
        callId = "c1", botId = "bot-2", threadId = "t2", client = "desktop", startedAt = 1.0, status = status,
    )

    @Test
    fun theRowIsForAdvancedModeInAChatWithOneBot() {
        assertTrue(CallModeRules.shows(direct, advanced = true))
        assertFalse(CallModeRules.shows(direct, advanced = false))
        assertFalse(CallModeRules.shows(group(), advanced = true))
        assertFalse(CallModeRules.shows(group(), advanced = false))
        assertFalse(CallModeRules.shows(group(dm = true), advanced = true))
    }

    @Test
    fun aBuildWithoutCallsHasNoRow() {
        assertFalse(CallModeRules.shows(direct, advanced = true, callsEnabled = false))
    }

    @Test
    fun aPossibleCallHasNoReason() {
        assertNull(CallModeRules.block(canStart = true, onThisPhone = false, line = null, configured = true))
        assertNull(CallModeRules.block(canStart = true, onThisPhone = false, line = line(LiveCallStatus.ENDED), configured = true))
    }

    @Test
    fun anUnknownSetupIsNotCalledAMissingKey() {
        assertNull(CallModeRules.block(canStart = true, onThisPhone = false, line = null, configured = null))
    }

    @Test
    fun aComputerWithoutAKeyIsTheReason() {
        assertEquals(
            CallModeBlock.NeedsKey,
            CallModeRules.block(canStart = true, onThisPhone = false, line = null, configured = false),
        )
    }

    @Test
    fun aRunningCallIsTheReasonBeforeAMissingKey() {
        assertEquals(
            CallModeBlock.Busy(line()),
            CallModeRules.block(canStart = false, onThisPhone = false, line = line(), configured = false),
        )
        assertEquals(
            CallModeBlock.OnThisPhone,
            CallModeRules.block(canStart = false, onThisPhone = true, line = line(), configured = true),
        )
    }
}
