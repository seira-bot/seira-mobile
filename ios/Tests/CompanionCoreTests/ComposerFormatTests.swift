import XCTest
@testable import CompanionCore

/// The cases of desktop's `composer-format.test.ts`. `«` and `»` mark the selection, `|` a caret.
final class ComposerFormatTests: XCTestCase {
    private func press(_ marked: String, _ format: ComposerFormat) -> String {
        let source = marked as NSString
        let caret = source.range(of: "|").location
        let text = ["«", "»", "|"].reduce(marked) { $0.replacingOccurrences(of: $1, with: "") }
        let start = caret != NSNotFound ? caret : source.range(of: "«").location
        let end = caret != NSNotFound ? caret : source.range(of: "»").location - 1
        return show(ComposerFormats.apply(text, start: start, end: end, format: format))
    }

    private func show(_ edit: ComposerFormatEdit) -> String {
        let text = NSMutableString(string: edit.text)
        guard edit.start != edit.end else {
            text.insert("|", at: edit.start)
            return text as String
        }
        text.insert("»", at: edit.end)
        text.insert("«", at: edit.start)
        return text as String
    }

    private func check(_ format: ComposerFormat, _ before: String, _ after: String, line: UInt = #line) {
        XCTAssertEqual(press(before, format), after, "\(format) on \(before)", line: line)
    }

    func testTheButtonsAreInDesktopsOrder() {
        XCTAssertEqual(ComposerFormat.allCases, [.bold, .italic, .code, .codeBlock, .quote, .list, .link])
    }

    func testOffsetsCountUTF16Units() {
        check(.bold, "👩‍👩‍👧 «héllo 👋🏽» ok", "👩‍👩‍👧 **«héllo 👋🏽»** ok")
        check(.list, "👋🏽\nt|wo", "👋🏽\n- t|wo")
        check(.link, "👋🏽 [👩‍👩‍👧](|)", "👋🏽 «👩‍👩‍👧»")
    }

    func testARangePastTheTextIsHeldInside() {
        let edit = ComposerFormats.apply("hi", start: 9, end: 12, format: .bold)
        XCTAssertEqual(edit, ComposerFormatEdit(text: "hi****", start: 4, end: 4))
    }

    func testEachFormatGoesOnAndASecondPressRemovesIt() {
        let cases: [(ComposerFormat, String, String)] = [
            (.bold, "a «big» dog", "a **«big»** dog"),
            (.bold, "hi |", "hi **|**"),
            (.italic, "a «big» dog", "a _«big»_ dog"),
            (.italic, "|", "_|_"),
            (.code, "run «ls» now", "run `«ls»` now"),
            (.code, "|", "`|`"),
            (.codeBlock, "«ls\ncd»", "```\n«ls\ncd»\n```"),
            (.codeBlock, "one\n«  two»\nthree", "one\n```\n«  two»\n```\nthree"),
            (.codeBlock, "|", "```\n|\n```"),
            (.quote, "«one\n\ntwo»\nthree", "> «one\n> \n> two»\nthree"),
            (.quote, "one\nt|wo", "one\n> t|wo"),
            (.quote, "|", "> |"),
            (.list, "«one\ntwo»\nthree", "- «one\n- two»\nthree"),
            (.list, "one\nt|wo", "one\n- t|wo"),
            (.list, "|", "- |"),
            (.list, "> o|ne", "> - o|ne"),
            (.link, "|", "[|]()"),
        ]
        for (format, before, after) in cases {
            check(format, before, after)
            check(format, after, before)
        }
    }

    func testSpacesAtTheEdgeOfTheSelectionStayOutsideTheMarks() {
        check(.bold, "a« big »dog", "a **«big»** dog")
        check(.italic, "a«  »b", "a  _|_b")
    }

    func testMarksInsideTheSelectionGoToo() {
        check(.bold, "a «**big**» dog", "a «big» dog")
    }

    func testBoldMarksAreNotItalicMarks() {
        check(.italic, "a **«big»** dog", "a **_«big»_** dog")
    }

    func testABackwardsSelectionWorks() {
        XCTAssertEqual("a `«dog»`", show(ComposerFormats.apply("a dog", start: 5, end: 2, format: .code)))
    }

