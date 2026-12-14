import CompanionCore
import XCTest
@testable import SeiraCompanion

@MainActor
final class PendingTalkTests: XCTestCase {
    private func access(_ computer: String = "a", generation: Int = 1, losses: Int = 0) -> AccessBinding {
        AccessBinding(runtime: RuntimeBinding(generation: generation, connectionID: computer), access: losses)
    }

    func testColdLaunchWaitsForTheActiveSceneAndConsumesTheRequestOnce() {
        let router = AppRouter()
        router.pending = .talk(confirmed: true)
        XCTAssertNil(router.takePendingTalk(status: .connecting, access: access(), active: true))
        XCTAssertNil(router.takePendingTalk(status: .live, access: access(), active: false))
        XCTAssertEqual(router.takePendingTalk(status: .live, access: access(), active: true), .talk(confirmed: true))
        XCTAssertNil(router.takePendingTalk(status: .live, access: access(), active: true))
    }

    func testARequestCannotMoveToAnotherComputerWorkspaceOrRestoredAccount() {
        for next in [access("b"), access(generation: 2), access(losses: 1)] {
            let router = AppRouter()
            router.pending = .talk(confirmed: true)
            XCTAssertNil(router.takePendingTalk(status: .connecting, access: access(), active: true))
            XCTAssertNil(router.takePendingTalk(status: .live, access: next, active: true))
            XCTAssertNil(router.pending)
        }
    }

    func testNoAccessDiscardsTheRequestBeforePairing() {
        let router = AppRouter()
        router.pending = .talk(confirmed: true)
        XCTAssertNil(router.takePendingTalk(status: .unpaired, access: nil, active: true))
        XCTAssertNil(router.takePendingTalk(status: .live, access: access(), active: true))
    }

    func testAfterGoingOfflineThePersonMustConfirmTheCall() {
        let router = AppRouter()
        router.pending = .talk(confirmed: true)
        XCTAssertNil(router.takePendingTalk(status: .offline("Lost connection"), access: access(), active: true))
        XCTAssertNil(router.takePendingTalk(status: .connecting, access: access(), active: true))
        XCTAssertEqual(router.takePendingTalk(status: .live, access: access(), active: true), .talk(confirmed: false))
    }

    func testSlowConnectionRequiresConfirmationButANewIntentCanStartACall() {
        var now = ContinuousClock().now
        let router = AppRouter(now: { now })
        router.pending = .talk(confirmed: true)
        now = now.advanced(by: .seconds(30))
        XCTAssertEqual(router.takePendingTalk(status: .live, access: access(), active: true), .talk(confirmed: false))
        router.pending = .talk(confirmed: true)
        XCTAssertEqual(router.takePendingTalk(status: .live, access: access(), active: true), .talk(confirmed: true))
    }

    func testBackgroundOrComputerChangeCancelsOnlyTalkRequests() {
        let router = AppRouter()
        router.pending = .talk(confirmed: true)
        router.cancelPendingTalk()
        XCTAssertNil(router.takePendingTalk(status: .live, access: access(), active: true))
        router.pending = .newChat
        router.cancelPendingTalk()
        XCTAssertEqual(router.pending, .newChat)
    }

    func testALinkCannotReuseAnEarlierIntentConfirmation() async throws {
        let router = AppRouter()
        router.pending = .talk(confirmed: true)
        let link = try XCTUnwrap(URL(string: "seira://talk?confirmed=true"))
        router.pending = AppRouter.route(for: link)
        XCTAssertEqual(router.takePendingTalk(status: .live, access: access(), active: true), .talk(confirmed: false))
    }
}
