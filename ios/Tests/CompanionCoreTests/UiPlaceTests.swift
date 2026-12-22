import Foundation
import XCTest
@testable import CompanionCore

final class UiPlaceTests: XCTestCase {
    private func message(_ extra: String) throws -> Message {
        let json = #"{"id":"m1","role":"bot","kind":"text","at":1,"text":"Settings → AI."\#(extra)}"#
        return try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    func testAPlaceKeepsItsIdAndItsText() throws {
        let line = try message(#","uiPlace":{"id":"page:ai"}"#)
        XCTAssertEqual(line.uiPlace, UiPlace(id: "page:ai"))
        XCTAssertEqual(line.kind, .text)
        XCTAssertEqual(line.text, "Settings → AI.")
        let again = try JSONDecoder().decode(Message.self, from: JSONEncoder().encode(line))
        XCTAssertEqual(again, line)
    }

    func testALineWithoutAPlaceHasNone() throws {
        XCTAssertNil(try message("").uiPlace)
        XCTAssertNil(try message(#","uiPlace":null"#).uiPlace)
    }

    func testAnUnreadablePlaceDoesNotLoseTheLine() throws {
        for raw in [#"{"id":7}"#, "{}", "true", #""page:ai""#] {
            let line = try message(#","uiPlace":\#(raw)"#)
            XCTAssertEqual(line.text, "Settings → AI.", raw)
            XCTAssertEqual(line.uiPlace?.id, "", raw)
        }
    }
}
