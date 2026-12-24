// The composer's @mention picker, against the desktop's rules
// (`src/components/Composer.tsx`, `src/lib/mentions.ts`): the same words
// open it, the same names fill it, and a pick writes the same text the
// harness routes on.
import XCTest
@testable import CompanionCore

final class MentionTests: XCTestCase {
    private let pool = [
        MentionChoice(id: MentionChoice.everyoneID, name: "everyone", color: nil),
        MentionChoice(id: "a", name: "Atlas", color: "blue"),
        MentionChoice(id: "s", name: "Six", color: "green"),
        MentionChoice(id: "n", name: "New Bot", color: "pink"),
    ]

    func testAnAtThatStartsAWordOpensAQuery() {
        XCTAssertEqual(ComposerMention.query(in: "@"), "")
        XCTAssertEqual(ComposerMention.query(in: "hey @at"), "at")
        XCTAssertEqual(ComposerMention.query(in: "line one\n@Six"), "Six")
        XCTAssertEqual(ComposerMention.query(in: "@New Bot"), "New Bot")
    }

    func testAnAtInsideAWordOrAFinishedTagDoesNot() {
        XCTAssertNil(ComposerMention.query(in: "hello"))
        XCTAssertNil(ComposerMention.query(in: "mail me at ada@example"), "user@host is not a tag")
        XCTAssertNil(ComposerMention.query(in: "@Atlas look at this\nand that"))
        XCTAssertNil(ComposerMention.query(in: "@" + String(repeating: "x", count: 25)))
    }

    func testChoicesFilterCaseInsensitivelyAndCloseOnACompletedTag() {
        XCTAssertEqual(ComposerMention.choices(from: pool, query: ""), pool)
        XCTAssertEqual(ComposerMention.choices(from: pool, query: "si").map(\.name), ["Six"])
        XCTAssertEqual(ComposerMention.choices(from: pool, query: "BOT").map(\.name), ["New Bot"])
        XCTAssertEqual(ComposerMention.choices(from: pool, query: "Six "), [])
        XCTAssertEqual(ComposerMention.choices(from: pool, query: "zzz"), [])
    }

    func testPickingReplacesTheQueryWithTheTagAndASpace() {
        let atlas = pool[1]
        XCTAssertEqual(ComposerMention.complete("ask @at", with: atlas), "ask @Atlas ")
        XCTAssertEqual(ComposerMention.complete("@", with: pool[3]), "@New Bot ")
        XCTAssertNil(ComposerMention.complete("no tag here", with: atlas))
        // The completed draft no longer offers the same bot again.
        let done = ComposerMention.complete("ask @at", with: atlas)!
        XCTAssertEqual(ComposerMention.choices(for: done, pool: pool), [])
    }

    func testARoomOffersEveryoneAndItsVisibleMembers() throws {
        let room = try JSONDecoder().decode(Room.self, from: Data("""
        {"id":"r","threadId":"rt","name":"Team","memberIds":["b2","b1","gone","b3"],
         "defaultResponder":{"kind":"mentions"},"bulletin":"","unread":false,"createdAt":1}
        """.utf8))
        let bots = [bot("b1", "Atlas"), bot("b2", "Six"), bot("b3", "Ghost", hidden: true), bot("b4", "Outsider")]
        XCTAssertEqual(
            ComposerMention.pool(for: .room(room), bots: bots).map(\.name),
            ["everyone", "Six", "Atlas"],
            "members in room order; hidden, missing and non-members left out"
        )

        var dm = room
        dm.dm = true
        XCTAssertEqual(ComposerMention.pool(for: .room(dm), bots: bots).map(\.name), ["Six", "Atlas"])
    }

