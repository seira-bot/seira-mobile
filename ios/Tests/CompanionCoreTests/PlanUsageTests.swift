import Foundation
import XCTest
@testable import CompanionCore

final class PlanUsageTests: XCTestCase {
    private let claude = EngineLimit(
        engine: "claude", name: "Claude", driver: "claude", window: "weekly", usedPercent: 42,
        windows: [
            LimitWindowUsage(window: "5-hour", usedPercent: 28, resetsAt: 1_000),
            LimitWindowUsage(window: "weekly", usedPercent: 42, resetsAt: 2_000),
        ]
    )
    private let codexOld = EngineLimit(engine: "codex", name: "Codex", driver: "codex", window: "weekly", usedPercent: 62)
    private let grokKey = EngineLimit(engine: "grok", name: "Grok", driver: "grok")

    private func with(_ limit: EngineLimit, _ change: (inout EngineLimit) -> Void) -> EngineLimit {
        var copy = limit
        change(&copy)
        return copy
    }

    func testWindowKindsAreKnownByName() {
        XCTAssertEqual(EngineUsage.windowKind("5-hour"), .fiveHour)
        XCTAssertEqual(EngineUsage.windowKind("weekly"), .weekly)
        XCTAssertEqual(EngineUsage.windowKind("monthly"), .other)
        XCTAssertEqual(EngineUsage.windowKind(nil), .other)
    }

    func testAPlanWithBothWindowsGetsTheWeekOutsideAndFiveHoursInside() throws {
        let ring = try XCTUnwrap(PlanUsageRules.ring(claude))
        XCTAssertEqual(ring.outerLeft, 58)
        XCTAssertEqual(ring.innerLeft, 72)
        XCTAssertEqual(ring.weeklyLeft, 58)
        XCTAssertEqual(ring.fiveHourLeft, 72)
        XCTAssertEqual(ring.left, 58)
        XCTAssertEqual(ring.tone, .fine)
        XCTAssertEqual(ring.outerTone, .fine)
    }

    func testTheRingTakesItsToneFromTheRowNotFromTheRoundedShare() throws {
        let ring = try XCTUnwrap(PlanUsageRules.ring(with(codexOld) { $0.usedPercent = 89.6 }))
        XCTAssertEqual(ring.outerTone, ring.tone)
    }

    func testAComputerThatSendsOnlyTheDecidingWindowDrawsOneRing() throws {
        let ring = try XCTUnwrap(PlanUsageRules.ring(codexOld))
        XCTAssertEqual(ring.outerLeft, 38)
        XCTAssertNil(ring.innerLeft)
        XCTAssertNil(ring.fiveHourLeft)
    }

    func testAFiveHourWindowAloneFillsTheOuterRing() throws {
        let ring = try XCTUnwrap(PlanUsageRules.ring(with(claude) {
            $0.windows = [LimitWindowUsage(window: "5-hour", usedPercent: 10)]
        }))
        XCTAssertEqual(ring.outerLeft, 90)
        XCTAssertNil(ring.innerLeft)
    }

    func testAnAPIKeyReportsNoUsageAndGetsNoRing() {
        XCTAssertEqual(PlanUsageRules.rings([claude, codexOld, grokKey]).map(\.engine), ["claude", "codex"])
    }

    func testAPlanWithoutANameUsesItsEngine() throws {
        let ring = try XCTUnwrap(PlanUsageRules.ring(with(codexOld) { $0.name = " " }))
        XCTAssertEqual(ring.name, "Codex")
    }

    func testTheChatWarnsOnlyWhenItsEngineIsNearTheLimit() throws {
        XCTAssertNil(PlanUsageRules.warning([claude], instanceId: "claude"))
        let near = with(claude) {
            $0.windows = [
                LimitWindowUsage(window: "5-hour", usedPercent: 20),
                LimitWindowUsage(window: "weekly", usedPercent: 93),
            ]
        }
        let warning = try XCTUnwrap(PlanUsageRules.warning([near], instanceId: "claude"))
        XCTAssertEqual(warning.name, "Claude")
        XCTAssertEqual(warning.left, 7)
        XCTAssertEqual(warning.tone, .near)
    }