    func testASecondPressAtTheEndOfWhatWasTypedBetweenTheMarksGoesOnAfterThem() {
        check(.bold, "a **word|**", "a **word**|")
        check(.italic, "_word|_ b", "_word_| b")
        check(.code, "`a` `ls|`", "`a` `ls`|")
        check(.bold, "x |**word**", "x **|****word**")
        check(.italic, "snake|_case", "snake_|__case")
        check(.italic, "snake_case _word|_", "snake_case _word_|")
        check(.italic, "_snake_case|_", "_snake_case_|")
        check(.italic, "a_b|_c", "a_b_|__c")
        check(.bold, "**open\nword|**", "**open\nword**|****")
    }

    func testACodeBlockGoesOnLinesOfItsOwnWhenTheSelectionIsInsideALine() {
        check(.codeBlock, "run «ls» now", "run \n```\n«ls»\n```\n now")
        check(.codeBlock, "run |now", "run \n```\n|\n```\nnow")
    }

    func testACodeBlockLeavesEmptyLinesBeforeTheSelectedTextOutside() {
        check(.codeBlock, "a«\n\n  ls\n»b", "a\n\n```\n«  ls»\n```\nb")
    }

    func testACodeBlockTakesALongerFenceAroundTextThatHasOne() {
        check(.codeBlock, "«```\nls\n``` x»", "````\n«```\nls\n``` x»\n````")
    }

    func testACodeBlockIsRemovedFromACaretAPartOfTheCodeOrTheFencesInTheSelection() {
        check(.codeBlock, "a\n```js\none\nt|wo\n```\nb", "a\none\nt|wo\nb")
        check(.codeBlock, "«```\none\n```»", "«one»")
    }

    func testASecondBlockStartsOnTheLineAfterAClosedOne() {
        check(.codeBlock, "```\nls\n```\n|", "```\nls\n```\n```\n|\n```")
        check(.codeBlock, "```\nls\n```\n|cd", "```\nls\n```\n```\n|\n```\ncd")
        check(.codeBlock, "```\nls\n```|", "ls|")
    }

    func testAnUnclosedFenceIsLeftAlone() {
        check(.codeBlock, "```\n«one»", "```\n```\n«one»\n```")
    }

    func testQuoteAndListLeaveTheLineAfterTheSelectionAloneWhenItEndsWithANewLine() {
        XCTAssertEqual("- one\ntwo", ComposerFormats.apply("one\ntwo", start: 0, end: 4, format: .list).text)
        XCTAssertEqual("> one\ntwo", ComposerFormats.apply("one\ntwo", start: 0, end: 4, format: .quote).text)
    }

    func testListMarksOnlyTheLinesWithoutAMarkSkipsEmptyLinesAndKeepsTheIndent() {
        check(.list, "«- one\n\n  two»", "«- one\n\n  - two»")
    }

    func testMarksThatTheSelectionStartsInsideOfGoToo() {
        check(.quote, "«> one\n> two»", "«one\ntwo»")
        check(.list, "«* one»", "«one»")
    }

    func testALinkPutsTheCaretWhereTheAddressGoesAndASecondPressGivesTheTextBack() {
        check(.link, "see «the docs» now", "see [the docs](|) now")
        check(.link, "see [the docs](|) now", "see «the docs» now")
    }

    func testASelectedAddressBecomesTheAddressWithTheCaretInTheText() {
        check(.link, "«https://example.com/a_(b)»", "[|](https://example.com/a_(b))")
        check(.link, "[|](https://example.com/a_(b))", "«https://example.com/a_(b)»")
    }

    func testALinkThatIsSelectedWholeGoesAndANewOneStartsRightAfterALink() {
        check(.link, "«[docs](https://example.com)»", "«docs»")
        check(.link, "[docs](https://example.com)|", "[docs](https://example.com)[|]()")
    }

    func testAnImageIsNotALink() {
        check(.link, "![a|b](c)", "![a[|]()b](c)")
    }

    func testALongMessageDoesNotRunOutOfStack() {
        let long = String(repeating: "word ", count: 40_000)
        for format in ComposerFormat.allCases {
            _ = ComposerFormats.apply("[\(long)\(long)](", start: 5, end: 9, format: format)
        }
        XCTAssertEqual(press("«[\(long)](https://example.com)»", .link), "«\(long)»")
    }
}
