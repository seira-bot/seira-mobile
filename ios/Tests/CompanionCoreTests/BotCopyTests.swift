import Foundation
import XCTest
@testable import CompanionCore

final class BotCopyTests: XCTestCase {
    private func bot(_ extra: String) throws -> Bot {
        let json = ##"{"id":"b1","threadId":"t1","name":"Scout","title":"","description":"","notifications":true,"color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}"## + extra + "}"
        return try JSONDecoder().decode(Bot.self, from: Data(json.utf8))
    }

    func testARestrictedBotMakesARestrictedCopy() throws {
        let source = try bot(#","visibility":{"people":["a"]},"toolScope":["read"],"helperModel":false"#)
        let request = BotCopy.createRequest(source)
        XCTAssertEqual(request["visibility"], .object(["people": .array([.string("a")])]))
        XCTAssertEqual(request["settings"], .object(["toolScope": .array([.string("read")]), "helperModel": .bool(false)]))
        XCTAssertEqual(BotCopy.profile(source)["name"], .string("Scout copy"))
    }

    func testAnOpenBotMakesAPlainCopy() throws {
        XCTAssertTrue(BotCopy.createRequest(try bot(#","visibility":"everyone","helperModel":true"#)).isEmpty)
    }
}

final class BotArchiveTests: XCTestCase {
    func testTheBuiltInBotIsMarked() throws {
        let json = ##"{"id":"seira","threadId":"t0","name":"Seira","title":"","description":"","notifications":true,"color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},"defaultBot":{},"hidden":true}"##
        let bot = try JSONDecoder().decode(Bot.self, from: Data(json.utf8))
        XCTAssertEqual(bot.defaultBot, .object([:]))
        XCTAssertEqual(bot.hidden, true)
    }
}
