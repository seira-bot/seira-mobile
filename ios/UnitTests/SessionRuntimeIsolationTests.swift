import CompanionCore
import UIKit
import XCTest
@testable import SeiraCompanion

/// A session call that is still in flight when the paired computer changes must
/// not touch the new computer: no state commit, no error banner, no status
/// change, no success result. Each test parks one request, switches the
/// computer, releases the request and checks the new computer's view. Each
/// path also has a control test with no switch, so a pass cannot come from a
/// call that never works.
///
/// The Android model of this file is `SessionRuntimeIsolationTest`.
@MainActor
final class SessionRuntimeIsolationTests: XCTestCase {
    private let air = Connection(id: "air", name: "MacBook Air", host: "air.local", port: 8810)
    private let pro = Connection(id: "pro", name: "MacBook Pro", host: "pro.local", port: 8810)

    private let botJSON = #"""
    {"id":"bot-1","threadId":"thread-1","name":"Scout","title":"","description":"",
     "notifications":true,"color":"green","unread":false,"pinned":false,"createdAt":1,
     "modelSelection":{"instanceId":"codex","model":"gpt-5"}}
    """#

    private var scout: Bot {
        try! JSONDecoder().decode(Bot.self, from: Data(botJSON.utf8))
    }

    private var card: OptionCard {
        let json = #"""
        {"title":"Run a command","subtitle":"","options":["Allow","Deny"],
         "requestId":"request-1","tool":"Bash","allowSession":true}
        """#
        return try! JSONDecoder().decode(OptionCard.self, from: Data(json.utf8))
    }

    private var botReply: String { #"{"bot":\#(botJSON)}"# }
    private var sectionReply: String { #"{"section":"Ops","bots":[\#(botJSON)],"sections":["Ops"]}"# }
    private let oldComputerError = #"{"error":"old computer failed"}"#

    override func setUp() {
        super.setUp()
        GateProtocol.reset()
    }

    // MARK: - allowForSession

    func testAllowForSessionControlSendsTheGrantAndKeepsTheComputer() async {
        let run = await drive(status: 200, body: "{}", switching: false) { session in
            await session.allowForSession(chat: .bot(self.scout), card: self.card, advancedMode: true)
        }
        XCTAssertEqual(GateProtocol.paths, ["/api/threads/thread-1/respond"])
        XCTAssertEqual(run.session.connection?.id, "air")
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.status, .live)
    }

    func testAllowForSessionControlShowsAnErrorOfTheSameComputer() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.allowForSession(chat: .bot(self.scout), card: self.card, advancedMode: true)
        }
        XCTAssertNotNil(run.session.actionError)
    }

    func testAllowForSessionControlMarksTheSameComputerUnauthorizedOn401() async {
        let run = await drive(status: 401, body: oldComputerError, switching: false) { session in
            await session.allowForSession(chat: .bot(self.scout), card: self.card, advancedMode: true)
        }
        XCTAssertEqual(run.session.status, .unauthorized)
    }

    func testAllowForSessionErrorOfTheOldComputerShowsNothingOnTheNewOne() async {
        let run = await drive(status: 500, body: oldComputerError, switching: true) { session in
            await session.allowForSession(chat: .bot(self.scout), card: self.card, advancedMode: true)
        }
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.connection?.id, "pro")
        XCTAssertEqual(run.session.status, .live)
    }

    func testAllowForSession401OfTheOldComputerDoesNotSignTheNewOneOut() async {
        let run = await drive(status: 401, body: oldComputerError, switching: true) { session in
            await session.allowForSession(chat: .bot(self.scout), card: self.card, advancedMode: true)
        }
        XCTAssertEqual(run.session.status, .live, "a 401 of the old computer must not change the new computer's status")
        XCTAssertNil(run.session.actionError)
    }

    // MARK: - compact

    func testCompactControlSucceeds() async {
        let run = await drive(status: 200, body: "{}", switching: false) { session in
            await session.compact(bot: self.scout)
        }
        XCTAssertTrue(run.result)
        XCTAssertNil(run.session.actionError)
    }

    func testCompactControlShowsAnErrorOfTheSameComputer() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.compact(bot: self.scout)
        }
        XCTAssertFalse(run.result)
        XCTAssertNotNil(run.session.actionError)
    }

    func testCompactAnsweredByTheOldComputerIsNotASuccessOnTheNewOne() async {
        let run = await drive(status: 200, body: "{}", switching: true) { session in
            await session.compact(bot: self.scout)
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.actionError)
    }

    func testCompactErrorOfTheOldComputerShowsNothingOnTheNewOne() async {
        let run = await drive(status: 500, body: oldComputerError, switching: true) { session in
            await session.compact(bot: self.scout)
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.status, .live)
    }

    // MARK: - assignSection

    func testAssignSectionControlFoldsTheBotIn() async {
        let run = await drive(status: 200, body: sectionReply, switching: false) { session in
            await session.assignSection(name: "Ops", botIds: ["bot-1"])
        }
        XCTAssertEqual(run.result?.map(\.id), ["bot-1"])
        XCTAssertNotNil(run.session.state.bot("bot-1"))
    }

    func testAssignSectionAnsweredByTheOldComputerAddsNothingToTheNewOne() async {
        let run = await drive(status: 200, body: sectionReply, switching: true) { session in
            await session.assignSection(name: "Ops", botIds: ["bot-1"])
        }
        XCTAssertNil(run.result)
        XCTAssertNil(run.session.state.bot("bot-1"), "the old computer's bot must not appear on the new one")
        XCTAssertNil(run.session.actionError)
    }

    func testAssignSectionControlShowsAnErrorOfTheSameComputer() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.assignSection(name: "Ops", botIds: ["bot-1"])
        }
        XCTAssertNil(run.result)
        XCTAssertNotNil(run.session.actionError)
    }

    func testAssignSectionErrorOfTheOldComputerShowsNothingOnTheNewOne() async {
        let run = await drive(status: 403, body: oldComputerError, switching: true) { session in
            await session.assignSection(name: "Ops", botIds: ["bot-1"])
        }
        XCTAssertNil(run.result)
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.status, .live)
    }

    // MARK: - setBotFlags

    func testSetBotFlagsControlFoldsTheBotIn() async {
        let run = await drive(status: 200, body: botReply, switching: false) { session in
            await session.setBotFlags(botId: "bot-1", pinned: true)
        }
        XCTAssertTrue(run.result)
        XCTAssertNotNil(run.session.state.bot("bot-1"))
    }

    func testSetBotFlagsAnsweredByTheOldComputerAddsNothingToTheNewOne() async {
        let run = await drive(status: 200, body: botReply, switching: true) { session in
            await session.setBotFlags(botId: "bot-1", pinned: true)
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.state.bot("bot-1"))
        XCTAssertNil(run.session.actionError)
    }

    func testSetBotFlagsFailureOfTheOldComputerChangesNothingOnTheNewOne() async {
        let run = await drive(status: 401, body: oldComputerError, switching: true) { session in
            await session.setBotFlags(botId: "bot-1", unread: true)
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.status, .live)
    }

    func testSetBotFlagsControlFailsWithoutFoldingAnything() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.setBotFlags(botId: "bot-1", pinned: true)
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.state.bot("bot-1"))
    }

    // MARK: - setSidebarHidden

    func testHidingTheDefaultBotFoldsTheAnswerIn() async {
        let reply = botReply.replacingOccurrences(of: "\"id\":\"bot-1\"", with: "\"id\":\"bot-1\",\"defaultBot\":{},\"sidebarHidden\":true")
        let run = await drive(status: 200, body: reply, switching: false) { session in
            await session.setSidebarHidden(botId: "bot-1", hidden: true)
        }
        XCTAssertTrue(run.result)
        XCTAssertEqual(run.session.state.bot("bot-1")?.sidebarHidden, true)
    }

    func testHidingFailsWhenTheComputerLeavesTheFieldAsItWas() async {
        let run = await drive(status: 200, body: botReply, switching: false) { session in
            await session.setSidebarHidden(botId: "bot-1", hidden: true)
        }
        XCTAssertFalse(run.result)
        XCTAssertNotNil(run.session.state.bot("bot-1"))
    }

    // MARK: - moveToDepartment

    func testMoveToDepartmentControlFoldsTheBotIn() async {
        let run = await drive(status: 200, body: sectionReply, switching: false) { session in
            await session.moveToDepartment(botId: "bot-1", name: "Ops")
        }
        XCTAssertTrue(run.result)
        XCTAssertNotNil(run.session.state.bot("bot-1"))
    }

    func testMoveToDepartmentAnsweredByTheOldComputerAddsNothingToTheNewOne() async {
        let run = await drive(status: 200, body: sectionReply, switching: true) { session in
            await session.moveToDepartment(botId: "bot-1", name: "Ops")
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.state.bot("bot-1"))
        XCTAssertNil(run.session.actionError)
    }

    func testMoveToDepartmentErrorOfTheOldComputerShowsNothingOnTheNewOne() async {
        let run = await drive(status: 403, body: oldComputerError, switching: true) { session in
            await session.moveToDepartment(botId: "bot-1", name: "Ops")
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.status, .live)
    }

    func testMoveToDepartmentControlFailsWithoutFoldingAnything() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.moveToDepartment(botId: "bot-1", name: "Ops")
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.state.bot("bot-1"))
    }

    private var archiveHost: Connection {
        var host = air
        host.serverEnvironmentId = "fixture"
        host.serverScopes = ["admin"]
        return host
    }

    func testRestoreOnAHostWithoutArchiveSupportSendsNoPatch() async {
        let host = archiveHost
        let session = Session()
        session.adoptRuntimeForTesting(connection: host, client: client(for: host))
        GateProtocol.configure(status: 500, body: "{}", holdsRequests: false)

        let restored = await session.setArchived(
            botId: scout.id, archived: false, expected: session.currentRuntimeBinding()
        )

        XCTAssertEqual(restored, .failed)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testRestoreWithAStaleRuntimeSendsNoPatch() async {
        let session = Session()
        session.adoptRuntimeForTesting(connection: archiveHost, client: client(for: archiveHost), botArchiveRestore: true)
        let expected = session.currentRuntimeBinding()
        var nextHost = archiveHost
        nextHost.id = pro.id
        session.adoptRuntimeForTesting(connection: nextHost, client: client(for: nextHost), botArchiveRestore: true)
        GateProtocol.configure(status: 500, body: "{}", holdsRequests: false)

        let restored = await session.setArchived(botId: scout.id, archived: false, expected: expected)

        XCTAssertEqual(restored, .failed)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testRestoreWithClientScopeSendsNoPatch() async {
        var clientOnly = archiveHost
        clientOnly.serverScopes = ["client"]
        let session = Session()
        session.adoptRuntimeForTesting(connection: clientOnly, client: client(for: clientOnly), botArchiveRestore: true)
        GateProtocol.configure(status: 500, body: "{}", holdsRequests: false)

        let restored = await session.setArchived(
            botId: scout.id, archived: false, expected: session.currentRuntimeBinding()
        )

        XCTAssertEqual(restored, .failed)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testArchiveOfTheLastActiveBotSendsNoPatch() async {
        var latest = CompanionState()
        var other = scout
        other.id = "bot-2"
        other.hidden = true
        latest.bots = [scout, other]
        let session = Session()
        session.adoptRuntimeForTesting(connection: archiveHost, client: client(for: archiveHost), state: latest, botArchiveRestore: true)
        GateProtocol.configure(status: 500, body: "{}", holdsRequests: false)

        let archived = await session.setArchived(
            botId: scout.id, archived: true, expected: session.currentRuntimeBinding()
        )

        XCTAssertEqual(archived, .failed)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testRestoreForbiddenKeepsTheBotArchived() async {
        var state = CompanionState()
        var archived = scout
        archived.hidden = true
        state.bots = [archived]
        let session = Session()
        session.adoptRuntimeForTesting(connection: archiveHost, client: client(for: archiveHost), state: state, botArchiveRestore: true)
        GateProtocol.configure(status: 403, body: oldComputerError, holdsRequests: false)

        let restored = await session.setArchived(
            botId: scout.id, archived: false, expected: session.currentRuntimeBinding()
        )

        XCTAssertEqual(restored, .forbidden)
        XCTAssertEqual(GateProtocol.paths, ["/api/bots/\(scout.id)"])
        XCTAssertEqual(session.state.bot(scout.id)?.hidden, true)
    }

    func testNewBotThreadOpensAnEmptyChatAboveItsList() async throws {
        var state = CompanionState()
        state.bots = [scout]
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air), state: state)
        let reply = botReply.replacingOccurrences(of: "thread-1", with: "new-thread")
        GateProtocol.configure(status: 200, body: reply, holdsRequests: false)
        let result = await session.selectOrCreateThread(nil, in: .bot(scout))
        let created = try XCTUnwrap(result)
        XCTAssertEqual(created.id, scout.id)
        XCTAssertEqual(created.threadId, "new-thread")
        XCTAssertTrue(session.state.visibleTranscript(forThread: created.threadId).isEmpty)
        XCTAssertEqual(ThreadListDestination.opening(created), [.list(created), .chat(created)])
        XCTAssertEqual(GateProtocol.paths, ["/api/bots/bot-1/tasks"])
    }

    func testNewRoomThreadUsesTheSharedSelectionAndRejectsBusyRooms() async throws {
        let json = #"""
        {"id":"group","threadId":"original","name":"Channel","memberIds":["bot-1"],
         "defaultResponder":{"kind":"all"},"bulletin":"","unread":false,"createdAt":1,"tasks":[]}
        """#
        let room = try JSONDecoder().decode(Room.self, from: Data(json.utf8))
        var state = CompanionState()
        state.rooms = [room]
        state.rooms[0].busyBotId = scout.id
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air), state: state)
        let reply = "{\"group\":" + json.replacingOccurrences(of: "original", with: "next") + "}"
        GateProtocol.configure(status: 200, body: reply, holdsRequests: false)
        let busy = await session.selectOrCreateThread(nil, in: .room(room))
        XCTAssertNil(busy)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
        state.rooms = [room]
        session.adoptRuntimeForTesting(connection: air, client: client(for: air), state: state)
        let result = await session.selectOrCreateThread(nil, in: .room(room))
        let created = try XCTUnwrap(result)
        XCTAssertEqual(created.id, room.id)
        XCTAssertEqual(created.threadId, "next")
        XCTAssertTrue(session.state.visibleTranscript(forThread: created.threadId).isEmpty)
        XCTAssertEqual(GateProtocol.paths, ["/api/groups/group/tasks"])
    }

    func testNotificationSelectsAKnownBotSiblingWithoutSwitchingTheHost() async throws {
        var state = CompanionState()
        var bot = scout
        let json = #"[{"threadId":"other","title":"Sibling","createdAt":2}]"#
        bot.tasks = try JSONDecoder().decode([BotTask].self, from: Data(json.utf8))
        state.bots = [bot]
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air), state: state)
        GateProtocol.configure(status: 404, body: "{}", holdsRequests: false)
        let target = try XCTUnwrap(NotificationTarget(botId: bot.id, threadId: "other"))
        await session.openNotification(target)
        let opened = try XCTUnwrap(session.notificationChat)
        XCTAssertEqual(opened.threadId, "other")
        XCTAssertEqual(ThreadListDestination.opening(opened), [.list(opened), .chat(opened)])
        XCTAssertEqual(session.state.bot(bot.id)?.threadId, "thread-1")
        XCTAssertNil(session.pendingChat)

        session.consumeNotificationChat()
        await session.openNotification(target, onTop: true)
        XCTAssertEqual(session.pendingChat?.threadId, "other")
        XCTAssertNil(session.notificationChat, "the page under the chat stays")
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testOpenChatCannotSubmitItsDraftAfterAComputerSwitch() async {
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air))
        let scope = ThreadDraftScope()
        let route = ThreadRoute(page: .chat(.bot(scout)), drafts: scope.drafts(for: session.currentRuntimeBinding()))
        route.drafts.composer(for: scout.threadId).text = "private draft"

        session.adoptRuntimeForTesting(connection: pro, client: client(for: pro))
        let current = session.currentRuntimeBinding()
        XCTAssertNil(route.drafts.beginSend(in: scout.threadId, quoting: false, current: current))
        XCTAssertTrue(scope.drafts(for: current).composer(for: scout.threadId).text.isEmpty)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testComputerSwitchDuringUploadStopsFurtherUploadsAndTheMessage() async {
        let reply = #"{"path":"files/a.txt","name":"a.txt","mime":"text/plain","bytes":1}"#
        let files = ["a.txt", "b.txt"].map { name in
            PendingMessageAttachment(id: UUID(), data: Data([1]), name: name, mime: "text/plain", kind: .file)
        }
        let run = await drive(status: 200, body: reply, switching: true) { session in
            await session.send(text: "private draft", attachments: files, to: .bot(self.scout))
        }
        XCTAssertFalse(run.result)
        XCTAssertEqual(GateProtocol.paths, ["/api/files"])
        XCTAssertNil(run.session.actionError)
    }

    func testACancelledUploadSendsNoMessageAndShowsNoError() async throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).mp4")
        try Data([1]).write(to: url)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        let video = try AttachmentPolicy.readFile(at: url, name: "clip.mp4", mime: "video/mp4")
        let reply = #"{"path":"files/clip.mp4","name":"clip.mp4","mime":"video/mp4","bytes":1}"#
        let upload = AttachmentUpload()
        let run = await drive(status: 200, body: reply, switching: false, whileParked: { _ in
            XCTAssertEqual(upload.current, video.id)
            XCTAssertTrue(UIApplication.shared.isIdleTimerDisabled)
            upload.cancel()
        }) { session in
            let sending = Task { @MainActor in
                await session.send(text: "look", attachments: [video], to: .bot(self.scout), upload: upload)
            }
            upload.onCancel { sending.cancel() }
            return await sending.value
        }
        XCTAssertFalse(run.result)
        XCTAssertTrue(upload.isCancelled)
        XCTAssertFalse(UIApplication.shared.isIdleTimerDisabled)
        XCTAssertEqual(GateProtocol.paths, ["/api/files"])
        XCTAssertNil(run.session.actionError)
    }

    func testAMessageThatIsOnItsWayCannotBeCancelled() {
        let upload = AttachmentUpload()
        let video = UUID()
        upload.onCancel { XCTFail("the message may have arrived") }
        upload.began(video)
        upload.moved(UUID(), to: 0.9)
        XCTAssertEqual(upload.fraction, 0)
        upload.moved(video, to: 0.5)
        upload.moved(video, to: 0.4)
        XCTAssertEqual(upload.fraction, 0.5)
        upload.finished()
        XCTAssertNil(upload.current)
        upload.cancel()
        XCTAssertFalse(upload.isCancelled)
    }

    // MARK: - Board

    func testTheBoardOfTheSameComputerIsShown() async {
        let run = await drive(status: 200, body: #"{"cards":[]}"#, switching: false) { session in
            await session.refreshBoard()
        }
        XCTAssertEqual(GateProtocol.paths, ["/api/board"])
        XCTAssertTrue(run.session.boardModel.state(for: run.session.accessBinding()).isEmpty)
    }

    func testTheBoardOfTheOldComputerIsNotShownOnTheNewOne() async {
        let run = await drive(status: 200, body: #"{"cards":[]}"#, switching: true) { session in
            await session.refreshBoard()
        }
        XCTAssertFalse(run.session.boardModel.state(for: run.session.accessBinding()).isOffered)
    }

    func testABoardThatDoesNotLoadShowsNoAlert() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.refreshBoard()
        }
        XCTAssertEqual(run.session.boardModel.state(for: run.session.accessBinding()).problem, .failed)
        XCTAssertNil(run.session.actionError)
    }

    func testAFailedRunOfTheOldComputerPutsNoDotOnTheNewOne() async {
        let body = #"""
        {"routines":[{"id":"routine-1","name":"Pulse","prompt":"","botId":"bot-1","runOn":"maus","enabled":true,
          "schedule":{"type":"daily","time":"09:00"},"durationMinutes":30,"createdAt":1,"updatedAt":1}],
         "runs":[{"id":"run-1","routineId":"routine-1","routineName":"Pulse","botId":"bot-1","runOn":"maus",
          "scheduledFor":1,"status":"failed","manual":false,"createdAt":1}]}
        """#
        for switching in [false, true] {
            GateProtocol.reset()
            let run = await drive(status: 200, body: body, switching: switching) { session in
                await session.refreshAutomations()
            }
            let unseen = run.session.automationProblems.unseen(for: run.session.accessBinding())
            XCTAssertEqual(unseen.map(\.id), switching ? [] : ["run-1"])
        }
    }

    func testTheMoveRouteIsNotAskedAboutBeforeTheBoardLoads() async {
        let run = await drive(status: 500, body: oldComputerError, switching: false) { session in
            await session.refreshBoard()
            await session.checkBoardMoves()
        }
        XCTAssertEqual(GateProtocol.paths, ["/api/board"])
        XCTAssertFalse(run.session.boardModel.moves(for: run.session.accessBinding()).isOffered)
    }

    // MARK: - Burst

    private let noBurstRoute = #"{"error":"no route: GET /api/bursts/bu-1"}"#

    func testABurstPressReportsTheComputersWordsWithoutAnAlert() async {
        let run = await drive(status: 409, body: #"{"error":"Already running"}"#, switching: false) { session in
            await session.burstAction("bu-1", action: .run)
        }
        XCTAssertEqual(run.result, .failed("Already running"))
        XCTAssertNil(run.session.actionError)
        XCTAssertTrue(run.session.drawsBurstCards)
    }

    func testABurstPressThatTheComputerTakesIsDone() async {
        let run = await drive(status: 200, body: "{}", switching: false) { session in
            await session.burstAction("bu-1", action: .cancel)
        }
        XCTAssertEqual(run.result, .done)
        XCTAssertEqual(GateProtocol.paths, ["/api/bursts/bu-1/cancel"])
    }

    func testAnUnpairedSessionFailsABurstPressWithoutAskingTheComputer() async {
        let session = Session()
        let outcome = await session.burstAction("bu-1", action: .run)
        XCTAssertEqual(outcome, .failed(String(localized: "This computer is offline.")))
        let view = await session.burstView("bu-1")
        XCTAssertNil(view)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testABurstThatCannotBeReadIsNil() async {
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air))
        let body = #"{"burstId":"bu-1","phase":"done","children":[{"seq":1,"title":"a","status":"done"}]}"#
        GateProtocol.configure(status: 200, body: body, holdsRequests: false)
        let view = await session.burstView("bu-1")
        XCTAssertEqual(view?.children.map(\.title), ["a"])
        GateProtocol.configure(status: 404, body: #"{"error":"That burst is gone."}"#, holdsRequests: false)
        let gone = await session.burstView("bu-1")
        XCTAssertNil(gone)
        let unsafe = await session.burstView("../x")
        XCTAssertNil(unsafe)
        XCTAssertTrue(session.drawsBurstCards)
        XCTAssertNil(session.actionError)
    }

    func testAComputerWithoutTheBurstRouteIsAskedOnceAndGetsPlainRows() async {
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air))
        GateProtocol.configure(status: 404, body: noBurstRoute, holdsRequests: false)
        await session.checkBurstRoute("bu-1")
        await session.checkBurstRoute("bu-2")
        XCTAssertFalse(session.drawsBurstCards)
        XCTAssertEqual(GateProtocol.paths, ["/api/bursts/bu-1"])

        session.adoptRuntimeForTesting(connection: pro, client: client(for: pro))
        XCTAssertTrue(session.drawsBurstCards)
    }

    func testAnOldComputerWithoutTheBurstRouteDoesNotHideTheCardsOfTheNewOne() async {
        let run = await drive(status: 404, body: noBurstRoute, switching: true) { session in
            await session.checkBurstRoute("bu-1")
        }
        XCTAssertTrue(run.session.drawsBurstCards)
    }

    func testABurst401OfTheOldComputerDoesNotSignTheNewOneOut() async {
        let run = await drive(status: 401, body: oldComputerError, switching: true) { session in
            await session.burstAction("bu-1", action: .run)
        }
        XCTAssertEqual(run.session.status, .live)
    }

    // MARK: - deleteSection

    private let serverAir = Connection(
        id: "server-air", name: "Server Air", host: "air.local", port: 8799,
        serverEnvironmentId: "env-air", serverScopes: ["admin"]
    )
    private let serverPro = Connection(
        id: "server-pro", name: "Server Pro", host: "pro.local", port: 8799,
        serverEnvironmentId: "env-pro", serverScopes: ["admin"]
    )
    private let sectionsLeft = #"{"sections":["Ops"]}"#

    func testDeleteSectionControlReplacesTheSections() async {
        let run = await drive(status: 200, body: sectionsLeft, from: serverAir, to: serverPro, switching: false) { session in
            await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        }
        XCTAssertTrue(run.result)
        XCTAssertEqual(GateProtocol.paths, ["/api/sidebar-sections"])
        XCTAssertEqual(run.session.state.declaredSections, ["Ops"])
    }

    func testDeleteSectionControlMarksTheSameAccessUnauthorizedOn401() async {
        let run = await drive(status: 401, body: oldComputerError, from: serverAir, to: serverPro, switching: false) { session in
            await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        }
        XCTAssertFalse(run.result)
        XCTAssertEqual(run.session.status, .unauthorized)
    }

    func testDeleteSectionLateSuccessDoesNotReplaceTheNewComputersSections() async {
        let run = await drive(status: 200, body: sectionsLeft, from: serverAir, to: serverPro, switching: true) { session in
            await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        }
        XCTAssertFalse(run.result)
        XCTAssertTrue(run.session.state.declaredSections.isEmpty, "the old computer's sections must not appear on the new one")
        XCTAssertNil(run.session.actionError)
    }

    func testDeleteSectionLateFailureShowsNothingOnTheNewComputer() async {
        let run = await drive(status: 500, body: oldComputerError, from: serverAir, to: serverPro, switching: true) { session in
            await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        }
        XCTAssertFalse(run.result)
        XCTAssertNil(run.session.actionError)
        XCTAssertEqual(run.session.status, .live)
    }

    func testDeleteSectionLate401DoesNotEndAccessThatRecoveredOnTheSamePairing() async {
        let run = await drive(
            status: 401, body: oldComputerError, from: serverAir, to: serverPro, switching: false,
            whileParked: { session in
                // Access ends and comes back on the same pairing ID and runtime generation.
                session.setStatusForTesting(.unauthorized)
                session.setStatusForTesting(.live)
            }
        ) { session in
            await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        }
        XCTAssertFalse(run.result)
        XCTAssertEqual(run.session.status, .live, "a 401 of the earlier access must not end the recovered access")
        XCTAssertNil(run.session.actionError)
    }

    func testDeleteSectionLateSuccessAfterAccessRecoveredDoesNotReplaceTheSections() async {
        let run = await drive(
            status: 200, body: sectionsLeft, from: serverAir, to: serverPro, switching: false,
            whileParked: { session in
                session.setStatusForTesting(.unauthorized)
                session.setStatusForTesting(.live)
            }
        ) { session in
            await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        }
        XCTAssertFalse(run.result)
        XCTAssertTrue(run.session.state.declaredSections.isEmpty)
    }

    func testDeleteSectionSendsNothingWhenLiveStatusEndedBeforeConfirmation() async {
        GateProtocol.configure(status: 200, body: sectionsLeft)
        let session = Session()
        session.adoptRuntimeForTesting(connection: serverAir, client: client(for: serverAir))
        let access = session.accessBinding()!
        session.setStatusForTesting(.connecting)
        let deleted = await session.deleteSection(name: "Research", expected: access)
        XCTAssertFalse(deleted)
        XCTAssertFalse(session.canDeleteDepartment)
        XCTAssertTrue(GateProtocol.paths.isEmpty, "no DELETE may leave the phone while the pairing is not live")
    }

    func testDeleteSectionSendsNothingWithoutAdminScope() async {
        GateProtocol.configure(status: 200, body: sectionsLeft)
        let client = Connection(
            id: "server-client", name: "Server Client", host: "air.local", port: 8799,
            serverEnvironmentId: "env-air", serverScopes: ["client"]
        )
        let session = Session()
        session.adoptRuntimeForTesting(connection: client, client: self.client(for: client))
        let deleted = await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        XCTAssertFalse(deleted)
        XCTAssertFalse(session.canDeleteDepartment)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testDeleteSectionSendsNothingToAComputerThatIsNotAServer() async {
        GateProtocol.configure(status: 200, body: sectionsLeft)
        let session = Session()
        session.adoptRuntimeForTesting(connection: air, client: client(for: air))
        let deleted = await session.deleteSection(name: "Research", expected: session.accessBinding()!)
        XCTAssertFalse(deleted)
        XCTAssertFalse(session.canDeleteDepartment)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    func testDeleteSectionSendsNothingAfterAComputerChangeBeforeConfirmation() async {
        GateProtocol.configure(status: 200, body: sectionsLeft)
        let session = Session()
        session.adoptRuntimeForTesting(connection: serverAir, client: client(for: serverAir))
        let access = session.accessBinding()!
        session.adoptRuntimeForTesting(connection: serverPro, client: client(for: serverPro))
        let deleted = await session.deleteSection(name: "Research", expected: access)
        XCTAssertFalse(deleted)
        XCTAssertTrue(GateProtocol.paths.isEmpty)
    }

    // MARK: - refreshConnectionMetadata

    private let pinnedKey = "BAGri8fcqCw4UdQa6qk3yjYW4ImqhpkAErKGAJXQSRf0WQ5TnBmlXrlXXIvctUxLvoiLkOK2mDt-MObHxaSiIq8"
    private let otherKey = "BIPBQ12_dWnF1DZLsTZO3Vg0NGjds5-jp9h3jhjr2To7bJelczS0LM82rfXV68PmSJhz2ePosj3fL974XckCpDU"

    private func endpointsReply(key: String) -> String {
        #"{"serverName":"Other","endpoints":[{"url":"http://10.0.0.9:8810","kind":"lan","priority":0}],"e2e":{"v":1,"k":"\#(key)"}}"#
    }

    func testAComputerWithAnotherTransportKeyIsRefusedAndChangesNothing() async {
        var pinned = air
        pinned.transportPublicKey = pinnedKey
        let api = client(for: pinned)
        let session = Session()
        session.adoptRuntimeForTesting(connection: pinned, client: api)
        GateProtocol.configure(status: 200, body: endpointsReply(key: otherKey), holdsRequests: false)

        session.refreshConnectionMetadata(using: api)
        let deadline = Date().addingTimeInterval(10)
        while session.status != .unauthorized, Date() < deadline {
            try? await Task.sleep(nanoseconds: 10_000_000)
        }

        XCTAssertEqual(GateProtocol.paths, ["/api/companion/endpoints"])
        XCTAssertEqual(session.status, .unauthorized)
        XCTAssertTrue(session.computerNotVerified)
        XCTAssertEqual(session.connection, pinned)

        session.setStatusForTesting(.live)
        XCTAssertFalse(session.computerNotVerified, "the reason ends when access comes back")
        session.setStatusForTesting(.unauthorized)
        XCTAssertFalse(session.computerNotVerified, "a removed device is not an unverified computer")
    }

    // MARK: - Harness

    /// Pairs a new `Session` with the air computer, parks the call's request,
    /// optionally switches to the pro computer, then releases the request.
    private func drive<T>(
        status: Int,
        body: String,
        from first: Connection? = nil,
        to second: Connection? = nil,
        switching: Bool,
        whileParked: (@MainActor (Session) -> Void)? = nil,
        _ call: @escaping @MainActor (Session) async -> T
    ) async -> (result: T, session: Session) {
        let first = first ?? air
        let second = second ?? pro
        GateProtocol.configure(status: status, body: body)
        let session = Session()
        session.adoptRuntimeForTesting(connection: first, client: client(for: first))
        let pending = Task { @MainActor in await call(session) }
        let parked = await GateProtocol.awaitParked()
        XCTAssertTrue(parked, "the call never sent its request")
        whileParked?(session)
        if switching {
            session.adoptRuntimeForTesting(connection: second, client: client(for: second))
        }
        GateProtocol.releaseAll()
        let result = await pending.value
        return (result, session)
    }

    private func client(for connection: Connection) -> CompanionClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [GateProtocol.self]
        return CompanionClient(
            connection: connection,
            token: "test-token-\(connection.id)",
            session: URLSession(configuration: configuration)
        )
    }
}

/// Holds each request until the test releases it, then answers with one fixed
/// reply. Only a test client uses it, through its own `URLSessionConfiguration`.
private final class GateProtocol: URLProtocol {
    private static let lock = NSLock()
    private static var parked: [GateProtocol] = []
    private static var holdsRequests = true
    private static var status = 200
    private static var body = Data()
    private static var seenPaths: [String] = []

    static var paths: [String] {
        lock.lock(); defer { lock.unlock() }
        return seenPaths
    }

    static func reset() {
        lock.lock(); defer { lock.unlock() }
        parked = []
        holdsRequests = true
        status = 200
        body = Data()
        seenPaths = []
    }

    static func configure(status newStatus: Int, body newBody: String, holdsRequests hold: Bool = true) {
        lock.lock(); defer { lock.unlock() }
        holdsRequests = hold
        status = newStatus
        body = Data(newBody.utf8)
    }

    /// True once a request is parked. Gives up after `timeout` seconds.
    static func awaitParked(timeout: TimeInterval = 10) async -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            lock.lock()
            let ready = !parked.isEmpty
            lock.unlock()
            if ready { return true }
            try? await Task.sleep(nanoseconds: 10_000_000)
        }
        return false
    }

    static func releaseAll() {
        lock.lock()
        let held = parked
        parked = []
        let code = status
        let payload = body
        lock.unlock()
        for item in held { item.answer(status: code, body: payload) }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.lock.lock()
        Self.seenPaths.append(request.url?.path ?? "")
        if Self.holdsRequests {
            Self.parked.append(self)
            Self.lock.unlock()
        } else {
            let status = Self.status
            let body = Self.body
            Self.lock.unlock()
            answer(status: status, body: body)
        }
    }

    override func stopLoading() {}

    private func answer(status: Int, body: Data) {
        guard let url = request.url,
              let response = HTTPURLResponse(
                  url: url, statusCode: status, httpVersion: "HTTP/1.1",
                  headerFields: ["Content-Type": "application/json"]
              )
        else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }
}
