import Foundation
import XCTest
@testable import CompanionCore

final class BotModelSettingsTests: XCTestCase {
    private func decodeBot(_ extra: String = "") throws -> Bot {
        let json = #"{"id":"a","threadId":"t","name":"Ada","title":"","description":"","notifications":true,"#
            + #""color":"green","unread":false,"createdAt":1,"modelSelection":{"instanceId":"codex","model":"m"}"#
            + extra + "}"
        return try JSONDecoder().decode(Bot.self, from: Data(json.utf8))
    }

    private func decodeConfig(_ body: String) throws -> ConfigStatus {
        try JSONDecoder().decode(ConfigStatus.self, from: Data(body.utf8))
    }

    private func workspace(on: Bool) throws -> ConfigStatus {
        try decodeConfig(#"{"cacheKeepWarm":{"enabled":\#(on),"windowMinutes":120}}"#)
    }

    func testBackupsKeepTheirOrder() throws {
        let bot = try decodeBot(#","fallback":[{"instanceId":"grok","model":"g4"},{"instanceId":"claude","model":"s5","later":1}]"#)
        let expected = [ModelSelection(instanceId: "grok", model: "g4"), ModelSelection(instanceId: "claude", model: "s5")]
        XCTAssertEqual(BotModelSettings.backups(of: bot, canAdminister: true), expected)
        XCTAssertEqual(BotModelSettings.backups(of: bot, canAdminister: false), expected)
        let projected = try XCTUnwrap(bot.projected(forThread: "t"))
        XCTAssertEqual(BotModelSettings.backups(of: projected, canAdminister: true), expected)
    }

    func testAnAbsentListMeansNoneOnlyToAnAdmin() throws {
        for extra in ["", #","fallback":null"#] {
            let bot = try decodeBot(extra)
            XCTAssertEqual(BotModelSettings.backups(of: bot, canAdminister: true), [])
            XCTAssertNil(BotModelSettings.backups(of: bot, canAdminister: false))
        }
        let empty = try decodeBot(#","fallback":[]"#)
        XCTAssertEqual(BotModelSettings.backups(of: empty, canAdminister: false), [])
    }

    func testAnUnknownBackupShapeKeepsTheBotAndHidesTheList() throws {
        let shapes = [
            "true", "3", #""grok""#, #"{"instanceId":"grok","model":"g4"}"#, #"["grok"]"#, "[null]",
            #"[{"instanceId":"grok"}]"#, #"[{"instanceId":"grok","model":4}]"#,
            #"[{"instanceId":" ","model":"g4"}]"#,
            #"[{"instanceId":"grok","model":"g4"},{"model":"s5"}]"#,
        ]
        for shape in shapes {
            let bot = try decodeBot(#","fallback":"# + shape)
            XCTAssertEqual(bot.name, "Ada")
            XCTAssertNil(BotModelSettings.backups(of: bot, canAdminister: true), shape)
        }
    }

    func testKeepWarmFollowsTheWorkspaceUnlessTheBotSaysOtherwise() throws {
        let on = try workspace(on: true)
        let off = try workspace(on: false)
        for extra in ["", #","cacheKeepWarm":null"#] {
            let bot = try decodeBot(extra)
            XCTAssertEqual(BotModelSettings.keepWarm(of: bot, config: on), .followsOn)
            XCTAssertEqual(BotModelSettings.keepWarm(of: bot, config: off), .followsOff)
        }
        XCTAssertEqual(BotModelSettings.keepWarm(of: try decodeBot(#","cacheKeepWarm":true"#), config: off), .on)
        XCTAssertEqual(BotModelSettings.keepWarm(of: try decodeBot(#","cacheKeepWarm":false"#), config: on), .off)
    }

    func testKeepWarmIsHiddenWithoutTheWorkspaceSetting() throws {
        let own = try decodeBot(#","cacheKeepWarm":true"#)
        XCTAssertNil(BotModelSettings.keepWarm(of: own, config: nil))
        for body in ["{}", #"{"cacheKeepWarm":null}"#] {
            XCTAssertNil(BotModelSettings.keepWarm(of: own, config: try decodeConfig(body)), body)
        }
    }

    func testAnUnknownKeepWarmShapeKeepsTheRecordAndHidesTheRow() throws {
        let on = try workspace(on: true)
        for shape in [#""true""#, "1", "[]", #"{"enabled":true}"#] {
            let bot = try decodeBot(#","cacheKeepWarm":"# + shape)
            XCTAssertEqual(bot.name, "Ada")
            XCTAssertNil(BotModelSettings.keepWarm(of: bot, config: on), shape)
        }
        let plain = try decodeBot()
        for shape in ["true", "[]", "{}", #"{"enabled":"true"}"#, #"{"enabled":1}"#] {
            let config = try decodeConfig(#"{"phoneWorksOn":true,"cacheKeepWarm":"# + shape + "}")
            XCTAssertEqual(config.phoneWorksOn, true)
            XCTAssertNil(BotModelSettings.keepWarm(of: plain, config: config), shape)
        }
    }

    func testABackupReadsAsTheCatalogNamesIt() throws {
        let instances = try JSONDecoder().decode([Instance].self, from: Data(#"""
        [{"instanceId":"claude","driverKind":"claude","displayName":"Claude","snapshot":{"state":"available"},
          "models":{"default":"s5","options":[{"id":"s5","label":"Sonnet 5"}]}},
         {"instanceId":"grok","driverKind":"grok","displayName":" ","snapshot":{"state":"available"},
          "models":{"default":"","options":[]}}]
        """#.utf8))
        func label(_ instanceId: String, _ model: String) -> String {
            BotModelSettings.label(for: ModelSelection(instanceId: instanceId, model: model), in: instances)
        }
        XCTAssertEqual(label("claude", "s5"), "Claude · Sonnet 5")
        XCTAssertEqual(label("claude", "old"), "Claude · old")
        XCTAssertEqual(label("grok", "g4"), "grok · g4")
        XCTAssertEqual(label("gone", "x"), "gone · x")
    }
}
