package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ReminderRulesTest {
    private val now = 1_000_000L

    private fun reminder(id: String, due: Long? = null, list: String = "Reminders", completedAt: Long? = null) =
        PhoneReminder(id, "Title $id", list = list, due = due, completedAt = completedAt)

    @Test
    fun onlyTheAlarmsListRings() {
        assertEquals(ReminderAlert.ALARM, reminder("a", list = "alarms").alert)
        assertEquals(ReminderAlert.NOTIFICATION, reminder("a").alert)
        assertEquals(ReminderAlert.NOTIFICATION, reminder("a", list = "Shopping").alert)
    }

    @Test
    fun aReminderCannotBeSetInThePast() {
        assertFailsWith<PhoneJobException> { ReminderRules.add(emptyList(), reminder("a", due = now), now) }
        val saved = ReminderRules.add(emptyList(), reminder("a", due = now + 1), now)
        assertFailsWith<PhoneJobException> { ReminderRules.change(saved, "a", now) { it.copy(due = now - 1) } }
        assertEquals("New", ReminderRules.change(saved, "a", now + 5) { it.copy(title = "New") }.single().title)
    }

    @Test
    fun theLimitOfCompletedRemindersIsForEachComputer() {
        val done = List(ReminderRules.MAX_COMPLETED) { reminder("a$it", completedAt = it.toLong()).copy(connectionId = "air") }
        val all = done + reminder("p0", completedAt = -1).copy(connectionId = "pro") + reminder("p1").copy(connectionId = "pro")
        assertEquals(all.map { it.id }, ReminderRules.complete(all, "p1", now).map { it.id })
    }

    @Test
    fun aFullListTakesNoMore() {
        val full = List(ReminderRules.MAX_OPEN) { reminder("$it") }
        assertFailsWith<PhoneJobException> { ReminderRules.add(full, reminder("x"), now) }
    }

    @Test
    fun keepsOnlyTheNewestCompletedOnes() {
        val old = List(ReminderRules.MAX_COMPLETED) { reminder("$it", completedAt = it.toLong()) }
        val after = ReminderRules.complete(old + reminder("x"), "x", now)
        assertEquals(ReminderRules.MAX_COMPLETED, after.size)
        assertEquals(now, ReminderRules.find(after, "x").completedAt)
        assertNull(after.firstOrNull { it.id == "0" })
    }

    @Test
    fun anUnknownIdIsNotFound() {
        val error = assertFailsWith<PhoneJobException> { ReminderRules.delete(emptyList(), "a") }
        assertEquals(PhoneJobCode.NOT_FOUND, error.code)
    }

    @Test
    fun filtersByListTimeAndState() {
        val all = listOf(reminder("late", 30), reminder("soon", 10), reminder("none"), reminder("alarm", 20, "Alarms"), reminder("done", 5, completedAt = 6))
        fun ids(list: String? = null, from: Long? = null, to: Long? = null, completed: Boolean = false) =
            ReminderRules.filter(all, list, from, to, completed).map { it.id }

        assertEquals(listOf("soon", "alarm", "late", "none"), ids())
        assertEquals(listOf("alarm"), ids(list = "alarms"))
        assertEquals(listOf("alarm"), ids(from = 15, to = 25))
        assertEquals(listOf("done"), ids(completed = true))
    }

    @Test
    fun eachDueTimeAlertsOnce() {
        val all = listOf(reminder("a", now - 5), reminder("b", now + 5), reminder("c", now - 9, completedAt = 1), reminder("d"))
        assertEquals("a", ReminderRules.next(all)?.id)

        val (due, rest) = ReminderRules.takeDue(all, now)
        assertEquals(listOf("a"), due.map { it.id })
        assertEquals("b", ReminderRules.next(rest)?.id)
        assertEquals(emptyList(), ReminderRules.takeDue(rest, now).first)

        val snoozed = ReminderRules.change(rest, "a", now) { it.copy(due = now + 1) }
        assertEquals("a", ReminderRules.next(snoozed)?.id)
    }
}
