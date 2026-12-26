import XCTest
@testable import CompanionCore

final class MarkdownSpoilersTests: XCTestCase {
    private func parsed(_ source: String) throws -> AttributedString {
        try AttributedString(
            markdown: MarkdownSpoilers.mark(source),
            options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        )
    }

    private func shown(_ source: String, revealed: Bool = false) throws -> String {
        let out = MarkdownSpoilers.render(
            try parsed(source), scope: "0", revealLabel: "[reveal]", hideLabel: "[hide]"
        ) { _ in revealed }
        return String(out.characters)
    }

    func testASpoilerHidesItsWordsUntilRevealed() throws {
        XCTAssertEqual(try shown("It was ~~the **butler**~~."), "It was [reveal].")
        XCTAssertEqual(try shown("It was ~~the **butler**~~.", revealed: true), "It was the butler [hide].")
    }

    func testALoneTildeStaysPlain() throws {
        XCTAssertEqual(try shown("77~82 and 90~95"), "77~82 and 90~95")
        XCTAssertFalse(try parsed("77~82 and 90~95").runs.contains {
            $0.inlinePresentationIntent?.contains(.strikethrough) == true
        })
    }

    func testAnUnclosedDoubleTildeStaysLiteralWhileAReplyStreams() throws {
        XCTAssertEqual(try shown("the answer is ~~for"), "the answer is ~~for")
        XCTAssertEqual(try shown("the answer is ~~forty~"), "the answer is ~~forty~")
    }

    func testDoubleTildesInCodeAreUnchanged() throws {
        XCTAssertEqual(MarkdownSpoilers.mark("`~~a~~`"), "`~~a~~`")
        XCTAssertEqual(try shown("`~~a~~`"), "~~a~~")
    }

    func testLinkDestinationsAreUnchanged() {
        XCTAssertEqual(
            MarkdownSpoilers.mark("[a](https://example.com/~~b~~) <https://example.com/~c>"),
            "[a](https://example.com/~~b~~) <https://example.com/~c>"
        )
    }

    func testDoubleTildesInAPlainAddressOrPathDoNotEndASpoiler() throws {
        for address in ["https://example.com/~~b", "/tmp/~~a/b.txt"] {
            let source = MarkdownAutolinks.rewrite("~~see \(address) end~~")
            XCTAssertEqual(try shown(source), "[reveal]", address)
            XCTAssertEqual(try shown(source, revealed: true), "see \(address) end [hide]")
        }
    }

    func testTextRightAfterASpoilerThatEndsInAnAddressDoesNotRevealIt() throws {
        for source in ["~~secret https://example.com/a~~(note)", "~~secret /tmp/a~~/b.txt"] {
            let text = try shown(MarkdownAutolinks.rewrite(source))
            XCTAssertTrue(text.hasPrefix("[reveal]"), text)
            XCTAssertFalse(text.contains("secret"), text)
        }
    }

    func testADoubleTildeInCodeOrALinkAddressDoesNotStandInForTheCloser() throws {
        for tail in ["`x~~`", "[x](http://a/~~b)", "<http://a/b~~>"] {
            let text = try shown(MarkdownAutolinks.rewrite("~~secret https://example.com/a~~(note) \(tail)"))
            XCTAssertFalse(text.contains("secret"), text)
        }
    }

    func testACloserOutsideEmphasisDoesNotUncoverASpoilerInsideIt() throws {
        for mark in ["*", "**", "_"] {
            let source = "\(mark)~~secret https://example.com/a~~(note) y\(mark) x~~"
            let text = try shown(MarkdownAutolinks.rewrite(source))
            XCTAssertFalse(text.contains("secret"), text)
        }
    }

    func testAParenthesisInAnAngleDestinationDoesNotEndTheAddress() throws {
        XCTAssertEqual(try shown("~~see [x](<http://a/)~~b>) end~~"), "[reveal]")
    }

    func testEachSpoilerHasItsOwnKeyAndTheKeySurvivesItsLink() throws {
        let keys = MarkdownSpoilers.keys(in: try parsed("~~a b~~ and ~~a b~~"), scope: "2")
        XCTAssertEqual(keys, ["2:0:a b", "2:1:a b"])
        let url = try XCTUnwrap(MarkdownSpoilers.url(for: keys[0]))
        XCTAssertEqual(MarkdownSpoilers.key(from: url), keys[0])
        XCTAssertNil(MarkdownSpoilers.key(from: try XCTUnwrap(URL(string: "https://example.com"))))
    }
}