    func testABlockedPlanWarnsWithNothingLeft() throws {
        let blocked = with(claude) {
            $0.blocked = true
            $0.window = "5-hour"
        }
        let warning = try XCTUnwrap(PlanUsageRules.warning([blocked], instanceId: "claude"))
        XCTAssertEqual(warning.left, 0)
        XCTAssertEqual(warning.tone, .out)
    }

    func testAnotherEngineOrNoEngineGivesNoWarning() {
        let near = with(codexOld) { $0.usedPercent = 95 }
        XCTAssertNil(PlanUsageRules.warning([near], instanceId: "claude"))
        XCTAssertNil(PlanUsageRules.warning([near], instanceId: nil))
    }

    func testTheLedgerAsksAtMostOnceAMinutePerComputer() {
        var ledger = PlanUsageLedger()
        let start = Date(timeIntervalSince1970: 0)
        let report = EngineLimitsReport(checkedAt: 0, engines: [claude])
        XCTAssertTrue(ledger.begin("pc", now: start))
        ledger.finish("pc", outcome: .report(report), now: start)
        XCTAssertFalse(ledger.begin("pc", now: start))
        XCTAssertEqual(ledger.engines(for: "pc"), [claude])
        XCTAssertEqual(ledger.engines(for: "other"), [])
        let later = start.addingTimeInterval(PlanUsageLedger.minimumGap)
        XCTAssertTrue(ledger.begin("pc", now: later))
        ledger.finish("pc", outcome: .report(report), now: later)
        XCTAssertTrue(ledger.begin("pc", now: later, force: true))
    }

    func testAFailedAskKeepsTheLastReportAndAMissingRouteClearsIt() {
        var ledger = PlanUsageLedger()
        let start = Date(timeIntervalSince1970: 0)
        ledger.accept(EngineLimitsReport(checkedAt: 0, engines: [claude]), for: "pc")
        XCTAssertTrue(ledger.begin("pc", now: start))
        ledger.finish("pc", outcome: .failed, now: start)
        XCTAssertEqual(ledger.engines(for: "pc"), [claude])
        XCTAssertTrue(ledger.begin("pc", now: start))
        ledger.finish("pc", outcome: .unavailable, now: start)
        XCTAssertEqual(ledger.engines(for: "pc"), [])
        XCTAssertTrue(ledger.hidden(for: "pc"))
        XCTAssertFalse(ledger.hidden(for: "laptop"))
    }

    func testAFailedAskDoesNotHoldBackTheNextOne() {
        var ledger = PlanUsageLedger()
        let start = Date(timeIntervalSince1970: 0)
        XCTAssertTrue(ledger.begin("pc", now: start))
        ledger.finish("pc", outcome: .failed, now: start)
        XCTAssertTrue(ledger.begin("pc", now: start))
        ledger.finish("pc", outcome: .unavailable, now: start)
        XCTAssertFalse(ledger.begin("pc", now: start))
    }

    func testAnAskForOneComputerDoesNotHoldBackAnAskForAnother() {
        var ledger = PlanUsageLedger()
        let start = Date(timeIntervalSince1970: 0)
        XCTAssertTrue(ledger.begin("pc", now: start))
        XCTAssertFalse(ledger.begin("pc", now: start))
        XCTAssertTrue(ledger.begin("laptop", now: start))
    }

    func testAReportWithPlansShowsTheComputerAgain() {
        var ledger = PlanUsageLedger()
        ledger.accept(EngineLimitsReport(checkedAt: 0, engines: []), for: "pc")
        XCTAssertTrue(ledger.hidden(for: "pc"))
        ledger.accept(EngineLimitsReport(checkedAt: 0, engines: [claude]), for: "pc")
        XCTAssertFalse(ledger.hidden(for: "pc"))
    }
}
