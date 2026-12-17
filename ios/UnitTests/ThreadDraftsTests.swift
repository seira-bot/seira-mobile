import CompanionCore
import XCTest
@testable import SeiraCompanion

@MainActor
final class ThreadDraftsTests: XCTestCase {
    private func file() -> PendingMessageAttachment {
        PendingMessageAttachment(id: UUID(), data: Data([1]), name: "sample.txt", mime: "text/plain", kind: .file)
    }

    func testReopeningBeforeCompletionKeepsOnePendingSend() async throws {
        let scope = ThreadDraftScope()
        let runtime = RuntimeBinding(generation: 1, connectionID: "test")
        let drafts = scope.drafts(for: runtime)
        let first = drafts.composer(for: "chat")
        first.text = "send once"
        drafts["chat"].attachments = [file()]
        drafts["chat"].reply = ReplyTarget(id: "original", text: "prompt", who: "Scout")
        let pending = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: true))

        drafts.composer(for: "other").text = "other draft"
        let next = scope.drafts(for: runtime)
        let reopened = next.composer(for: "chat")
        XCTAssertTrue(first === reopened)
        XCTAssertTrue(drafts["chat"].sending)
        XCTAssertFalse(drafts["other"].sending)
        XCTAssertNil(next.beginSend(in: "chat", quoting: false))

        drafts.finish(pending, error: nil)
        XCTAssertFalse(drafts["chat"].sending)
        XCTAssertTrue(reopened.text.isEmpty)
        XCTAssertTrue(drafts["chat"].attachments.isEmpty)
        XCTAssertNil(drafts["chat"].reply)
        XCTAssertEqual(drafts.composer(for: "other").text, "other draft")
    }

    func testNewRuntimeDoesNotReusePendingDraftsOrAttachments() async throws {
        let scope = ThreadDraftScope()
        let old = scope.drafts(for: RuntimeBinding(generation: 1, connectionID: "test"))
        old.composer(for: "chat").text = "first"
        old["chat"].attachments = [file()]
        let pending = try XCTUnwrap(old.beginSend(in: "chat", quoting: false))
        let current = scope.drafts(for: RuntimeBinding(generation: 2, connectionID: "test"))
        XCTAssertTrue(current.composer(for: "chat").text.isEmpty)
        XCTAssertTrue(current["chat"].attachments.isEmpty)
        XCTAssertFalse(current["chat"].sending)
        current.composer(for: "chat").text = "second"
        old.finish(pending, error: "offline")
        XCTAssertNil(current["chat"].error)
        XCTAssertEqual(current.composer(for: "chat").text, "second")
    }

    func testSuccessRetainsNewEditsEvenWhenTheFinalTextMatches() async throws {
        let drafts = ThreadDrafts()
        drafts.composer(for: "chat").text = "again"
        drafts["chat"].attachments = [file()]
        drafts["chat"].reply = ReplyTarget(id: "a", text: "first", who: "Scout")
        let pending = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: true))

        let reopened = drafts.composer(for: "chat")
        reopened.text = "changed"
        reopened.text = "again"
        let added = file()
        drafts["chat"].attachments.append(added)
        drafts["chat"].reply = ReplyTarget(id: "b", text: "second", who: "Scout")
        drafts.finish(pending, error: nil)

        XCTAssertEqual(reopened.text, "again")
        XCTAssertEqual(drafts["chat"].attachments, [added])
        XCTAssertEqual(drafts["chat"].reply?.id, "b")
    }

    func testFailurePreservesTheDraftAndALateSuccessCannotClearTheRetry() async throws {
        let drafts = ThreadDrafts()
        let attachment = file()
        drafts["chat"].attachments = [attachment]
        drafts.composer(for: "chat").text = "first"
        let pending = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: false))
        drafts.composer(for: "chat").text = "edited"
        drafts.finish(pending, error: "offline")
        XCTAssertEqual(drafts["chat"].error, "offline")
        XCTAssertNil(drafts["other"].error)
        XCTAssertEqual(drafts["chat"].attachments, [attachment])

        let retry = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: false))
        drafts.finish(pending, error: nil)
        XCTAssertTrue(drafts["chat"].sending)
        XCTAssertNil(drafts["chat"].error)
        XCTAssertEqual(drafts.composer(for: "chat").text, "edited")
        XCTAssertEqual(drafts["chat"].attachments, [attachment])
        drafts.finish(retry, error: nil)
        XCTAssertTrue(drafts.composer(for: "chat").text.isEmpty)
    }
}
