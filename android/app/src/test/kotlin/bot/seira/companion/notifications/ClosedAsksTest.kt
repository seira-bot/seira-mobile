package bot.seira.companion.notifications

import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.OpenAsk
import bot.seira.companion.core.OpenAsks
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClosedAsksTest {
    private val ask = PostedAsk(NotificationFixture.REQUEST_ID, NotificationFixture.THREAD_ID, postedAt = 0L)
    private val later = ClosedAsks.FRESH_MILLIS + 1
    private val card = NotificationFixture.permissionCard()

    private fun holding(answered: String?) =
        CompanionState(messages = mapOf(ask.threadId to listOf(NotificationFixture.cardMessage(card.copy(answered = answered)))))

    @Test
    fun `an answered card closes its notification and an open one keeps it`() {
        assertTrue(ClosedAsks.isClosed(holding(answered = "allow"), ask))
        assertFalse(ClosedAsks.isClosed(holding(answered = null), ask))
        assertTrue(ClosedAsks.isClosed(holding(answered = null).copy(closedAsks = setOf(ask.requestId)), ask))
        assertTrue(ClosedAsks.isClosed(holding(answered = null).copy(settledAsks = mapOf(ask.requestId to ask.threadId)), ask))
    }

    @Test
    fun `a card the phone never held is closed when the computer's list leaves it out`() {
        assertFalse(ClosedAsks.isClosed(CompanionState(), ask))
        val empty = CompanionState(openAsks = OpenAsks(), openAsksReadAt = later)
        assertFalse(ClosedAsks.isClosed(empty.copy(openAsksReadAt = 1L), ask), "a list read before the notification")
        assertTrue(ClosedAsks.isClosed(empty, ask))
        assertFalse(ClosedAsks.isClosed(CompanionState(openAsks = OpenAsks(complete = false), openAsksReadAt = later), ask))
        val listed = CompanionState(openAsks = OpenAsks(cards = listOf(OpenAsk(ask.threadId, "m1", 1.0, card))), openAsksReadAt = later)
        assertFalse(ClosedAsks.isClosed(listed, ask))
    }
}
