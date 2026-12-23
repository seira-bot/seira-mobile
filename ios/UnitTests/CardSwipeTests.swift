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
        held.held = nil
        held.heldCode = "approval.held.sandbox"
        XCTAssertFalse(CardSwipe.isSwipeable(held), "a code without a reason is still a hold")
        held.heldCode = "approval.held.native"
        XCTAssertTrue(CardSwipe.isSwipeable(held))
    }

    func testTheButtonsStayQuietUntilTheFingerIsUp() {
        XCTAssertFalse(CardSwipeHold(swiping: true, touching: true).canRelease)
        XCTAssertTrue(CardSwipeHold(swiping: true, touching: false).canRelease)
        XCTAssertFalse(CardSwipeHold(swiping: false, touching: false).canRelease, "nothing to release")
    }

    // MARK: The confirmation

    func testAnArmedAnswerKeepsTheCardAsItWasShown() throws {
        let card = permission()
        let armed = try XCTUnwrap(ArmedCardAnswer(.allow, card: card, runtime: runtime))
        XCTAssertEqual(armed.choice, "Allow")
        XCTAssertEqual(armed.card, card)
        XCTAssertTrue(armed.isCurrent(card: card, runtime: runtime))
    }

    func testAChangedCardVoidsTheConfirmation() throws {
        let card = permission()
        let armed = try XCTUnwrap(ArmedCardAnswer(.allow, card: card, runtime: runtime))
        var changed = card
        changed.subtitle = "rm -rf build"
        XCTAssertFalse(armed.isCurrent(card: changed, runtime: runtime), "another command under the same request")
        var answered = card
        answered.answered = "Deny"
        XCTAssertFalse(armed.isCurrent(card: answered, runtime: runtime))
        XCTAssertFalse(armed.isCurrent(card: nil, runtime: runtime))
    }

    func testAnotherComputerVoidsTheConfirmation() throws {
        let card = permission()
        let armed = try XCTUnwrap(ArmedCardAnswer(.allow, card: card, runtime: runtime))
        let other = RuntimeBinding(generation: 1, connectionID: "studio")
        let pairedAgain = RuntimeBinding(generation: 2, connectionID: "air")
        let unpaired = RuntimeBinding(generation: 1, connectionID: nil)
        XCTAssertFalse(armed.isCurrent(card: card, runtime: other))
        XCTAssertFalse(armed.isCurrent(card: card, runtime: pairedAgain))
        XCTAssertFalse(armed.isCurrent(card: card, runtime: unpaired))
    }

    func testTheSenderGetsTheCardTheSideAndTheComputerOfTheSwipe() async throws {
        let card = permission()
        let armed = try XCTUnwrap(ArmedCardAnswer(.deny, card: card, runtime: runtime))
        var sent: [(card: OptionCard, choice: String, runtime: RuntimeBinding)] = []
        await armed.send { card, choice, runtime in
            sent.append((card: card, choice: choice, runtime: runtime))
        }
        XCTAssertEqual(sent.count, 1)
        XCTAssertEqual(sent.first?.card, card)
        XCTAssertEqual(sent.first?.choice, "Deny")
        XCTAssertEqual(sent.first?.runtime, runtime)
    }

    func testACardThatCannotBeSwipedCannotBeArmed() {
        XCTAssertNil(ArmedCardAnswer(.deny, card: permission(options: ["Always allow", "Deny"]), runtime: runtime))
    }

    // MARK: VoiceOver

    func testVoiceOverGetsBothSidesAsActions() throws {
        var asked: [CardSwipeSide] = []
        try withHostedActions(enabled: true, onDecision: { asked.append($0) }) { actions in
            try perform(XCTUnwrap(actions.first { $0.name == "Allow once" }))
            try perform(XCTUnwrap(actions.first { $0.name == "Deny" }))
        }
        XCTAssertEqual(asked, [.allow, .deny])
    }

    func testVoiceOverGetsNoActionsOnACardThatCannotBeSwiped() throws {
        try withHostedActions(enabled: false, onDecision: { _ in }) { actions in
            XCTAssertFalse(actions.contains { ["Allow once", "Deny"].contains($0.name) })
        }
    }

    private func perform(_ action: UIAccessibilityCustomAction) throws {
        if let handler = action.actionHandler {
            _ = handler(action)
        } else {
            let target = try XCTUnwrap(action.target as? NSObject, "\(action.name) has nothing to call")
            _ = target.perform(action.selector, with: action)
        }
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
    }

    /// The view stays on screen while `body` runs, because an action can stop working when its view goes away.
    private func withHostedActions(
        enabled: Bool,
        onDecision: @escaping (CardSwipeSide) -> Void,
        body: ([UIAccessibilityCustomAction]) throws -> Void
    ) throws {
        let restore = try turnOnAccessibilityAutomation()
        defer { restore() }
        let view = Text(verbatim: "Approval needed")
            .modifier(CardSwipeActions(enabled: enabled, onDecision: onDecision))
            .environment(\.locale, Locale(identifier: "en"))
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 320, height: 200)
        window.rootViewController = UIHostingController(rootView: view)
        window.isHidden = false
        defer { window.isHidden = true }
        window.layoutIfNeeded()

        var card: NSObject?
        let deadline = Date().addingTimeInterval(5)
        while card == nil, Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.1))
            card = accessibilityTree(window).first { $0.accessibilityLabel == "Approval needed" }
        }
        let element = try XCTUnwrap(card, "SwiftUI built no accessibility tree in this test host")
        try body(element.accessibilityCustomActions ?? [])
    }

    /// SwiftUI builds its accessibility tree only while an assistive technology or automation is on, and a unit test
    /// host has neither. UIKit has no public switch for it, so the test uses the private one of the simulator.
    private func turnOnAccessibilityAutomation() throws -> () -> Void {
        typealias Getter = @convention(c) () -> Int32
        typealias Setter = @convention(c) (Int32) -> Void
        let library = try XCTUnwrap(dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW))
        let getter = unsafeBitCast(try XCTUnwrap(dlsym(library, "_AXSAutomationEnabled")), to: Getter.self)
        let setter = unsafeBitCast(try XCTUnwrap(dlsym(library, "_AXSSetAutomationEnabled")), to: Setter.self)
        let before = getter()
        setter(1)
        return { setter(before) }
    }

    /// A container offers its children as a list or one by one; SwiftUI's hosting view can use either way.
    private func accessibilityTree(_ root: NSObject) -> [NSObject] {
        var found: [NSObject] = []
        var pending = [root]
        var visited = Set<ObjectIdentifier>()
        while let item = pending.popLast() {
            guard visited.insert(ObjectIdentifier(item)).inserted else { continue }
            found.append(item)
            if let view = item as? UIView { pending += view.subviews }
            pending += (item.accessibilityElements ?? []).compactMap { $0 as? NSObject }
            let count = item.accessibilityElementCount()
            guard count > 0, count < 1000 else { continue }
            pending += (0..<count).compactMap { item.accessibilityElement(at: $0) as? NSObject }
        }
        return found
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
