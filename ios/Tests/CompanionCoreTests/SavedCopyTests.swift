import Foundation
import XCTest
@testable import CompanionCore

/// The saved copy of the last chats: who may see it, when it goes, and what it holds. The Kotlin twin is
/// `SavedCopyTest`; `SavedCopySessionTests` runs the same rules through the app's `Session`.
final class SavedCopyTests: XCTestCase {
    private let directory = FileManager.default.temporaryDirectory
        .appendingPathComponent("saved-chats-\(UUID().uuidString)", isDirectory: true)
    private let air = Connection(id: "air", name: "MacBook Air", host: "air.local", port: 8810)
    private let pro = Connection(id: "pro", name: "MacBook Pro", host: "pro.local", port: 8810)

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    // MARK: - Isolation between computers and workspaces

    func testEachComputerOpensOnlyItsOwnCopy() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-air", "Scout"), epoch: store.epoch(of: air.id))
        XCTAssertNil(store.load(for: pro))
        store.save(try copy(pro, "env-pro", "Ranger"), epoch: store.epoch(of: pro.id))
        XCTAssertEqual(names(store.load(for: air)), ["Scout"])
        XCTAssertEqual(names(store.load(for: pro)), ["Ranger"])
        XCTAssertEqual(names(SavedCopyStore(directory: directory).load(for: air)), ["Scout"], "the next start finds it")
    }

    func testAWorkspaceChangeOnOneComputerOpensOnlyTheCopyOfTheNewWorkspace() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-2", "Second"), epoch: store.epoch(of: air.id))
        store.save(try copy(air, "env-1", "First"), epoch: store.epoch(of: air.id))
        XCTAssertEqual(names(store.load(for: air)), ["First"])

        store.showWorkspace("env-2", for: air.id)
        XCTAssertEqual(names(store.load(for: air)), ["Second"])
        store.showWorkspace(nil, for: air.id)
        XCTAssertNil(store.load(for: air), "a workspace the phone does not know shows nothing")
        store.showWorkspace("env-1", for: air.id)
        XCTAssertEqual(names(store.load(for: air)), ["First"])
    }

    func testASaveOfTheOldWorkspaceThatEndsAfterTheChangeSavesNothing() throws {
        let store = SavedCopyStore(directory: directory)
        let before = store.epoch(of: air.id)
        store.showWorkspace("env-2", for: air.id)
        XCTAssertFalse(store.save(try copy(air, "env-1", "First"), epoch: before))
        XCTAssertNil(store.load(for: air))
        XCTAssertEqual(copyFiles(), [])
    }

    func testAPairingPinnedToAnEnvironmentOrToOtherRightsDoesNotOpenTheCopy() throws {
        var pinned = air
        pinned.serverEnvironmentId = "env-1"
        pinned.serverScopes = ["chat", "admin"]
        let store = SavedCopyStore(directory: directory)
        XCTAssertTrue(store.save(try copy(pinned, "env-1", "First"), epoch: store.epoch(of: air.id)))

        var reordered = pinned
        reordered.serverScopes = ["admin", "chat"]
        XCTAssertNotNil(store.load(for: reordered), "the order of rights is no difference")
        var fewer = pinned
        fewer.serverScopes = ["chat"]
        XCTAssertNil(store.load(for: fewer))
        var elsewhere = pinned
        elsewhere.serverEnvironmentId = "env-2"
        XCTAssertNil(store.load(for: elsewhere))
        XCTAssertNil(SavedCopyOwner(connection: pinned, servedFor: ServedFor(environmentId: "env-2")))
    }

    func testTheCopyOfAnotherPersonInTheSameWorkspaceIsReplaced() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-1", "First", person: "person-1"), epoch: store.epoch(of: air.id))
        store.save(try copy(air, "env-1", "Second", person: "person-2"), epoch: store.epoch(of: air.id))
        XCTAssertEqual(store.load(for: air)?.owner.person, "session:person-2")
        XCTAssertEqual(copyFiles().count, 1)
    }

    // MARK: - Cleanup

    func testRemovingAComputerDeletesOnlyItsCopies() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-1", "First"), epoch: store.epoch(of: air.id))
        store.save(try copy(air, "env-2", "Second"), epoch: store.epoch(of: air.id))
        store.save(try copy(pro, "env-pro", "Ranger"), epoch: store.epoch(of: pro.id))
        store.remove(air.id)
        XCTAssertNil(store.load(for: air))
        XCTAssertNotNil(store.load(for: pro))
        XCTAssertEqual(copyFiles().count, 1)
    }

    func testASavePreparedBeforeTheDeleteSavesNothing() throws {
        let store = SavedCopyStore(directory: directory)
        let before = store.epoch(of: air.id)
        store.remove(air.id)
        XCTAssertFalse(store.save(try copy(air, "env-1", "Scout"), epoch: before))
        XCTAssertNil(store.load(for: air))
        XCTAssertEqual(copyFiles(), [])
    }

    func testADeleteInTheMiddleOfAWriteLeavesNothing() throws {
        var deleteNow: () -> Void = {}
        var deletes = 0
        let store = SavedCopyStore(directory: directory, beforeCommit: {
            deletes += 1
            deleteNow()
        })
        deleteNow = { [unowned store] in store.remove("air") }
        XCTAssertFalse(store.save(try copy(air, "env-1", "Scout"), epoch: store.epoch(of: air.id)))
        XCTAssertEqual(deletes, 1)
        XCTAssertNil(store.load(for: air))
        XCTAssertEqual(copyFiles(), [])
    }

    func testTheNextStartDeletesTheCopiesOfComputersThatAreGoneAndFilesNobodyNames() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-air", "Scout"), epoch: store.epoch(of: air.id))
        store.save(try copy(pro, "env-pro", "Ranger"), epoch: store.epoch(of: pro.id))
        try Data("left".utf8).write(to: directory.appendingPathComponent("copy-left.json"))

        let next = SavedCopyStore(directory: directory)
        next.retain([air.id])
        XCTAssertNotNil(next.load(for: air))
        XCTAssertNil(next.load(for: pro))
        XCTAssertEqual(copyFiles().count, 1)
    }

    func testTheFolderIsLeftOutOfBackups() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-air", "Scout"), epoch: store.epoch(of: air.id))
        let values = try URL(fileURLWithPath: directory.path).resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)
    }

    // MARK: - Damage and limits

    func testADamagedCopyIsIgnoredAndDeleted() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-air", "Scout"), epoch: store.epoch(of: air.id))
        try overwriteCopy(with: Data(#"{"format":1,"owner":"#.utf8))
        XCTAssertNil(store.load(for: air))
        XCTAssertEqual(copyFiles(), [])

        XCTAssertTrue(store.save(try copy(air, "env-air", "Scout"), epoch: store.epoch(of: air.id)), "the next save works")
        XCTAssertNotNil(store.load(for: air))
    }

    func testACopyWhoseOwnerOrFormatIsNotTheOneAskedForIsIgnored() throws {
        let store = SavedCopyStore(directory: directory)
        let good = try copy(air, "env-air", "Scout")
        store.save(good, epoch: store.epoch(of: air.id))
        var foreign = good
        foreign.owner.connectionId = pro.id
        try overwriteCopy(with: foreign.encoded())
        XCTAssertNil(store.load(for: air))

        store.save(good, epoch: store.epoch(of: air.id))
        var later = good
        later.format = 2
        try overwriteCopy(with: later.encoded())
        XCTAssertNil(store.load(for: air))
    }

    func testADamagedIndexOpensNothing() throws {
        let store = SavedCopyStore(directory: directory)
        store.save(try copy(air, "env-air", "Scout"), epoch: store.epoch(of: air.id))
        try Data("not json".utf8).write(to: directory.appendingPathComponent("index.json"))
        let next = SavedCopyStore(directory: directory)
        XCTAssertNil(next.load(for: air))
        next.retain([air.id])
        XCTAssertEqual(copyFiles(), [])
    }

    func testOnlyFiveCopiesStayAndTheLeastRecentlyOpenedGoesFirst() throws {
        let store = SavedCopyStore(directory: directory)
        let computers = (1...6).map { Connection(id: "computer-\($0)", name: "Mac", host: "mac.local", port: 8810) }
        for (index, computer) in computers.prefix(5).enumerated() {
            let saved = try copy(computer, "env", "Bot", savedAt: Int64(index + 1))
            XCTAssertTrue(store.save(saved, epoch: store.epoch(of: computer.id)))
        }
        XCTAssertNotNil(store.load(for: computers[0]), "opening it makes it the newest")
        store.save(try copy(computers[5], "env", "Bot", savedAt: 6), epoch: store.epoch(of: computers[5].id))

        XCTAssertEqual(copyFiles().count, 5)
        XCTAssertNil(store.load(for: computers[1]))
        XCTAssertNotNil(store.load(for: computers[0]))
        XCTAssertNotNil(store.load(for: computers[5]))
    }

    // MARK: - Content

    func testACopyHoldsTheLastFiftyTextMessagesOnly() throws {
        var messages = (1...60).map { message("m\($0)", "line \($0)") }
        messages.append(message("blank", " "))
        messages.append(message("activity", "ran a tool", kind: .activity))
        let state = try answered("air", "Scout", messages)
        let made = SavedCopy(state: state, owner: try owner(air, "env"), savedAt: 1)
        XCTAssertEqual(made.chat?.messages.map(\.text), (11...60).map { "line \($0)" })
        XCTAssertEqual(SavedCopy.decode(try made.encoded()), made)
    }

    func testCredentialsInlineDataAndPictureAddressesNeverReachTheCopy() {
        let key = "sk-" + String(repeating: "a1B2", count: 8)
        XCTAssertFalse(SavedCopy.text("use \(key) now").contains(key))
        XCTAssertFalse(SavedCopy.text("password=hunter2hunter2").contains("hunter2hunter2"))
        XCTAssertEqual(SavedCopy.text("see ![chart](https://example.com/a.png?sig=1) here"), "see chart here")
        XCTAssertFalse(SavedCopy.text("x data:image/png;base64,AAAABBBB y").contains("AAAA"))
        let long = String(repeating: "a ", count: SavedCopy.maxText)
        XCTAssertEqual(SavedCopy.text(long).utf16.count, SavedCopy.maxText)
        XCTAssertEqual(SavedCopy.text("Meet at 10, bring the key."), "Meet at 10, bring the key.")
    }

    func testARemovedMessageOrChatCountsAsLost() throws {
        let full = try answered("air", "Scout", [message("m", "plan")])
        let made = SavedCopy(state: full, owner: try owner(air, "env"), savedAt: 1)
        XCTAssertFalse(made.hasLost(in: full))
        XCTAssertTrue(made.hasLost(in: try answered("air", "Scout", [])))
        var empty = CompanionState()
        empty.hydrate(Fleet(bots: [], groups: []))
        XCTAssertTrue(made.hasLost(in: empty))
    }

    func testServedForIsReadOnlyWhenBothPartsAreValid() throws {
        func read(_ servedFor: String) throws -> ServedFor? {
            let json = #"{"bots":[],"groups":[]"# + servedFor + "}"
            return try JSONDecoder().decode(Fleet.self, from: Data(json.utf8)).servedFor
        }
        let ownerReply = try read(#","servedFor":{"environmentId":"env","sessionId":null}"#)
        XCTAssertEqual(ownerReply, ServedFor(environmentId: "env"))
        let personReply = try read(#","servedFor":{"environmentId":"env","sessionId":"s1"}"#)
        XCTAssertEqual(personReply, ServedFor(environmentId: "env", sessionId: "s1"))
        XCTAssertNil(try read(""))
        XCTAssertNil(try read(#","servedFor":{"environmentId":"env"}"#))
        XCTAssertNil(try read(#","servedFor":{"environmentId":"","sessionId":null}"#))
        XCTAssertNil(try read(#","servedFor":{"environmentId":"env","sessionId":7}"#))
    }

    // MARK: - Keeper

    func testTheKeeperSavesTheFirstAnswerAndReplacesACopyThatLostAMessage() async throws {
        let store = SavedCopyStore(directory: directory)
        let keeper = SavedCopyKeeper(store: store)
        await keeper.check(try moment(answered("air", "Scout", [message("m", "plan")]), store, order: 1))
        XCTAssertEqual(store.load(for: air)?.chat?.messages.map(\.text), ["plan"])

        await keeper.check(try moment(answered("air", "Scout", [message("m", "plan"), message("n", "more")]), store, order: 2))
        XCTAssertEqual(store.load(for: air)?.chat?.messages.map(\.text), ["plan"], "a new message waits for the interval")

        await keeper.check(try moment(answered("air", "Scout", [message("n", "more")]), store, order: 3))
        XCTAssertEqual(store.load(for: air)?.chat?.messages.map(\.text), ["more"])
    }

    func testAnOpenChatThatStillLoadsKeepsTheChatSavedBefore() async throws {
        let store = SavedCopyStore(directory: directory)
        let keeper = SavedCopyKeeper(store: store)
        await keeper.save(try moment(answered("air", "Scout", [message("m", "plan")]), store, order: 1))
        await keeper.save(try moment(answered("air", "Scout 2", nil), store, order: 2))
        let kept = store.load(for: air)
        XCTAssertEqual(names(kept), ["Scout 2"])
        XCTAssertEqual(kept?.chat?.messages.map(\.text), ["plan"])
    }

    func testTheKeeperSavesNothingAfterTheDeleteAndNothingOutOfOrder() async throws {
        let store = SavedCopyStore(directory: directory)
        let keeper = SavedCopyKeeper(store: store)
        let late = try moment(answered("air", "Late", [message("m", "late")]), store, order: 1)
        await keeper.save(try moment(answered("air", "Scout", [message("m", "plan")]), store, order: 2))
        await keeper.save(late)
        XCTAssertEqual(names(store.load(for: air)), ["Scout"])

        let prepared = try moment(answered("air", "Scout", [message("m", "changed")]), store, order: 3)
        store.remove(air.id)
        await keeper.save(prepared)
        XCTAssertNil(store.load(for: air))
        XCTAssertEqual(copyFiles(), [])
    }

    func testNoMomentExistsBeforeTheComputerAnswersOrWithoutItsOwner() throws {
        XCTAssertNil(SavedCopyMoment(state: CompanionState(), connection: air, epoch: 0, order: 1))
        var state = CompanionState()
        state.hydrate(Fleet(bots: [], groups: []))
        XCTAssertNil(SavedCopyMoment(state: state, connection: air, epoch: 0, order: 1))
    }

    // MARK: - Fixtures

    private func copyFiles() -> [String] {
        let files = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        return files.filter { $0 != "index.json" }
    }

    private func overwriteCopy(with data: Data) throws {
        let file = try XCTUnwrap(copyFiles().first)
        try data.write(to: directory.appendingPathComponent(file))
    }

    private func names(_ copy: SavedCopy?) -> [String]? {
        copy?.sections.flatMap { $0.rows.map(\.name) }
    }

    private func owner(_ connection: Connection, _ environment: String, person: String? = nil) throws -> SavedCopyOwner {
        let servedFor = ServedFor(environmentId: environment, sessionId: person)
        return try XCTUnwrap(SavedCopyOwner(connection: connection, servedFor: servedFor))
    }

    private func copy(
        _ connection: Connection, _ environment: String, _ name: String, person: String? = nil, savedAt: Int64 = 1
    ) throws -> SavedCopy {
        var made = SavedCopy(
            state: CompanionState(), owner: try owner(connection, environment, person: person), savedAt: savedAt
        )
        made.sections = [SavedSection(name: nil, rows: [SavedRow(id: "bot", name: name)])]
        return made
    }

    private func moment(_ state: CompanionState, _ store: SavedCopyStore, order: Int) throws -> SavedCopyMoment {
        try XCTUnwrap(SavedCopyMoment(state: state, connection: air, epoch: store.epoch(of: air.id), order: order))
    }

    private func message(_ id: String, _ text: String, kind: Message.Kind = .text) -> Message {
        var message = Message(id: id, role: .bot, kind: kind, at: 1)
        message.text = text
        return message
    }

    /// What the phone shows after a computer answered with one bot whose chat is open. Nil messages: not loaded yet.
    private func answered(_ id: String, _ name: String, _ messages: [Message]?) throws -> CompanionState {
        let json = """
        {"id":"\(id)","threadId":"thread-\(id)","name":"\(name)","title":"","description":"",
         "notifications":true,"color":"green","unread":false,"createdAt":1,
         "modelSelection":{"instanceId":"codex","model":"gpt-5"}}
        """
        var bot = try JSONDecoder().decode(Bot.self, from: Data(json.utf8))
        bot.messages = messages
        var state = CompanionState()
        state.hydrate(Fleet(bots: [bot], groups: [], servedFor: ServedFor(environmentId: "env-\(id)")))
        state.openThreadId = "thread-\(id)"
        return state
    }
}
