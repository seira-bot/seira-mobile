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
        let pending = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: true, current: runtime))

        drafts.composer(for: "other").text = "other draft"
        let next = scope.drafts(for: runtime)
        let reopened = next.composer(for: "chat")
        XCTAssertTrue(first === reopened)
        XCTAssertTrue(drafts["chat"].sending)
        XCTAssertFalse(drafts["other"].sending)
        XCTAssertNil(next.beginSend(in: "chat", quoting: false, current: runtime))

        drafts.finish(pending, error: nil)
        XCTAssertFalse(drafts["chat"].sending)
        XCTAssertTrue(reopened.text.isEmpty)
        XCTAssertTrue(drafts["chat"].attachments.isEmpty)
        XCTAssertNil(drafts["chat"].reply)
        XCTAssertEqual(drafts.composer(for: "other").text, "other draft")
    }

    func testNewRuntimeDoesNotReusePendingDraftsOrAttachments() async throws {
        let scope = ThreadDraftScope()
        let runtime = RuntimeBinding(generation: 1, connectionID: "test")
        let old = scope.drafts(for: runtime)
        old.composer(for: "chat").text = "first"
        old["chat"].attachments = [file()]
        let pending = try XCTUnwrap(old.beginSend(in: "chat", quoting: false, current: runtime))
        let current = scope.drafts(for: RuntimeBinding(generation: 2, connectionID: "test"))
        XCTAssertTrue(current.composer(for: "chat").text.isEmpty)
        XCTAssertTrue(current["chat"].attachments.isEmpty)
        XCTAssertFalse(current["chat"].sending)
        current.composer(for: "chat").text = "second"
        old.finish(pending, error: "offline")
        XCTAssertNil(current["chat"].error)
        XCTAssertEqual(current.composer(for: "chat").text, "second")
    }

    func testOpenDraftRequiresBothTheOriginalPairingAndGeneration() async throws {
        let runtime = RuntimeBinding(generation: 1, connectionID: "first")
        let drafts = ThreadDrafts(runtime: runtime)
        let attachment = file()
        drafts.composer(for: "chat").text = "private draft"
        drafts["chat"].attachments = [attachment]
        for other in [
            RuntimeBinding(generation: 1, connectionID: "second"),
            RuntimeBinding(generation: 2, connectionID: "first"),
            RuntimeBinding(generation: 1, connectionID: nil)
        ] {
            XCTAssertNil(drafts.beginSend(in: "chat", quoting: false, current: other))
            XCTAssertFalse(drafts["chat"].sending)
        }
        XCTAssertEqual(drafts.composer(for: "chat").text, "private draft")
        XCTAssertEqual(drafts["chat"].attachments, [attachment])
        XCTAssertNotNil(drafts.beginSend(in: "chat", quoting: false, current: runtime))
    }

    func testSuccessRetainsNewEditsEvenWhenTheFinalTextMatches() async throws {
        let runtime = RuntimeBinding(generation: 1, connectionID: "test")
        let drafts = ThreadDrafts(runtime: runtime)
        drafts.composer(for: "chat").text = "again"
        drafts["chat"].attachments = [file()]
        drafts["chat"].reply = ReplyTarget(id: "a", text: "first", who: "Scout")
        let pending = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: true, current: runtime))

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
        let runtime = RuntimeBinding(generation: 1, connectionID: "test")
        let drafts = ThreadDrafts(runtime: runtime)
        let attachment = file()
        drafts["chat"].attachments = [attachment]
        drafts.composer(for: "chat").text = "first"
        let pending = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: false, current: runtime))
        drafts.composer(for: "chat").text = "edited"
        drafts.finish(pending, error: "offline")
        XCTAssertEqual(drafts["chat"].error, "offline")
        XCTAssertNil(drafts["other"].error)
        XCTAssertEqual(drafts["chat"].attachments, [attachment])

        let retry = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: false, current: runtime))
        drafts.finish(pending, error: nil)
        XCTAssertTrue(drafts["chat"].sending)
        XCTAssertNil(drafts["chat"].error)
        XCTAssertEqual(drafts.composer(for: "chat").text, "edited")
        XCTAssertEqual(drafts["chat"].attachments, [attachment])
        drafts.finish(retry, error: nil)
        XCTAssertTrue(drafts.composer(for: "chat").text.isEmpty)
    }

    func testACancelledUploadKeepsTheWholeDraftWithoutAnError() async throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).mp4")
        try Data([1]).write(to: url)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        let video = try AttachmentPolicy.readFile(at: url, name: "clip.mp4", mime: "video/mp4")
        let runtime = RuntimeBinding(generation: 1, connectionID: "test")
        let drafts = ThreadDrafts(runtime: runtime)
        drafts["chat"].attachments = [file()]
        let plain = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: false, current: runtime))
        XCTAssertNil(drafts["chat"].upload, "only a video shows its upload")
        drafts.finish(plain, error: "offline")

        drafts["chat"].attachments = [video]
        drafts.composer(for: "chat").text = "look"
        let submission = try XCTUnwrap(drafts.beginSend(in: "chat", quoting: false, current: runtime))
        XCTAssertNotNil(drafts["chat"].upload)
        XCTAssertTrue(drafts["chat"].upload === submission.upload)
        drafts.withdraw(submission)
        XCTAssertFalse(drafts["chat"].sending)
        XCTAssertNil(drafts["chat"].upload)
        XCTAssertNil(drafts["chat"].error)
        XCTAssertEqual(drafts["chat"].attachments, [video])
        XCTAssertEqual(drafts.composer(for: "chat").text, "look")
    }

    func testAThreadReplyStaysApartFromTheRoomDraftAndSurvivesARefusal() async throws {
        let runtime = RuntimeBinding(generation: 1, connectionID: "test")
        let drafts = ThreadDrafts(runtime: runtime)
        let key = ThreadDrafts.key(forRoot: "root", in: "room-thread")
        drafts.composer(for: "room-thread").text = "for everyone"
        drafts.composer(for: key).text = "in the thread"
        drafts[key].alsoInRoom = true
        XCTAssertTrue(drafts.composer(for: ThreadDrafts.key(forRoot: "other", in: "room-thread")).text.isEmpty)

        let refused = try XCTUnwrap(drafts.beginSend(in: key, quoting: false, current: runtime))
        drafts.finish(refused, error: "Not now.")
        XCTAssertEqual(drafts.composer(for: key).text, "in the thread")
        XCTAssertTrue(drafts[key].alsoInRoom)
        XCTAssertEqual(drafts[key].error, "Not now.")

        let sent = try XCTUnwrap(drafts.beginSend(in: key, quoting: false, current: runtime))
        drafts.finish(sent, error: nil)
        XCTAssertTrue(drafts.composer(for: key).text.isEmpty)
        XCTAssertFalse(drafts[key].alsoInRoom)
        XCTAssertEqual(drafts.composer(for: "room-thread").text, "for everyone")
    }
}
