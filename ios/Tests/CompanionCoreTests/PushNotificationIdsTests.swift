import XCTest
@testable import CompanionCore

final class PushNotificationIdsTests: XCTestCase {
    private func frame(_ kind: String, title: String = "Approve") -> NotificationFrame {
        NotificationFrame(kind: kind, botId: "b", botName: "Bot", threadId: "th_1", title: title, body: "")
    }

    func testPushCategoryPerKindMatchesTheRelay() {
        XCTAssertEqual(frame("approval").pushCategory, "OPENMAUS_APPROVAL")
        XCTAssertEqual(frame("question").pushCategory, "OPENMAUS_QUESTION")
        for kind in ["done", "mention", "sign-in", "routine-failed", "routine-deferred", "routine-blocked", "something-new"] {
            XCTAssertEqual(frame(kind).pushCategory, "OPENMAUS_UPDATE", kind)
        }
    }

    func testEveryBlockingKindHasACategoryOfItsOwn() {
        for kind in ["approval", "question"] {
            XCTAssertTrue(frame(kind).isBlocking)
            XCTAssertNotEqual(frame(kind).pushCategory, NotificationFrame.updateCategory, kind)
        }
    }

    func testAlertIdentifierMatchesThePushCollapseId() {
        XCTAssertEqual(frame("approval").alertIdentifier(sequence: 9), "openmaus.th_1.9")
        XCTAssertEqual(frame("question", title: "Which one?").alertIdentifier(sequence: nil), "openmaus.th_1.Which one?")
    }
}
