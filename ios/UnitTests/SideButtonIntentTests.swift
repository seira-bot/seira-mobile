import XCTest
@testable import SeiraCompanion

@MainActor
final class SideButtonIntentTests: XCTestCase {
    override func tearDown() async throws {
        AppRouter.shared.pending = nil
    }

    #if !targetEnvironment(macCatalyst)
    func testTheSideButtonAsksForAConfirmedCall() async throws {
        guard #available(iOS 26.2, *) else { throw XCTSkip("The side button needs iOS 26.2") }
        AppRouter.shared.pending = nil
        _ = try await ActivateSeiraIntent().perform()
        XCTAssertEqual(AppRouter.shared.pending, .talk(confirmed: true))
    }
    #endif

    func testALinkNeverAsksForAConfirmedCall() throws {
        let link = try XCTUnwrap(URL(string: "seira://talk?confirmed=true"))
        XCTAssertEqual(AppRouter.route(for: link), .talk(confirmed: false))
    }
}
