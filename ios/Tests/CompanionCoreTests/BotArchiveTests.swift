import XCTest
@testable import CompanionCore

final class BotArchiveTests: XCTestCase {
    func testTheBuiltInBotIsMarked() throws {
        let json = ##"{"id":"seira","threadId":"t0","name":"Seira","title":"","description":"","notifications":true,"color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},"defaultBot":{},"hidden":true}"##
        let bot = try JSONDecoder().decode(Bot.self, from: Data(json.utf8))
        XCTAssertEqual(bot.defaultBot, .object([:]))
        XCTAssertEqual(bot.hidden, true)
    }
}
