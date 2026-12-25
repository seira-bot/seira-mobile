import XCTest
@testable import CompanionCore

final class HelpMenuTests: XCTestCase {
    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
                ?? Bundle.module.url(forResource: name, withExtension: "json")
        )
        return try Data(contentsOf: url)
    }

    func testSimpleModeKeepsTheThreeRowsItAlwaysHad() {
        XCTAssertEqual(HelpRow.rows(advancedMode: false), [.faq, .report, .privacy])
    }

    func testAdvancedModeAddsHelpCenterWhatsNewAndAbout() {
        XCTAssertEqual(
            HelpRow.rows(advancedMode: true),
            [.helpCenter, .whatsNew, .faq, .report, .privacy, .about]
        )
    }

    func testAboutShowsTheVersionThatTheComputerSends() throws {
        let environment = try JSONDecoder().decode(ServerEnvironment.self, from: fixture("environment"))
        XCTAssertEqual(
            AboutLine.lines(appVersion: "1.4.0", computerName: "cab mini", computerVersion: environment.version),
            [.app(version: "1.4.0"), .computer(name: "cab mini", version: "0.1.55")]
        )
    }

    func testAboutLeavesOutAComputerThatSendsNoVersion() throws {
        let older = try JSONDecoder().decode(
            ServerEnvironment.self,
            from: Data(#"{"environmentId":"e","label":"cab mini"}"#.utf8)
        )
        XCTAssertNil(older.version)
        for version in [older.version, " ", "unknown"] {
            XCTAssertEqual(
                AboutLine.lines(appVersion: "1.4.0", computerName: "cab mini", computerVersion: version),
                [.app(version: "1.4.0")]
            )
        }
    }

    func testAboutLeavesOutAComputerThatIsNotConnected() {
        XCTAssertEqual(
            AboutLine.lines(appVersion: "1.4.0", computerName: nil, computerVersion: "0.1.55"),
            [.app(version: "1.4.0")]
        )
    }
}
