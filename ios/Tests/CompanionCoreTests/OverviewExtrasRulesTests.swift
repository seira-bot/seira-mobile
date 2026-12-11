import XCTest
@testable import CompanionCore

final class OverviewExtrasRulesTests: XCTestCase {
    func testRemainingKeepsTheStepsToDoInTheComputersOrder() {
        let setup = [
            BotSetupStep(id: "identity", label: "Name", done: true, section: "identity"),
            BotSetupStep(id: "soul", label: "Instructions", done: false, section: "soul"),
            BotSetupStep(id: "folder", label: "Folder", done: false),
            BotSetupStep(id: "schedule", label: "Schedule", done: false, section: "routines"),
        ]

        XCTAssertEqual(OverviewExtrasRules.remaining(setup).map(\.id), ["soul", "folder", "schedule"])
        XCTAssertEqual(OverviewExtrasRules.remaining([]), [])
    }

    func testSetUpNeedsAnAdminPairingAndAnIdleBot() {
        XCTAssertTrue(OverviewExtrasRules.canSetUp(canAdminister: true, busy: nil))
        XCTAssertTrue(OverviewExtrasRules.canSetUp(canAdminister: true, busy: false))
        XCTAssertFalse(OverviewExtrasRules.canSetUp(canAdminister: true, busy: true))
        XCTAssertFalse(OverviewExtrasRules.canSetUp(canAdminister: false, busy: false))
    }

    func testRoutinesOpenTheActivityTabAndTheRestStayOnSettings() {
        XCTAssertEqual(OverviewExtrasRules.tab(forSection: "routines"), .activity)
        XCTAssertEqual(OverviewExtrasRules.tab(forSection: "identity"), .settings)
        XCTAssertEqual(OverviewExtrasRules.tab(forSection: "soul"), .settings)
        XCTAssertEqual(OverviewExtrasRules.tab(forSection: "access"), .settings)
    }
}
