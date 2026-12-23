import CompanionCore
import SwiftUI
import UIKit
import XCTest
@testable import SeiraCompanion

@MainActor
final class CardSwipeTests: XCTestCase {
    private let width: CGFloat = 300
    private let runtime = RuntimeBinding(generation: 1, connectionID: "air")

    // MARK: The drag

    func testADragPastTheThresholdPicksTheSide() {
        XCTAssertEqual(verdict(x: 120), .allow)
        XCTAssertEqual(verdict(x: -120), .deny)
    }

    func testAShortSlowDragSpringsBack() {
        XCTAssertNil(verdict(x: 90))
        XCTAssertNil(verdict(x: -90))
        XCTAssertNil(verdict(x: 0))
    }

    func testAShortFlingPicksTheSideItGoesTo() {
        XCTAssertEqual(verdict(x: 40, predicted: 240), .allow)
        XCTAssertEqual(verdict(x: -40, predicted: -240), .deny)
        XCTAssertNil(verdict(x: 20, predicted: 240), "too short to be meant")
        XCTAssertNil(verdict(x: 40, predicted: -240), "flung the other way")
    }

    func testAFlingBackIsAChangeOfMind() {
        XCTAssertNil(verdict(x: 150, predicted: 20))
        XCTAssertNil(verdict(x: -150, predicted: 60))
    }

    func testAVerticalDragPicksNothing() {
        XCTAssertNil(verdict(x: 120, y: 200))
        XCTAssertNil(CardSwipe.verdict(CGSize(width: 120, height: 0), predicted: 120, width: 0))
    }

    func testTheCardFollowsAHorizontalDragAwayFromTheLeftEdge() {
        let across = CGSize(width: 30, height: 10)
        let down = CGSize(width: 10, height: 30)
        XCTAssertTrue(CardSwipe.follows(across, startX: 100, following: false))
        XCTAssertFalse(CardSwipe.follows(down, startX: 100, following: false))
        XCTAssertTrue(CardSwipe.follows(down, startX: 100, following: true), "a drag that began across stays with the card")
        XCTAssertFalse(CardSwipe.follows(across, startX: CardSwipe.edgeGuard - 1, following: false), "the edge is Back's")
    }

    func testTheCardTakesOnlyATouchThatMovesAcross() {
        let across = CGSize(width: 12, height: 3)
        let down = CGSize(width: 3, height: 12)
        XCTAssertTrue(CardSwipe.takes(across, velocity: down, startX: 100), "the distance decides")
        XCTAssertFalse(CardSwipe.takes(down, velocity: across, startX: 100), "a vertical drag is the chat's")
        XCTAssertTrue(CardSwipe.takes(.zero, velocity: across, startX: 100), "no distance yet: the speed decides")
        XCTAssertFalse(CardSwipe.takes(.zero, velocity: down, startX: 100))
        XCTAssertFalse(CardSwipe.takes(.zero, velocity: .zero, startX: 100))
        XCTAssertFalse(CardSwipe.takes(across, velocity: across, startX: CardSwipe.edgeGuard - 1), "the edge is Back's")
    }

    func testThePredictedEndFollowsTheSpeed() {
        XCTAssertEqual(CardSwipe.predictedEnd(120, velocity: 0), 120)
        XCTAssertEqual(CardSwipe.predictedEnd(40, velocity: 800), 240)
        XCTAssertEqual(CardSwipe.predictedEnd(40, velocity: -800), -160)
    }

    func testProgressIsFullAtTheThreshold() {
        XCTAssertEqual(CardSwipe.progress(0, width: width), 0)
        XCTAssertEqual(CardSwipe.progress(-width * CardSwipe.threshold / 2, width: width), 0.5, accuracy: 0.001)
        XCTAssertEqual(CardSwipe.progress(width, width: width), 1)
        XCTAssertEqual(CardSwipe.progress(50, width: 0), 0)
    }

    // MARK: The card

    func testAPlainPermissionCanBeSwiped() {
        let card = permission()
        XCTAssertTrue(CardSwipe.isSwipeable(card))
        XCTAssertEqual(CardSwipe.choice(.allow, in: card), "Allow")
        XCTAssertEqual(CardSwipe.choice(.deny, in: card), "Deny")
    }

    func testAllowOnceWinsAndAlwaysAllowNeverMatches() {
        let all = permission(options: ["Always allow", "Allow", "Allow once", "Deny"])
        XCTAssertEqual(CardSwipe.choice(.allow, in: all), "Allow once")
        XCTAssertFalse(CardSwipe.isSwipeable(permission(options: ["Always allow", "Deny"])))
        XCTAssertFalse(CardSwipe.isSwipeable(permission(options: ["Delete", "Deny"])))
        XCTAssertFalse(CardSwipe.isSwipeable(permission(options: ["Allow"])), "both sides are needed")
    }

