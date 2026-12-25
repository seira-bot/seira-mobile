package bot.seira.companion.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/**
 * A session call that is still in flight when the paired computer changes must
 * not touch the new computer: no state commit, no error banner, no success
 * result. Each test parks one request, switches the computer, releases the
 * request and checks the new computer's view. The control test shows the same
 * call still works when the computer does not change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRuntimeIsolationTest {
    private val air = Connection(id = "air", name = "MacBook Air", host = "air.local", port = 8810)
    private val pro = Connection(id = "pro", name = "MacBook Pro", host = "pro.local", port = 8810)
    private val adminServer = air.copy(serverEnvironmentId = "server", serverScopes = listOf("admin"))

    private val scout = Bot(
        id = "bot-1",
        threadId = "thread-1",
        name = "Scout",
        title = "coder",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("i", "m"),
        createdAt = 1.0,
        tasks = listOf(BotTask("thread-1", "Task 1", 1.0), BotTask("thread-2", "Task 2", 2.0)),
    )

    @Test
    fun anApprovalChangeAnsweredByTheOldComputerIsRefusedAndNotCommitted() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(scout)}}""")
        val session = session(gate)

        val shown = session.runtimeBinding()!!
        val result = async { session.setApprovalMode(scout, "thread-1", ApprovalMode.EDITS, expected = shown) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertTrue(result.await() is ApprovalModeResult.Refused, "the old computer's answer is not a change")
        assertTrue(session.state.value.bots.isEmpty(), "the old computer's bot must not appear on the new one")
        assertNull(session.actionError)
    }

    @Test
    fun anApprovalFailureFromTheOldComputerShowsNoReasonOnTheNewOne() = runTest {
        val gate = Gate(status = 403, body = """{"error":"old computer refused"}""")
        val session = session(gate)

        val shown = session.runtimeBinding()!!
        val result = async { session.setApprovalMode(scout, "thread-1", ApprovalMode.FULL, expected = shown) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        val refusal = (result.await() as ApprovalModeResult.Refused).refusal
        assertTrue(refusal is ApprovalModeRefusal.Other, "a retired runtime gives no typed reason: $refusal")
        assertNull(session.actionError)
    }

    @Test
    fun aBotCreatedOnTheOldComputerIsNotAddedToTheNewOne() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(scout)}}""")
        val session = session(gate)

        val result = async { session.createBot() }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await())
        assertTrue(session.state.value.bots.isEmpty())
        assertNull(session.actionError)
    }

    @Test
    fun aFailedCreateOnTheOldComputerRaisesNoErrorOnTheNewOne() = runTest {
        val gate = Gate(status = 500, body = """{"error":"old computer failed"}""")
        val session = session(gate)

        val result = async { session.createBot() }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await())
        assertNull(session.actionError, "an error of the old computer must not show on the new one")
    }

    @Test
    fun aTaskChangeAnsweredByTheOldComputerGivesTheOfflineValueAndCommitsNothing() = runTest {
        val created = scout.copy(threadId = "thread-3")
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(created)}}""")
        val session = session(gate)

        val result = async { session.createTask(scout, null) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await())
        assertTrue(session.state.value.bots.isEmpty())
        assertNull(session.actionError)
    }

    @Test
    fun aProfileChangeAnsweredByTheOldComputerIsDropped() = runTest {
        val renamed = scout.copy(name = "Renamed")
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(renamed)}}""")
        val session = session(gate)

        val result = async { session.updateProfile(BotProfilePatch(name = "Renamed"), scout) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await())
        assertTrue(session.state.value.bots.isEmpty())
        assertNull(session.actionError)
    }

    @Test
    fun aModelChangeAnsweredByTheOldComputerIsDropped() = runTest {
        val changed = scout.copy(modelSelection = ModelSelection("i", "other"))
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(changed)}}""")
        val session = session(gate)

        val result = async { session.updateModel(ModelSelection("i", "other"), scout) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await(), "the old computer's bot is not this computer's answer")
        assertTrue(session.state.value.bots.isEmpty(), "approval information of the old computer must not be applied")
        assertNull(session.actionError)
    }

    @Test
    fun aThreadReadThatFailsOnTheOldComputerShowsNoErrorOnTheNewOne() = runTest {
        val gate = Gate(status = 500, body = """{"error":"old computer failed"}""")
        val session = session(gate)

        val read = async { session.loadThread("thread-1") }
        gate.awaitParked()
        switchToPro(session)
        gate.release()
        read.await()

        assertNull(session.actionError, "an error of the old computer must not show on the new one")
    }

    @Test
    fun aRefusedSignInOfTheOldComputerDoesNotRevokeTheNewOne() = runTest {
        val gate = Gate(status = 401, body = """{"error":"old session revoked"}""")
        val session = session(gate)

        val call = async { session.interrupt(scout) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()
        call.await()

        assertTrue(session.status.value !is Session.Status.Unauthorized, "the new computer is not unauthorized")
        assertNull(session.actionError)
    }

    @Test
    fun aRequestStartedBeforeASwitchBackToTheSameComputerIsStillRetired() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(scout)}}""")
        val session = session(gate)

        val shown = session.runtimeBinding()!!
        val result = async { session.setApprovalMode(scout, "thread-1", ApprovalMode.EDITS, expected = shown) }
        gate.awaitParked()
        switchToPro(session)
        session.switchComputer(air.id)
        runCurrent()
        assertEquals(air, session.connection.value, "the same pairing id is active again")
        gate.release()

        assertTrue(result.await() is ApprovalModeResult.Refused, "a replaced runtime with the same id is another runtime")
        assertTrue(session.state.value.bots.isEmpty())
    }

    @Test
    fun aWorkspaceChangeRetiresARequestOfTheSamePairing() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(scout)}}""")
        val session = session(gate)

        val shown = session.runtimeBinding()!!
        val result = async { session.setApprovalMode(scout, "thread-1", ApprovalMode.EDITS, expected = shown) }
        gate.awaitParked()
        session.reloadAfterWorkspaceChange(air.id)
        runCurrent()
        gate.release()

        assertTrue(result.await() is ApprovalModeResult.Refused, "the answer belongs to the workspace that was left")
        assertTrue(session.state.value.bots.isEmpty())
    }

    @Test
    fun anApprovalSheetOpenedForAnotherComputerSendsNothing() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(scout)}}""")
        val session = session(gate)
        val shownFor = session.runtimeBinding()
        assertTrue(shownFor != null && session.isCurrent(shownFor), "the binding is current while nothing changes")
        switchToPro(session)
        assertTrue(!session.isCurrent(shownFor!!), "the binding of the left computer is retired")

        val result = session.setApprovalMode(scout, "thread-1", ApprovalMode.EDITS, expected = shownFor!!)

        assertTrue(result is ApprovalModeResult.Refused)
        assertEquals(0, gate.requests.get(), "a retired sheet must not reach the network")
        assertTrue(session.state.value.bots.isEmpty())
    }

    private val unreadScout = scout.copy(
        unread = true,
        tasks = listOf(BotTask("thread-1", "Task 1", 1.0), BotTask("thread-2", "Task 2", 2.0, unread = true)),
    )

    private suspend fun TestScope.sessionShowingUnreadBot(gate: Gate): Session {
        val session = session(gate, Fleet(listOf(unreadScout), emptyList()))
        // Opening the task loads the bot into the state without a request to the gate.
        session.openNotification(requireNotNull(NotificationTarget.from("bot-1", "thread-1")))
        assertEquals(listOf("thread-1", "thread-2"), session.state.value.bot("bot-1")?.unreadThreadIds())
        return session
    }

    @Test
    fun aMarkAllReadThatOutlivesAComputerSwitchSendsNoFurtherRequest() = runTest {
        val gate = Gate(status = 200, body = "{}")
        val session = sessionShowingUnreadBot(gate)

        val result = async { session.markBotAllRead("bot-1") }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(false, result.await(), "a batch of the old computer reports nothing for the new one")
        assertEquals(1, gate.requests.get(), "the second read must not be sent once the runtime retired")
    }

    @Test
    fun aMarkAllReadStillSendsEveryReadWhenTheComputerDoesNotChange() = runTest {
        val gate = Gate(status = 200, body = "{}")
        val session = sessionShowingUnreadBot(gate)

        val result = async { session.markBotAllRead("bot-1") }
        gate.awaitParked()
        gate.release()

        assertEquals(true, result.await(), "control")
        assertEquals(2, gate.requests.get())
    }

    @Test
    fun aTranscriptExportAnsweredByTheOldComputerIsDropped() = runTest {
        val gate = Gate(status = 200, body = "old computer transcript")
        val session = session(gate)

        val shown = session.runtimeBinding()!!
        val result = async { session.export("thread-1", "md") }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await(), "the old computer's transcript must not reach the new computer's screen")
        assertEquals(false, session.isCurrent(shown), "the screen that asked must see its runtime retired")
        assertNull(session.actionError)
    }

    @Test
    fun aTranscriptExportStillArrivesWhenTheComputerDoesNotChange() = runTest {
        val gate = Gate(status = 200, body = "transcript")
        val session = session(gate)

        val result = async { session.export("thread-1", "md") }
        gate.awaitParked()
        gate.release()

        assertEquals("transcript", result.await()?.data?.toString(Charsets.UTF_8), "control")
    }

    @Test
    fun theRuntimeEpochMovesOnWhenTheComputerChanges() = runTest {
        val session = session(Gate(status = 200, body = "{}"))
        val before = session.runtimeEpoch.value

        switchToPro(session)

        assertTrue(session.runtimeEpoch.value > before)
    }

    @Test
    fun theSameCallsStillWorkWhenTheComputerDoesNotChange() = runTest {
        val edited = scout.copy()
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(edited)}}""")
        val session = session(gate)

        val shown = session.runtimeBinding()!!
        val result = async { session.setApprovalMode(scout, "thread-1", ApprovalMode.EDITS, expected = shown) }
        gate.awaitParked()
        gate.release()

        val changed = result.await()
        assertTrue(changed is ApprovalModeResult.Changed, "control: $changed")
        assertEquals(listOf("bot-1"), session.state.value.bots.map { it.id })
        assertNull(session.actionError)
    }

    private fun approvalBot(mode: String) = scout.copy(
        approvalMode = mode,
        tasks = listOf(BotTask("thread-1", "Task 1", 1.0, approvalMode = mode)),
    )

    @Test
    fun aPinAnsweredByTheOldComputerIsDroppedWithItsApprovalInformation() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(approvalBot("full").copy(pinned = true))}}""")
        val session = session(gate)

        val result = async { session.setBotFlags("bot-1", pinned = true) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(false, result.await(), "a pin of the old computer is not a pin on the new one")
        assertTrue(session.state.value.bots.isEmpty(), "the old computer's bot must not appear on the new one")
        assertNull(session.approvalMode(scout, "thread-1"), "no approval level of the old computer may show on the new one")
        assertNull(session.actionError)
    }

    private val builtIn = scout.copy(defaultBot = JsonObject(emptyMap()))

    @Test
    fun hidingTheDefaultBotCommitsTheAnswer() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(builtIn.copy(sidebarHidden = true))}}""")
        val session = session(gate)

        val result = async { session.setSidebarHidden("bot-1", hidden = true) }
        gate.awaitParked()
        gate.release()

        assertEquals(true, result.await())
        assertEquals(true, session.state.value.bot("bot-1")?.isOffSidebar)
    }

    @Test
    fun hidingFailsWhenTheComputerLeavesTheFieldAsItWas() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(builtIn)}}""")
        val session = session(gate)

        val result = async { session.setSidebarHidden("bot-1", hidden = true) }
        gate.awaitParked()
        gate.release()

        assertEquals(false, result.await())
        assertEquals(false, session.state.value.bot("bot-1")?.isOffSidebar)
    }

    @Test
    fun aPinStillCommitsWhenTheComputerDoesNotChange() = runTest {
        val gate = Gate(status = 200, body = """{"bot":${CompanionJson.encodeToString(scout.copy(pinned = true))}}""")
        val session = session(gate)

        val result = async { session.setBotFlags("bot-1", pinned = true) }
        gate.awaitParked()
        gate.release()

        assertEquals(true, result.await(), "control")
        assertEquals(true, session.state.value.bot("bot-1")?.pinned)
    }

    @Test
    fun aMoveToADepartmentAnsweredByTheOldComputerChangesNothingOnTheNewOne() = runTest {
        val moved = scout.copy(section = "Ops")
        val gate = Gate(status = 200, body = """{"section":"Ops","sections":["Ops"],"bots":[${CompanionJson.encodeToString(moved)}]}""")
        val session = session(gate)

        val result = async { session.moveToDepartment("bot-1", "Ops") }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(false, result.await(), "the old computer's answer is not a move on the new one")
        assertTrue(session.state.value.bots.isEmpty())
        assertTrue(session.state.value.declaredSections.isEmpty(), "department names of the old computer must not carry over")
        assertNull(session.actionError)
    }

    @Test
    fun aMoveToADepartmentStillCommitsWhenTheComputerDoesNotChange() = runTest {
        val moved = scout.copy(section = "Ops")
        val gate = Gate(status = 200, body = """{"section":"Ops","sections":["Ops"],"bots":[${CompanionJson.encodeToString(moved)}]}""")
        val session = session(gate)

        val result = async { session.moveToDepartment("bot-1", "Ops") }
        gate.awaitParked()
        gate.release()

        assertEquals(true, result.await(), "control")
        assertEquals(listOf("Ops"), session.state.value.declaredSections)
        assertEquals("Ops", session.state.value.bot("bot-1")?.section)
    }

    @Test
    fun aFailedDepartmentChangeOnTheOldComputerRaisesNoErrorOnTheNewOne() = runTest {
        val gate = Gate(status = 500, body = """{"error":"old computer failed"}""")
        val session = session(gate)

        val result = async { session.assignSection("Ops", listOf("bot-1")) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertNull(result.await())
        assertNull(session.actionError, "an error of the old computer must not show on the new one")
    }

    @Test
    fun aDepartmentNameDoesNotSurviveAComputerSwitch() = runTest {
        val gate = Gate(status = 200, body = """{"section":"Ops","sections":["Ops"],"bots":[]}""")
        val session = session(gate)

        val result = async { session.assignSection("Ops", emptyList()) }
        gate.awaitParked()
        gate.release()
        result.await()
        assertEquals(listOf("Ops"), session.state.value.declaredSections, "control")

        switchToPro(session)

        assertTrue(session.state.value.declaredSections.isEmpty(), "an empty department of one computer must not show on the next")
    }

    @Test
    fun startFreshSendsOnlyTheConfirmedLeafOfTheCurrentBranch() = runTest {
        val gate = Gate(status = 200, body = """{"threadId":"thread-1","ok":true}""")
        gate.release()
        val messages = listOf(Message("leaf", Message.Role.BOT, Message.Kind.TEXT, 1.0))
        val bot = scout.copy(messages = messages, activeLeafId = "leaf")
        val session = session(gate, Fleet(listOf(bot), emptyList()), live = true)
        session.connect()
        runCurrent()
        val binding = requireNotNull(session.accessBinding())
        val target = ContextTarget.from(bot.id, bot.threadId, false, messages)

        for (leafId in listOf(null, "", " ", "other")) {
            assertEquals(false, session.performContextAction(binding, target, ContextAction.START_FRESH, leafId))
        }
        assertEquals(0, gate.requests.get())
        assertTrue(session.performContextAction(binding, target, ContextAction.START_FRESH, leafId = "leaf"))
        assertEquals(1, gate.requests.get())
        val sent = CompanionJson.parseToJsonElement(gate.bodies.single()).jsonObject
        assertEquals(bot.threadId, sent.getValue("threadId").jsonPrimitive.content)
        assertEquals("leaf", sent.getValue("leafId").jsonPrimitive.content)
    }

    @Test
    fun contextNeedsTheActiveBranchToBeLoaded() = runTest {
        val gate = Gate(status = 409, body = "{}")
        gate.release()
        val messages = listOf(Message("old", Message.Role.BOT, Message.Kind.TEXT, 1.0))
        val bot = scout.copy(messages = messages, activeLeafId = "missing")
        val session = session(gate, Fleet(listOf(bot), emptyList()), live = true)
        session.connect()
        runCurrent()
        assertEquals(Session.Status.Live, session.status.value)
        val binding = requireNotNull(session.accessBinding())
        val target = ContextTarget.from(bot.id, bot.threadId, false, messages)
        assertTrue(target.confirmsLeaf("old"))
        assertNull(session.contextReport(binding, target))
        assertEquals(false, session.performContextAction(binding, target, ContextAction.START_FRESH, leafId = "old"))
        assertEquals(0, gate.requests.get())
    }

    @Test
    fun contextCannotResetAConversationDuringAnEdit() = runTest {
        val gate = Gate(status = 409, body = "{}")
        val message = Message("original", Message.Role.USER, Message.Kind.TEXT, 1.0, text = "before")
        val bot = scout.copy(messages = listOf(message))
        val session = session(gate, Fleet(listOf(bot), emptyList()), live = true)
        session.connect()
        runCurrent()
        val binding = requireNotNull(session.accessBinding())
        val edit = async { session.edit(message, bot, "after") }
        gate.awaitParked()
        try {
            val visible = session.state.value.visibleTranscript(bot.threadId)
            val target = ContextTarget.from(bot.id, bot.threadId, false, visible)
            val pendingLeaf = session.state.value.pendingEdits.getValue(bot.threadId).placeholderId
            assertTrue(target.confirmsLeaf(pendingLeaf))
            assertEquals(false, session.performContextAction(binding, target, ContextAction.START_FRESH, leafId = pendingLeaf))
            assertEquals(1, gate.requests.get())
        } finally {
            gate.release()
        }
        edit.await()
    }

    @Test
    fun contextDiscardsAnOldAnswerAndNeverSendsAStaleConfirmation() = runTest {
        val gate = Gate(status = 200, body = """{"threadId":"thread-1","leafId":"leaf","breakdown":null}""")
        val messages = listOf(Message("leaf", Message.Role.BOT, Message.Kind.TEXT, 1.0))
        val bot = scout.copy(messages = messages)
        val session = session(gate, Fleet(listOf(bot), emptyList()), live = true)
        session.connect()
        runCurrent()
        assertEquals(Session.Status.Live, session.status.value)
        val binding = requireNotNull(session.accessBinding())
        val target = ContextTarget.from(bot.id, bot.threadId, false, messages)
        val otherBranch = ContextTarget.from(bot.id, bot.threadId, false, listOf(messages.first().copy(id = "other")))
        assertTrue(otherBranch.confirmsLeaf("other"))
        assertEquals(false, session.performContextAction(binding, otherBranch, ContextAction.START_FRESH, leafId = "other"))
        assertEquals(0, gate.requests.get())
        val reply = async { session.contextReport(binding, target) }
        gate.awaitParked()
        session.switchComputer(pro.id)
        runCurrent()
        assertEquals(Session.Status.Live, session.status.value)
        assertEquals(pro.promoting(pro.orderedEndpoints.first()), session.connection.value)
        gate.release()
        assertNull(reply.await())
        assertTrue(target.confirmsLeaf("leaf"))
        assertEquals(false, session.performContextAction(binding, target, ContextAction.START_FRESH, leafId = "leaf"))
        assertEquals(1, gate.requests.get())
        assertNull(session.actionError)
    }

    @Test
    fun departmentDeleteSendsNoRequestFromDesktopOrNonAdminServerPairings() = runTest {
        for (connection in listOf(air, adminServer.copy(serverScopes = listOf("read")))) {
            val gate = Gate(status = 200, body = """{"sections":[]}""")
            val session = session(gate, active = connection)
            val access = requireNotNull(session.accessBinding())
            gate.release()

            assertEquals(false, session.deleteSection("Ops", access))
            assertEquals(0, gate.requests.get())
        }
    }

    @Test
    fun aDepartmentDeleteConfirmedAfterSwitchDoesNotReachEitherComputer() = runTest {
        val gate = Gate(status = 200, body = """{"sections":[]}""")
        val otherServer = pro.copy(serverEnvironmentId = "other-server", serverScopes = listOf("admin"))
        val session = session(gate, active = adminServer, other = otherServer)
        val access = session.accessBinding()!!
        session.activateComputer(otherServer.id)
        assertEquals(otherServer, session.connection.value)
        gate.release()

        assertEquals(false, session.deleteSection("Ops", access))
        assertEquals(0, gate.requests.get())
    }

    @Test
    fun aDepartmentDeleteReplyFromTheOldComputerDoesNotReplaceTheNewList() = runTest {
        val gate = Gate(status = 200, body = """{"sections":["Old computer only"]}""")
        val session = session(gate, active = adminServer)
        val access = session.accessBinding()!!

        val result = async { session.deleteSection("Ops", access) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(false, result.await())
        assertTrue(session.state.value.declaredSections.isEmpty())
    }

    @Test
    fun aDepartmentDeleteRefusalKeepsTheListAndShowsTheServerMessage() = runTest {
        val gate = Gate(status = 403, body = """{"error":"Only the computer can delete this department."}""")
        val session = session(
            gate,
            Fleet(listOf(scout), emptyList(), sections = listOf("Ops")),
            active = adminServer,
        )
        session.openNotification(requireNotNull(NotificationTarget.from(scout.id, scout.threadId)))
        assertEquals(listOf("Ops"), session.state.value.declaredSections)
        val access = session.accessBinding()!!
        gate.release()

        assertEquals(false, session.deleteSection("Ops", access))
        assertEquals(listOf("Ops"), session.state.value.declaredSections)
        assertEquals("Only the computer can delete this department.", session.actionError)
    }

    @Test
    fun departmentRenameSendsNoRequestFromDesktopOrNonAdminServerPairings() = runTest {
        for (connection in listOf(air, adminServer.copy(serverScopes = listOf("read")))) {
            val gate = Gate(status = 200, body = """{"sections":["Growth"]}""")
            val session = session(gate, active = connection)
            val access = requireNotNull(session.accessBinding())
            gate.release()

            assertEquals(Session.RenameSectionResult.Ignored, session.renameSection("Ops", "Growth", access))
            assertEquals(0, gate.requests.get())
        }
    }

    @Test
    fun departmentRenameUpdatesDeclaredSectionsAndSurfacesRefusal() = runTest {
        val accepted = Gate(status = 200, body = """{"sections":["Platform"]}""")
        val okSession = session(accepted, Fleet(listOf(scout), emptyList(), sections = listOf("Ops")), active = adminServer)
        val okAccess = requireNotNull(okSession.accessBinding())
        accepted.release()

        assertEquals(Session.RenameSectionResult.Renamed, okSession.renameSection("Ops", "Platform", okAccess))
        assertEquals(listOf("Platform"), okSession.state.value.declaredSections)

        val refused = Gate(status = 403, body = """{"error":"Renaming this department would change folder access."}""")
        val refusedSession = session(refused, Fleet(listOf(scout), emptyList(), sections = listOf("Ops")), active = adminServer)
        refusedSession.openNotification(requireNotNull(NotificationTarget.from(scout.id, scout.threadId)))
        assertEquals(listOf("Ops"), refusedSession.state.value.declaredSections)
        val refusedAccess = requireNotNull(refusedSession.accessBinding())
        refused.release()

        assertEquals(
            Session.RenameSectionResult.Refused("Renaming this department would change folder access."),
            refusedSession.renameSection("Ops", "Revenue", refusedAccess),
        )
        assertEquals(listOf("Ops"), refusedSession.state.value.declaredSections)
    }

    @Test
    fun aDepartmentRenameReplyFromTheOldComputerDoesNotReplaceTheNewList() = runTest {
        val gate = Gate(status = 200, body = """{"sections":["Old computer only"]}""")
        val session = session(gate, active = adminServer)
        val access = session.accessBinding()!!

        val result = async { session.renameSection("Ops", "Platform", access) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(Session.RenameSectionResult.Ignored, result.await())
        assertTrue(session.state.value.declaredSections.isEmpty())
    }

    @Test
    fun aDepartmentPauseIsForAdminsAndKeepsARefusalOffTheErrorBar() = runTest {
        val body = """{"departments":["Ops"],"bots":[],"heldBots":[],"all":false}"""
        val memberGate = Gate(status = 200, body = body)
        val member = session(memberGate, active = adminServer.copy(serverScopes = listOf("read")))
        val memberAccess = requireNotNull(member.accessBinding())
        memberGate.release()
        assertEquals(null, member.loadDepartmentPauseState(memberAccess))
        assertEquals(null, member.setDepartmentPaused("Ops", true, memberAccess))
        assertEquals(0, memberGate.requests.get())

        for (connection in listOf(air, adminServer)) {
            val gate = Gate(status = 200, body = body)
            val session = session(gate, active = connection)
            val access = requireNotNull(session.accessBinding())
            gate.release()
            assertEquals(listOf("Ops"), session.setDepartmentPaused("Ops", true, access)?.departments)
        }

        val refusedGate = Gate(status = 404, body = """{"error":"no route"}""")
        val refused = session(refusedGate, active = adminServer)
        val refusedAccess = requireNotNull(refused.accessBinding())
        refusedGate.release()
        assertEquals(null, refused.loadDepartmentPauseState(refusedAccess))
        assertEquals(null, refused.setDepartmentPaused("Ops", true, refusedAccess))
        assertEquals(null, refused.actionError)
    }

    @Test
    fun aDepartmentPauseAnsweredByTheOldComputerIsDropped() = runTest {
        val gate = Gate(status = 200, body = """{"departments":["Ops"]}""")
        val session = session(gate, active = adminServer)
        val access = requireNotNull(session.accessBinding())

        val result = async { session.setDepartmentPaused("Ops", true, access) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(null, result.await())
    }

    @Test
    fun aCompactAnsweredByTheOldComputerGivesTheOfflineValue() = runTest {
        val gate = Gate(status = 202, body = "{}")
        val session = session(gate)

        val result = async { session.compact(scout) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(false, result.await(), "the old computer took the request, the new one did not")
        assertNull(session.actionError)
    }

    @Test
    fun aFailedCompactOnTheOldComputerRaisesNoErrorOnTheNewOne() = runTest {
        val gate = Gate(status = 500, body = """{"error":"old computer failed"}""")
        val session = session(gate)

        val result = async { session.compact(scout) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()

        assertEquals(false, result.await())
        assertNull(session.actionError, "an error of the old computer must not show on the new one")
    }

    @Test
    fun aCompactStillReportsTheRequestWhenTheComputerDoesNotChange() = runTest {
        val gate = Gate(status = 202, body = "{}")
        val session = session(gate)

        val result = async { session.compact(scout) }
        gate.awaitParked()
        gate.release()

        assertEquals(true, result.await(), "control")
        assertEquals(1, gate.requests.get())
    }

    private val sessionAllowCard = OptionCard(
        title = "Run a command?",
        subtitle = "git status",
        options = listOf("Allow once", "Deny", "Always allow"),
        requestId = "r1",
        tool = "Bash",
        allowSession = true,
    )

    @Test
    fun anAllowForTheSessionSendsNothingUnlessTheCardOffersIt() = runTest {
        val gate = Gate(status = 200, body = "{}")
        gate.release()
        val session = session(gate)
        val chat = Chat.BotChat(scout)

        session.allowForSession(chat, sessionAllowCard, advancedMode = false)
        session.allowForSession(chat, sessionAllowCard.copy(allowSession = null), advancedMode = true)
        session.allowForSession(chat, sessionAllowCard.copy(tool = null), advancedMode = true)
        session.allowForSession(chat, sessionAllowCard.copy(answered = "Allow once"), advancedMode = true)
        session.allowForSession(chat, sessionAllowCard.copy(requestId = null), advancedMode = true)

        assertEquals(0, gate.requests.get(), "no request may leave the phone")
    }

    @Test
    fun anAllowForTheSessionSendsOneAllowWithAlwaysWhileTheComputerStays() = runTest {
        val gate = Gate(status = 200, body = "{}")
        val session = session(gate)

        val result = async { session.allowForSession(Chat.BotChat(scout), sessionAllowCard, advancedMode = true) }
        gate.awaitParked()
        gate.release()
        result.await()

        assertEquals(1, gate.requests.get(), "control")
        val sent = CompanionJson.parseToJsonElement(gate.bodies.single()).jsonObject
        assertEquals("allow", sent.getValue("behavior").jsonPrimitive.content)
        assertEquals("true", sent.getValue("always").jsonPrimitive.content)
        assertEquals("r1", sent.getValue("requestId").jsonPrimitive.content)
    }

    @Test
    fun aFailedAllowForTheSessionOnTheOldComputerRaisesNoErrorOnTheNewOne() = runTest {
        val gate = Gate(status = 500, body = """{"error":"old computer failed"}""")
        val session = session(gate)

        val result = async { session.allowForSession(Chat.BotChat(scout), sessionAllowCard, advancedMode = true) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()
        result.await()

        assertNull(session.actionError, "an error of the old computer must not show on the new one")
    }

    @Test
    fun aRefusedAllowForTheSessionOfTheOldComputerDoesNotRevokeTheNewOne() = runTest {
        val gate = Gate(status = 401, body = """{"error":"unauthorized"}""")
        val session = session(gate)

        val result = async { session.allowForSession(Chat.BotChat(scout), sessionAllowCard, advancedMode = true) }
        gate.awaitParked()
        switchToPro(session)
        gate.release()
        result.await()

        assertEquals(pro, session.connection.value)
        assertTrue(session.status.value !is Session.Status.Unauthorized, "a 401 of the old computer must not revoke the new one")
    }

    @Test
    fun aMessageConfirmedForTheOldComputerNeverReachesTheNewOne() = runTest {
        val gate = Gate(status = 202, body = """{"ok":true,"threadId":"thread-1","message":{"id":"m1"}}""")
        gate.release()
        val session = session(gate)
        val confirmed = session.runtimeBinding()!!
        switchToPro(session)

        assertNull(session.sendForReceipt("hello", emptyList(), Chat.BotChat(scout), expected = confirmed))
        session.interrupt(scout, expected = confirmed)

        assertEquals(0, gate.requests.get())
        assertNull(session.actionError)
        val now = session.runtimeBinding()!!
        assertEquals(
            SendReceipt.Sent("thread-1", steered = false, messageId = "m1"),
            session.sendForReceipt("hello", emptyList(), Chat.BotChat(scout), expected = now),
        )
    }

    private suspend fun TestScope.switchToPro(session: Session) {
        session.switchComputer(pro.id)
        runCurrent()
        assertEquals(pro, session.connection.value)
    }

    private suspend fun TestScope.session(
        gate: Gate,
        fleet: Fleet = Fleet(emptyList(), emptyList()),
        live: Boolean = false,
        active: Connection = air,
        other: Connection = pro,
    ): Session {
        val session = Session(
            scope = backgroundScope,
            connectionStore = RegistryStore(ConnectionRegistry(listOf(active, other), active.id)),
            tokenStore = Tokens(mapOf(air.id to "air-token", pro.id to "pro-token")),
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            clientFactory = { connection, token -> CompanionClient(connection, token, gate.http) },
            eventsFn = { _, _, _ ->
                flow {
                    if (live) emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
            hydrateFn = { _, _ -> fleet },
            instancesFn = { emptyList() },
            metadataFn = { throw APIError.Status(404) },
            liveCallFn = { null },
        )
        session.awaitRestored()
        return session
    }

    /** Holds the first request until released, then answers with one fixed reply. */
    private class Gate(private val status: Int, private val body: String) {
        private val started = CountDownLatch(1)
        private val released = CountDownLatch(1)
        val requests = AtomicInteger()
        val bodies = CopyOnWriteArrayList<String>()

        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            if (chain.request().url.encodedPath in DesktopWireIds.ENVIRONMENT_PATHS) {
                return@addInterceptor Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"environmentId":"server","label":"Server"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            requests.incrementAndGet()
            chain.request().body?.let { body -> bodies.add(Buffer().also { sink -> body.writeTo(sink) }.readUtf8()) }
            started.countDown()
            check(released.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS)) { "request was never released" }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("Fixture")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()

        suspend fun awaitParked() {
            assertTrue(withContext(Dispatchers.IO) { started.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS) }, "request never started")
        }

        fun release() = released.countDown()
    }

    private class RegistryStore(initial: ConnectionRegistry) : ConnectionStore {
        var registry = initial
        override suspend fun load(): Connection? = registry.activeConnection
        override suspend fun save(connection: Connection) {
            registry = registry.upsert(connection)
        }
        override suspend fun clear() {
            registry = ConnectionRegistry()
        }
        override suspend fun loadRegistry() = ConnectionRegistryRestore(registry, migratedLegacyConnection = false)
        override suspend fun saveRegistry(registry: ConnectionRegistry) {
            this.registry = registry.normalized()
        }
    }

    private class Tokens(initial: Map<String, String>) : TokenStore {
        val tokens = initial.toMutableMap()
        override suspend fun save(connectionId: String, token: String) {
            tokens[connectionId] = token
        }
        override suspend fun read(connectionId: String): TokenStore.ReadResult =
            tokens[connectionId]?.let(TokenStore.ReadResult::Found) ?: TokenStore.ReadResult.Missing
        override suspend fun remove(connectionId: String) {
            tokens.remove(connectionId)
        }
    }
}
