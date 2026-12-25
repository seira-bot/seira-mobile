import Foundation
import XCTest
@testable import CompanionCore

final class YouAndBotsTests: XCTestCase {
    private func fixture(_ name: String) throws -> YouAndBotsSettings {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
        )
        return YouAndBotsSettings(config: try JSONDecoder().decode(ConfigStatus.self, from: Data(contentsOf: url)))
    }

    private func settings(_ body: String) throws -> YouAndBotsSettings {
        YouAndBotsSettings(config: try JSONDecoder().decode(ConfigStatus.self, from: Data(body.utf8)))
    }

    private func memory(_ body: String) throws -> BotMemoryLimit? {
        try settings(#"{"botMemory":\#(body)}"#).botMemory
    }

    func testAFullAnswerFillsEveryRow() throws {
        let expected = YouAndBotsSettings(
            name: "Ada Lovelace",
            newBotEffort: .providerDefault,
            groupTurnMinutes: 5,
            toolTimeMinutes: 10,
            botMemory: .auto(gb: "10"),
            parallelThreads: 16
        )
        XCTAssertEqual(try fixture("config-you-and-bots"), expected)
    }

    func testAnOlderAnswerHidesTheRowsThatItDoesNotSend() throws {
        XCTAssertEqual(try fixture("config"), YouAndBotsSettings(name: "Ada Lovelace", groupTurnMinutes: 5))
        XCTAssertEqual(try settings("{}"), YouAndBotsSettings())
    }

    func testAnEffortIsTheProviderDefaultOnlyWhenTheComputerSaysThatNobodyChoseOne() throws {
        XCTAssertEqual(try settings(#"{"newBots":{"effort":null}}"#).newBotEffort, .providerDefault)
        let levels: [(String, NewBotEffort)] = [
            ("none", .noEffort), ("low", .low), ("medium", .medium), ("high", .high), ("xhigh", .xhigh), ("max", .max),
        ]
        for (wire, effort) in levels {
            XCTAssertEqual(try settings(#"{"newBots":{"effort":"\#(wire)"}}"#).newBotEffort, effort)
        }
        let unknown = ["null", "3", "[]", #"{"effort":"later"}"#, #"{"effort":2}"#, #"{"effort":{}}"#]
        for shape in unknown {
            XCTAssertNil(try settings(#"{"newBots":\#(shape)}"#).newBotEffort, shape)
        }
    }

    func testTheMemoryIsTheFixedNumberThenTheSavedOneThenAuto() throws {
        XCTAssertEqual(try memory(#"{"gb":9.8,"autoGb":10,"envGb":null}"#), .fixed(gb: "9.8"))
        XCTAssertEqual(try memory(#"{"gb":4,"autoGb":10,"envGb":null}"#), .fixed(gb: "4"))
        XCTAssertEqual(try memory(#"{"gb":4,"autoGb":10,"envGb":6}"#), .fixed(gb: "6"))
        XCTAssertEqual(try memory(#"{"gb":null,"autoGb":10.5,"envGb":null}"#), .auto(gb: "10.5"))
        let unknown = [
            "null", "8", "{}", #"{"autoGb":10}"#, #"{"gb":null}"#, #"{"gb":"4","autoGb":10}"#,
            #"{"gb":0,"autoGb":10}"#, #"{"gb":4,"autoGb":10,"envGb":"6"}"#, #"{"gb":null,"autoGb":[10]}"#,
        ]
        for shape in unknown {
            XCTAssertNil(try memory(shape), shape)
        }
    }

    func testAnUnknownShapeHidesOnlyItsOwnRow() throws {
        let good: [(field: String, value: String)] = [
            ("profile", #"{"name":"Ada","email":""}"#),
            ("newBots", #"{"effort":"high"}"#),
            ("rooms", #"{"turnTimeoutMinutes":5}"#),
            ("mcp", #"{"callTimeoutMinutes":10}"#),
            ("botMemory", #"{"gb":8,"autoGb":10,"envGb":null}"#),
            ("threads", #"{"maxConcurrentPerBot":3}"#),
        ]
        for broken in good.map(\.field) {
            let expected = YouAndBotsSettings(
                name: broken == "profile" ? nil : "Ada",
                newBotEffort: broken == "newBots" ? nil : .high,
                groupTurnMinutes: broken == "rooms" ? nil : 5,
                toolTimeMinutes: broken == "mcp" ? nil : 10,
                botMemory: broken == "botMemory" ? nil : .fixed(gb: "8"),
                parallelThreads: broken == "threads" ? nil : 3
            )
            for shape in ["null", "true", "7", #""later""#, "[1]"] {
                let fields = good.map { entry -> String in
                    let value = entry.field == broken ? shape : entry.value
                    return "\"\(entry.field)\":\(value)"
                }
                let body = "{" + fields.joined(separator: ",") + "}"
                XCTAssertEqual(try settings(body), expected, "\(broken): \(shape)")
            }
        }
    }

    func testANumberThatIsNoCountHidesItsRow() throws {
        for value in ["null", "0", "-1", "2.5", #""5""#, "true", "{}", "1e300"] {
            let rooms = #""rooms":{"turnTimeoutMinutes":\#(value)}"#
            let mcp = #""mcp":{"callTimeoutMinutes":\#(value)}"#
            let threads = #""threads":{"maxConcurrentPerBot":\#(value)}"#
            XCTAssertEqual(try settings("{\(rooms),\(mcp),\(threads)}"), YouAndBotsSettings(), value)
        }
    }

    func testANameThatIsBlankOrNoTextHidesItsRow() throws {
        for profile in [#"{"name":"  ","email":""}"#, #"{"name":3,"email":""}"#, "{}"] {
            XCTAssertNil(try settings(#"{"profile":\#(profile)}"#).name, profile)
        }
        XCTAssertEqual(try settings(#"{"profile":{"name":" Ada "}}"#).name, "Ada")
    }

    func testTheMacAppStoreDesktopHasNoToolTimeLimit() throws {
        let body = #""mcp":{"callTimeoutMinutes":10},"threads":{"maxConcurrentPerBot":3}"#
        XCTAssertEqual(try settings(#"{"macAppStore":true,\#(body)}"#), YouAndBotsSettings(parallelThreads: 3))
        XCTAssertEqual(try settings(#"{"macAppStore":"later",\#(body)}"#).toolTimeMinutes, 10)
    }
}