    func testASettledCardCannotBeSwiped() {
        var answered = permission()
        answered.answered = "Allow"
        XCTAssertFalse(CardSwipe.isSwipeable(answered))
        var expired = permission()
        expired.expired = true
        XCTAssertFalse(CardSwipe.isSwipeable(expired))
        var dismissed = permission()
        dismissed.dismissed = true
        XCTAssertFalse(CardSwipe.isSwipeable(dismissed))
        var unasked = permission()
        unasked.requestId = nil
        XCTAssertFalse(CardSwipe.isSwipeable(unasked))
    }

    func testAQuestionCannotBeSwiped() {
        var question = permission(options: ["Yes", "No"])
        question.tool = nil
        XCTAssertFalse(CardSwipe.isSwipeable(question))
        question.tool = "AskUserQuestion"
        question.requestType = "question"
        XCTAssertFalse(CardSwipe.isSwipeable(question))
    }

    func testOnlyTheProvidersOwnHoldCanBeSwiped() {
        var held = permission()
        held.held = "The provider asks."
        held.heldCode = "approval.held.native"
        XCTAssertTrue(CardSwipe.isSwipeable(held))
        held.heldCode = "approval.held.sandbox"
        XCTAssertFalse(CardSwipe.isSwipeable(held))
        held.heldCode = nil
        XCTAssertFalse(CardSwipe.isSwipeable(held), "a reason without a code is not a known one")
    }

    // MARK: The confirmation

    func testAnArmedAnswerKeepsTheCardAsItWasShown() throws {
        let card = permission()
        let armed = try XCTUnwrap(ArmedCardAnswer(.allow, card: card, runtime: runtime))
        XCTAssertEqual(armed.choice, "Allow")
        XCTAssertEqual(armed.card, card)
        var changed = card
        changed.subtitle = "rm -rf build"
        XCTAssertNotEqual(armed.card, changed, "another command under the same request voids the confirmation")
    }

    func testACardThatCannotBeSwipedCannotBeArmed() {
        XCTAssertNil(ArmedCardAnswer(.deny, card: permission(options: ["Always allow", "Deny"]), runtime: runtime))
    }

    // MARK: VoiceOver

    func testVoiceOverGetsBothSidesAsActions() throws {
        var asked: [CardSwipeSide] = []
        let actions = try hostedActions(enabled: true) { asked.append($0) }
        let allow = try XCTUnwrap(actions.first { $0.name == "Allow once" })
        let deny = try XCTUnwrap(actions.first { $0.name == "Deny" })
        _ = allow.actionHandler?(allow)
        _ = deny.actionHandler?(deny)
        if allow.actionHandler != nil, deny.actionHandler != nil {
            XCTAssertEqual(asked, [.allow, .deny])
        }
    }

    private func hostedActions(
        enabled: Bool, onDecision: @escaping (CardSwipeSide) -> Void
    ) throws -> [UIAccessibilityCustomAction] {
        let view = Text(verbatim: "Approval needed")
            .modifier(CardSwipeActions(enabled: enabled, onDecision: onDecision))
            .environment(\.locale, Locale(identifier: "en"))
        let host = UIHostingController(rootView: view)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 200))
        window.windowScene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        window.rootViewController = host
        window.isHidden = false
        defer { window.isHidden = true }
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.5))
        let elements = accessibilityTree(host.view)
        try XCTSkipIf(
            !elements.contains { $0.accessibilityLabel == "Approval needed" },
            "SwiftUI built no accessibility tree in this test host"
        )
        return elements.flatMap { $0.accessibilityCustomActions ?? [] }
    }

    private func accessibilityTree(_ root: NSObject, depth: Int = 0) -> [NSObject] {
        guard depth < 12 else { return [] }
        var children = (root.accessibilityElements ?? []).compactMap { $0 as? NSObject }
        if let view = root as? UIView { children += view.subviews }
        return [root] + children.flatMap { accessibilityTree($0, depth: depth + 1) }
    }

    // MARK: Helpers

    private func verdict(x: CGFloat, y: CGFloat = 0, predicted: CGFloat? = nil) -> CardSwipeSide? {
        CardSwipe.verdict(CGSize(width: x, height: y), predicted: predicted ?? x, width: width)
    }

    private func permission(options: [String] = ["Allow", "Deny"]) -> OptionCard {
        let json = #"""
        {"title":"Approval needed","subtitle":"npm test","options":[],
         "requestId":"request-1","requestType":"permission","tool":"Bash"}
        """#
        var card = try! JSONDecoder().decode(OptionCard.self, from: Data(json.utf8))
        card.options = options
        return card
    }
}
