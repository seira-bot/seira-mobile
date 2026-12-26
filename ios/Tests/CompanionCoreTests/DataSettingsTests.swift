import Foundation
import XCTest
@testable import CompanionCore

final class DataSettingsTests: XCTestCase {
    private func fixture(_ name: String) throws -> DataSettings {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
        )
        return DataSettings(try JSONDecoder().decode(ConfigStatus.self, from: Data(contentsOf: url)))
    }

    private func settings(_ body: String) throws -> DataSettings {
        DataSettings(try JSONDecoder().decode(ConfigStatus.self, from: Data(body.utf8)))
    }

    private func size(_ bytes: String) throws -> DataLimit? {
        try settings(#"{"threads":{"eventLogMaxBytes":\#(bytes)}}"#).eventLogSize
    }

    private var allOff: DataSettings {
        var settings = DataSettings()
        settings.oldConversations = .off
        settings.oldEventLogs = .off
        settings.eventLogSize = .off
        return settings
    }

    private func approval(days: Int, fixed: Bool) -> DataSettings {
        var settings = DataSettings()
        settings.approvalDays = days
        settings.approvalDaysFixed = fixed
        return settings
    }

    func testAFullAnswerFillsEveryRow() throws {
        var expected = approval(days: 180, fixed: true)
        expected.oldConversations = .days(90)
        expected.oldEventLogs = .days(30)
        expected.eventLogSize = .size(mib: "50")
        XCTAssertEqual(try fixture("config-data"), expected)
    }

    func testALimitThatTheComputerLeavesOutIsOff() throws {
        XCTAssertEqual(try settings(#"{"threads":{"maxConcurrentPerBot":3}}"#), allOff)
        let nulls = #"{"threads":{"cleanupDays":null,"eventLogRetentionDays":null,"eventLogMaxBytes":null}}"#
        XCTAssertEqual(try settings(nulls), allOff)
        XCTAssertFalse(allOff.isEmpty)
    }

    func testTheLongestTimeThatTheDesktopTakesShows() throws {
        var expected = allOff
        expected.oldConversations = .days(365)
        expected.oldEventLogs = .days(3650)
        expected.approvalDays = 3650
        let threads = #""threads":{"cleanupDays":365,"eventLogRetentionDays":3650}"#
        XCTAssertEqual(try settings(#"{\#(threads),"decisions":{"retentionDays":3650}}"#), expected)
    }

    func testAnOlderAnswerNeverReadsAsOff() throws {
        XCTAssertTrue(try fixture("config").isEmpty)
        XCTAssertTrue(try settings("{}").isEmpty)
        for shape in ["null", "true", "7", #""off""#, "[]"] {
            XCTAssertTrue(try settings(#"{"threads":\#(shape),"decisions":\#(shape)}"#).isEmpty, shape)
        }
    }

    func testAnUnknownShapeHidesOnlyItsOwnRow() throws {
        var noConversations = allOff
        noConversations.oldConversations = nil
        var noEventLogs = allOff
        noEventLogs.oldEventLogs = nil
        var noSize = allOff
        noSize.eventLogSize = nil
        for shape in ["true", #""30""#, "[30]", "{}", "0", "-1", "1.5", "1e300"] {
            XCTAssertEqual(try settings(#"{"threads":{"cleanupDays":\#(shape)}}"#), noConversations, shape)
            XCTAssertEqual(try settings(#"{"threads":{"eventLogRetentionDays":\#(shape)}}"#), noEventLogs, shape)
            XCTAssertEqual(try settings(#"{"threads":{"eventLogMaxBytes":\#(shape)}}"#), noSize, shape)
            XCTAssertTrue(try settings(#"{"decisions":{"retentionDays":\#(shape),"fixed":true}}"#).isEmpty, shape)
        }
        XCTAssertTrue(try settings(#"{"decisions":{"retentionDays":null,"fixed":true}}"#).isEmpty)
    }

    func testTheSizeHasTheTextOfTheDesktop() throws {
        let sizes = [
            ("262144", "0.25"), ("1572864", "1.5"), ("4294967296", "4096"), ("300000", "0.29"), ("1101005", "1.05"),
        ]
        for (bytes, text) in sizes {
            XCTAssertEqual(try size(bytes), .size(mib: text), bytes)
        }
        XCTAssertNil(try size("1"))
    }

    func testTheApprovalHistoryIsFixedOnlyWhenTheComputerSaysSo() throws {
        XCTAssertEqual(
            try settings(#"{"decisions":{"retentionDays":45,"fixed":true}}"#), approval(days: 45, fixed: true)
        )
        for fixed in ["false", "null", #""true""#, "1", "{}"] {
            XCTAssertEqual(
                try settings(#"{"decisions":{"retentionDays":45,"fixed":\#(fixed)}}"#),
                approval(days: 45, fixed: false),
                fixed
            )
        }
        XCTAssertEqual(try settings(#"{"decisions":{"retentionDays":45}}"#), approval(days: 45, fixed: false))
    }
}
