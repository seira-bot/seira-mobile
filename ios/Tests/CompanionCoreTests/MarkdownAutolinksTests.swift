import Foundation
import XCTest
@testable import CompanionCore

/// The port of `android/core/.../MarkdownAutolinksTest.kt`. Path cases come from `linkPlainPaths`.
final class MarkdownAutolinksTests: XCTestCase {
    private func targets(_ markdown: String) -> [String] {
        MarkdownAutolinks.scan(markdown).map(\.target)
    }

    // MARK: Paths (shared cases)

    func testLinksPosixWindowsAndUncPathsInProseKeepingSpelling() {
        XCTAssertEqual(targets("I saved it to /Users/me/reports/q3.md, take a look."), ["/Users/me/reports/q3.md"])
        XCTAssertEqual(
            targets(#"Written to C:\Users\me\.seira\report.md."#),
            [#"C:\Users\me\.seira\report.md"#]
        )
        XCTAssertEqual(
            targets(#"It's on \\fileserver\team\plans\roadmap.docx now."#),
            [#"\\fileserver\team\plans\roadmap.docx"#]
        )
    }

    func testLinksAPathInBackticksSpacesAndFoldersIncluded() {
        XCTAssertEqual(
            targets("Open `/Users/me/My Reports/q3 final.md`."),
            ["/Users/me/My Reports/q3 final.md"]
        )
        XCTAssertEqual(
            targets("See `" + #"\\fileserver\team\plans"# + "`"),
            [#"\\fileserver\team\plans"#]
        )
        XCTAssertEqual(targets("Run `npm test` in `src`."), [])
    }

    func testReadsAPosixPathsMarkdownEscapesAsEscapes() {
        XCTAssertEqual(targets(#"Saved /tmp/out/my\_notes.md"#), ["/tmp/out/my_notes.md"])
    }

    func testLeavesProseCodeBlocksAndExistingLinksAlone() {
        XCTAssertEqual(targets("Use and/or, see 1/2.5 or /etc alone."), [])
        XCTAssertEqual(targets("```\ncat /Users/me/notes.md\n```"), [])
        XCTAssertEqual(targets("[the report](/Users/me/report.md)"), [])
        XCTAssertEqual(targets("[see /Users/me/report.md](https://example.com/a)"), [])
    }

    func testLinksAWindowsPathInBackticksWithATrailingBackslashOrNone() {
        func code(_ path: String) -> [String] { targets("`\(path)`") }
        XCTAssertEqual(code(#"C:\Users\me\My Reports\q3 final.md"#), [#"C:\Users\me\My Reports\q3 final.md"#])
        XCTAssertEqual(code(#"C:\Users\me\"#), [#"C:\Users\me\"#])
        XCTAssertEqual(code(#"C:\"#), [])
        XCTAssertEqual(code(#"C:\a\\b"#), [])
    }

    func testAnswersAnAttackStringInUnder500Ms() {
        let attacks = [
            #"A:\"# + String(repeating: #"\["#, count: 30_000),
            #"A:\x"# + String(repeating: #"\x"#, count: 30_000) + #"\\"#,
            #"A:\"# + String(repeating: #"a\"#, count: 30_000) + #"\\"#,
        ]
        for attack in attacks {
            let started = Date()
            _ = targets("`\(attack)`")
            XCTAssertLessThan(Date().timeIntervalSince(started), 0.5)
        }
    }

    // MARK: Web addresses

    func testLinksAPlainWebAddressAndKeepsTrailingPunctuationOut() {
        XCTAssertEqual(targets("See https://example.com/docs for more."), ["https://example.com/docs"])
        XCTAssertEqual(targets("Open https://example.com/docs."), ["https://example.com/docs"])
        XCTAssertEqual(targets("Is it https://example.com/a?b=1?"), ["https://example.com/a?b=1"])
        XCTAssertEqual(targets("Go to http://example.com, then stop."), ["http://example.com"])
        XCTAssertEqual(targets("**https://example.com/a**"), ["https://example.com/a"])
        XCTAssertEqual(targets("Done: https://example.com/a; next."), ["https://example.com/a"])
    }

    func testBalancesParenthesesAtTheEndOfAnAddress() {
        XCTAssertEqual(targets("See https://example.com/a_(b)."), ["https://example.com/a_(b)"])
        XCTAssertEqual(targets("(see https://example.com/a)"), ["https://example.com/a"])
        XCTAssertEqual(
            targets("https://en.wikipedia.org/wiki/Foo_(bar)"),
            ["https://en.wikipedia.org/wiki/Foo_(bar)"]
        )
    }

    func testTrimsALongRunOfClosingParenthesesQuickly() {
        let started = Date()
        let found = targets("See https://example.com/a" + String(repeating: ")", count: 20_000))
        XCTAssertEqual(found, ["https://example.com/a"])
        XCTAssertLessThan(Date().timeIntervalSince(started), 0.5)
    }

    func testStartsAnAddressOnlyAfterABoundary() {
        XCTAssertEqual(targets("xhttps://example.com"), [])
        XCTAssertEqual(targets("see ftp://example.com"), [])
        XCTAssertEqual(targets("see https://localhost/a"), [])
        XCTAssertEqual(targets("see https://exa_mple.com/a"), [])
        XCTAssertEqual(targets("(https://example.com)"), ["https://example.com"])
    }

    func testLeavesAddressesInCodeLinksAndAngleAutolinksAlone() {
        XCTAssertEqual(targets("Run `curl https://example.com/a` now."), [])
        XCTAssertEqual(targets("```\ncurl https://example.com/a\n```"), [])
        XCTAssertEqual(targets("[docs](https://example.com/a)"), [])
        XCTAssertEqual(targets("[https://example.com/a](https://example.com/b)"), [])
        XCTAssertEqual(targets("<https://example.com/a>"), [])
        XCTAssertEqual(targets("![chart](https://example.com/a.png)"), [])
    }

    func testDoesNotLinkAFilePathInsideAnAddress() {
        XCTAssertEqual(
            targets("See https://example.com/docs/guide.md for more."),
            ["https://example.com/docs/guide.md"]
        )
    }

    func testLinksAddressesAndPathsInOneSentence() {
        XCTAssertEqual(
            targets("Read https://example.com/a and /tmp/out/r.md."),
            ["https://example.com/a", "/tmp/out/r.md"]
        )
    }

    // MARK: Rewrite

    func testRewritesEachMatchAsAnExplicitLink() {
        XCTAssertEqual(
            MarkdownAutolinks.rewrite("See https://example.com/a."),
            "See [https://example.com/a](https://example.com/a)."
        )
        XCTAssertEqual(
            MarkdownAutolinks.rewrite("Open `/Users/me/My Reports/q3.md`"),
            "Open [`/Users/me/My Reports/q3.md`](file:///Users/me/My%20Reports/q3.md)"
        )
        XCTAssertEqual(
            MarkdownAutolinks.rewrite(#"Saved C:\Users\me\r.md"#),
            #"Saved [C:\\Users\\me\\r.md](C%3A%5CUsers%5Cme%5Cr.md)"#
        )
    }

    func testEncodesCharactersAURLParserRejects() {
        XCTAssertEqual(MarkdownAutolinks.encodeWeb("https://example.com/a b|c"), "https://example.com/a%20b%7Cc")
        XCTAssertEqual(MarkdownAutolinks.encodeWeb("https://example.com/100%"), "https://example.com/100%25")
        XCTAssertEqual(MarkdownAutolinks.encodeWeb("https://example.com/a%20b"), "https://example.com/a%20b")
        XCTAssertEqual(MarkdownAutolinks.encodeWeb("https://example.com/a_(b)"), "https://example.com/a_%28b%29")
    }

    func testLeavesAnUnfinishedLinkAndTheTextAfterItAlone() {
        let source = "[docs](https://exam and https://example.com/a"
        XCTAssertEqual(MarkdownAutolinks.rewrite(source), source)
    }

    func testWalksALongRunOfOpeningBracketsOnce() {
        let started = Date()
        let source = String(repeating: "[", count: 90_000) + " see https://example.com/a"
        XCTAssertEqual(targets(source), ["https://example.com/a"])
        XCTAssertLessThan(Date().timeIntervalSince(started), 0.5)
    }

    func testDoesNotStartAPosixPathAfterAPlusOrAnEscapedStar() {
        XCTAssertEqual(targets("x+/a/b.md"), [])
        XCTAssertEqual(targets(#"\*/a/b.md"#), [])
        XCTAssertEqual(targets("(/a/b.md)"), ["/a/b.md"])
    }

    func testKeepsABackslashFromBreakingTheLabel() {
        XCTAssertEqual(
            MarkdownAutolinks.rewrite(#"https://e.com/a\]b"#),
            #"[https://e.com/a\]b](https://e.com/a%5C%5Db)"#
        )
        XCTAssertEqual(
            MarkdownAutolinks.rewrite(#"https://e.com/a\"#),
            #"[https://e.com/a\\](https://e.com/a%5C)"#
        )
    }

    func testEscapesAnAmpersandInAWindowsLabel() {
        let rewritten = MarkdownAutolinks.rewrite(#"See C:\a\&copy;.md"#)
        XCTAssertTrue(rewritten.hasPrefix(#"See [C:\\a\\\&copy;.md]("#), rewritten)
    }

    func testDoesNotTreatAWindowsPathAsAnAngleAutolink() {
        XCTAssertEqual(targets(#"<C:\Users\me\r.md>"#), [#"C:\Users\me\r.md"#])
        XCTAssertEqual(targets("<https://example.com/a>"), [])
    }

    func testLeavesAMatchAfterAnExclamationMarkAsText() {
        XCTAssertEqual(targets("Done!/a/b.md"), [])
        XCTAssertEqual(targets("Done!`/a/b.md`"), [])
    }

    func testGivesNoLinkToAPathWithAControlCharacter() {
        XCTAssertEqual(targets("`/a/b\tc.md`"), [])
        XCTAssertEqual(targets("`/a/b\u{0}c.md`"), [])
    }

    // MARK: Tapping

    func testATappedPathOpensThroughTheDesktopFileFlow() throws {
        let cases: [(String, String)] = [
            ("Saved to /Users/me/reports/q3.md, done.", "/Users/me/reports/q3.md"),
            (#"Saved to C:\Users\me\.seira\report.md."#, #"C:\Users\me\.seira\report.md"#),
            (#"On \\fileserver\team\plans\roadmap.docx now"#, #"\\fileserver\team\plans\roadmap.docx"#),
            ("Open `/Users/me/My Reports/q3 final.md`.", "/Users/me/My Reports/q3 final.md"),
            ("Open `/Users/me/100%/a#b?c.md`.", "/Users/me/100%/a#b?c.md"),
        ]
        for (source, path) in cases {
            let match = try XCTUnwrap(MarkdownAutolinks.scan(source).first, source)
            XCTAssertEqual(match.target, path, source)
            let destination = try XCTUnwrap(MarkdownAutolinks.destination(for: match), source)
            let url = try XCTUnwrap(URL(string: destination), source)
            XCTAssertEqual(LocalMessageLink.resolve(url), .desktopFile(path: path), source)
        }
    }

    func testATappedAddressOpensInTheSystem() throws {
        let match = try XCTUnwrap(MarkdownAutolinks.scan("See https://example.com/a_(b).").first)
        let destination = try XCTUnwrap(MarkdownAutolinks.destination(for: match))
        let url = try XCTUnwrap(URL(string: destination))
        guard case let .web(opened)? = LocalMessageLink.resolve(url) else {
            return XCTFail("The address did not resolve as a web link.")
        }
        XCTAssertEqual(opened.host, "example.com")
    }

    func testTheRewrittenSourceStillReadsAsTheSameWords() throws {
        let source = #"Read https://example.com/docs and C:\Users\me\r.md or `/tmp/out/r.md` now"#
        let attributed = try AttributedString(
            markdown: MarkdownAutolinks.rewrite(source),
            options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        )
        XCTAssertEqual(String(attributed.characters), source.replacingOccurrences(of: "`", with: ""))
        XCTAssertEqual(attributed.runs.filter { $0.link != nil }.count, 3)
    }

    // MARK: Slack link markup (seira markdown-slack-links)

    func testLinksASlackLabelToItsAddress() {
        XCTAssertEqual(MarkdownAutolinks.rewrite("See <https://example.com/docs|docs> now."), "See [docs](https://example.com/docs) now.")
        XCTAssertEqual(
            MarkdownAutolinks.rewrite("See <https://example.com/docs?a=1&b=2|the full docs> now."),
            "See [the full docs](https://example.com/docs?a=1&b=2) now."
        )
    }

    func testLinksTwoSlackMarkupsInOneLine() {
        XCTAssertEqual(
            MarkdownAutolinks.rewrite("<https://a.example|one> and <https://b.example|two words>"),
            "[one](https://a.example) and [two words](https://b.example)"
        )
    }

    func testLeavesASlackLabelWithABacktickAsTyped() {
        for source in ["<https://a.example|``>", "<https://a.example|run `it`>"] {
            XCTAssertEqual(MarkdownAutolinks.rewrite(source), source)
        }
    }

    func testShowsASlackLabelAsPlainText() {
        XCTAssertEqual(MarkdownAutolinks.rewrite("<https://a.example|*not bold*>"), "[\\*not bold\\*](https://a.example)")
        XCTAssertEqual(MarkdownAutolinks.rewrite("<https://a.example| a [b] >"), "[a \\[b\\]](https://a.example)")
    }

    func testLeavesOtherAngleMarkupAsItWas() {
        for text in [
            "See <https://example.com> now.",
            "Bad <javascript:alert(1)|click me>",
            "Bad <ftp://example.com|files>",
            "Open <https://example.com|> now",
            "Open <https://example.com|   > now",
            "Open <https://example.com|two\nlines>",
            "Inline `<https://example.com|x y>` code",
            "<https://example.com|<b>x</b>>",
        ] {
            XCTAssertTrue(MarkdownAutolinks.scan(text).allSatisfy { $0.label == nil }, text)
        }
    }
}