    func testARoomOffersTheDepartmentsOfItsActiveBots() throws {
        let bots = [
            bot("b1", "Atlas", section: "Design"),
            bot("b2", "Six", section: " design "),
            bot("b3", "Ghost", hidden: true, section: "Design"),
            bot("b4", "Juniper", section: "Ops Team"),
            bot("b5", "Quill", section: "  "),
            bot("b6", "Hidden Only", hidden: true, section: "Archive"),
            bot("b7", "Outsider", section: "Sales"),
        ]
        let pool = ComposerMention.pool(for: .room(try room("b1", "b2", "b3", "b4", "b5", "b6")), bots: bots)
        XCTAssertEqual(pool.map(\.name), ["everyone", "Design", "Ops Team", "Atlas", "Six", "Juniper", "Quill"])
        XCTAssertEqual(pool.map(\.reach), [4, 2, 1, nil, nil, nil, nil])

        let matches = ComposerMention.choices(for: "ask @op", pool: pool)
        XCTAssertEqual(matches.map(\.name), ["Ops Team"])
        let done = try XCTUnwrap(ComposerMention.complete("ask @op", with: XCTUnwrap(matches.first)))
        XCTAssertEqual(done, "ask @Ops Team ")
        XCTAssertEqual(ComposerMention.choices(for: done, pool: pool), [])
    }

    func testADepartmentNamedLikeAReservedTagOrAMemberIsNotOffered() throws {
        let sections = ["Everyone", "ROOM", "all", "You", "devs", "atlas"]
        let bots = sections.enumerated().map { index, section in
            bot("b\(index)", index == 0 ? "Atlas" : "Bot \(index)", section: section)
        }
        let pool = ComposerMention.pool(for: .room(try room("b0", "b1", "b2", "b3", "b4", "b5")), bots: bots)
        XCTAssertEqual(pool.map(\.name), ["everyone", "Atlas", "Bot 1", "Bot 2", "Bot 3", "Bot 4", "Bot 5"])
    }

    func testAllAndRoomFindTheWholeRoom() throws {
        let pool = ComposerMention.pool(for: .room(try room("b1")), bots: [bot("b1", "Six")])
        for typed in ["all", "room", "every"] {
            let matches = ComposerMention.choices(for: "@" + typed, pool: pool)
            XCTAssertEqual(matches.count, 1)
            XCTAssertEqual(ComposerMention.complete("@" + typed, with: try XCTUnwrap(matches.first)), "@everyone ")
        }
        XCTAssertEqual(ComposerMention.choices(for: "@all ", pool: pool), [])
        XCTAssertEqual(ComposerMention.choices(for: "@room ", pool: pool), [])
    }

    func testAMemberNamedLikeARoomTagKeepsThatName() throws {
        let pool = ComposerMention.pool(for: .room(try room("b1", "b2")), bots: [bot("b1", "Everyone"), bot("b2", "All")])
        XCTAssertEqual(pool.map(\.name), ["room", "Everyone", "All"])
        XCTAssertEqual(ComposerMention.choices(for: "@all", pool: pool).map(\.id), ["b2"])
    }

    func testAOneToOneChatOffersNoDepartment() throws {
        let bots = [bot("b1", "Atlas", section: "Design"), bot("b2", "Six", section: "Design")]
        var dm = try room("b1", "b2")
        dm.dm = true
        XCTAssertEqual(ComposerMention.pool(for: .room(dm), bots: bots).map(\.name), ["Atlas", "Six"])
        XCTAssertEqual(ComposerMention.pool(for: .bot(bots[0]), bots: bots).map(\.name), ["Six"])
    }

    func testABotChatOffersEveryOtherVisibleBot() {
        let bots = [bot("b1", "Atlas"), bot("b2", "Six"), bot("b3", "Ghost", hidden: true)]
        XCTAssertEqual(ComposerMention.pool(for: .bot(bots[0]), bots: bots).map(\.name), ["Six"])
    }

    private func room(_ memberIds: String...) throws -> Room {
        let ids = memberIds.map { "\"\($0)\"" }.joined(separator: ",")
        return try JSONDecoder().decode(Room.self, from: Data("""
        {"id":"r","threadId":"rt","name":"Team","memberIds":[\(ids)],
         "defaultResponder":{"kind":"mentions"},"bulletin":"","unread":false,"createdAt":1}
        """.utf8))
    }

    private func bot(_ id: String, _ name: String, hidden: Bool = false, section: String? = nil) -> Bot {
        var bot = Bot(
            id: id, threadId: "t-\(id)", name: name, title: "",
            description: "", notifications: true, color: "green", unread: false,
            modelSelection: ModelSelection(instanceId: "engine", model: "default"), createdAt: 1
        )
        bot.hidden = hidden
        bot.section = section
        return bot
    }
}
