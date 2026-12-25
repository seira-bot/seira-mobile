import XCTest
@testable import CompanionCore

final class HelpMenuTests: XCTestCase {
    private func version(in health: String) throws -> String? {
        try JSONDecoder().decode(ComputerHealth.self, from: Data(health.utf8)).version
    }

    func testSimpleModeKeepsTheThreeRowsItAlwaysHad() {
        for offered in [false, true] {
            XCTAssertEqual(HelpRow.rows(advancedMode: false, announcements: offered), [.faq, .report, .privacy])
        }
    }

    func testAdvancedModeAddsHelpCenterWhatsNewAndAbout() {
        XCTAssertEqual(
            HelpRow.rows(advancedMode: true, announcements: false),
            [.helpCenter, .whatsNew, .faq, .report, .privacy, .about]
        )
    }

    func testAnnouncementsComeAfterWhatsNewWhenTheComputerOffersThem() {
        XCTAssertEqual(
            HelpRow.rows(advancedMode: true, announcements: true),
            [.helpCenter, .whatsNew, .announcements, .faq, .report, .privacy, .about]
        )
    }

    func testAboutShowsTheVersionThatTheComputerSends() throws {
        let sent = try version(in: #"{"app":"openmausbot","version":"0.1.55"}"#)
        XCTAssertEqual(
            AboutLine.lines(appVersion: "1.4.0", computerName: "cab mini", computerVersion: sent),
            [.app(version: "1.4.0"), .computer(name: "cab mini", version: "0.1.55")]
        )
    }

    func testAboutLeavesOutAComputerThatSendsNoVersion() throws {
        let older = try version(in: #"{"app":"openmausbot"}"#)
        XCTAssertNil(older)
        for version in [older, " ", "unknown"] {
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
