import CompanionCore
import UIKit
import XCTest
@testable import SeiraCompanion

/// The Copy button of a code block in a bot reply.
@MainActor
final class CodeCopyTests: XCTestCase {
    private let reply = "Run this first.\n\n```sh\nnpm install\nnpm test\n```\n\nThen this.\n\n```\n  indented\n    deeper\n\nafter a gap\n```\n"

    private func codeBlocks(_ source: String, streaming: Bool = false) -> [String] {
        Markdown.blocks(source, streaming: streaming).compactMap {
            if case let .code(_, text) = $0 { return text }
            return nil
        }
    }

    func testEachBlockHoldsOnlyItsOwnTextWithoutFences() {
        XCTAssertEqual(codeBlocks(reply), ["npm install\nnpm test", "  indented\n    deeper\n\nafter a gap"])
    }

    func testTheRealPasteboardHoldsTheExactBlockAndTheWholeMessageCopyIsUnchanged() {
        let blocks = codeBlocks(reply)
        PlatformBridge.copyToPasteboard(blocks[1])
        XCTAssertEqual(UIPasteboard.general.string, blocks[1])
        PlatformBridge.copyToPasteboard(reply)
        XCTAssertEqual(UIPasteboard.general.string, reply)
    }

    func testTheButtonIsOfferedOnSettledBlocksOnly() {
        XCTAssertEqual(codeBlocks("Intro.\n\n```sh\nnpm inst", streaming: true), ["npm inst"])
        XCTAssertEqual(codeBlocks("Intro.\n\n```sh\nnpm inst\n```\n", streaming: false), ["npm inst"])
    }

    func testCopiedBelongsToTheCopiedText() {
        var state = CodeCopyState()
        XCTAssertFalse(state.isCopied(for: "old"))
        state.didCopy("old")
        XCTAssertTrue(state.isCopied(for: "old"))
        XCTAssertFalse(state.isCopied(for: "new"), "a changed block is back to Copy")
        XCTAssertTrue(state.isCopied(for: "old"))
    }

    func testTheLatestTapRestartsTheInterval() {
        var state = CodeCopyState()
        state.didCopy("a")
        let first = state.generation
        state.didCopy("a")
        let second = state.generation
        XCTAssertNotEqual(first, second)
        state.expire(generation: first)
        XCTAssertTrue(state.isCopied(for: "a"))
        state.expire(generation: second)
        XCTAssertFalse(state.isCopied(for: "a"))
    }

    func testEachBlockHasItsOwnState() {
        var first = CodeCopyState()
        let second = CodeCopyState()
        first.didCopy("a")
        XCTAssertTrue(first.isCopied(for: "a"))
        XCTAssertFalse(second.isCopied(for: "a"))
    }

    func testTheIntervalIsTwoSecondsAndTheTargetIsAtLeast44Points() {
        XCTAssertEqual(CodeCopyState.visibleFor, .seconds(2))
        XCTAssertGreaterThanOrEqual(CodeCopyButton.minTouchSize, 44)
        XCTAssertEqual(CodeCopyButton.identifier, "code-copy")
    }
}
