#if DEBUG
import XCTest
@testable import SeiraCompanion

@MainActor
final class AttachmentPreviewIsolationTests: XCTestCase {
    func testOfflinePreviewsDoNotStartLiveStream() {
        for flag in ["-text-preview", "-images-preview", "-approval-swipe-preview"] {
            let session = Session(arguments: ["-store-preview", flag])
            defer { session.disconnect() }
            XCTAssertEqual(session.status, .live, flag)
            XCTAssertEqual(session.connection?.id, "preview-current", flag)
            XCTAssertEqual(session.connection?.host, "preview.invalid", flag)
            XCTAssertFalse(session.hasStreamTaskForTesting, flag)

            // Check before yielding to the main actor. If this regresses, the
            // deferred disconnect cancels the task before it can start I/O.
            session.connect()
            session.connect()
            XCTAssertFalse(session.hasStreamTaskForTesting, flag)
            XCTAssertEqual(session.status, .live, flag)
        }
    }
}
#endif
