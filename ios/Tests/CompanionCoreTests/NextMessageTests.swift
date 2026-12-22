import Foundation
import XCTest
@testable import CompanionCore

final class NextMessageTests: XCTestCase {
    private func message(_ json: String) throws -> Message {
        try JSONDecoder().decode(Message.self, from: Data(json.utf8))
    }

    private var withChips: Message {
        get throws {
            try message(#"{"id":"b","at":1,"role":"bot","kind":"text","text":"Done.","suggestedReplies":[{"title":"Yes","prompt":"Yes, send it."},{"title":"Later","prompt":"Not now."}]}"#)
        }
    }

    func testOffersThePromptsOfTheBotsLastTextLineEvenWithActivityAfterIt() throws {
        let activity = try message(#"{"id":"a","at":2,"role":"bot","kind":"activity"}"#)
        XCTAssertEqual(NextMessage.choices([try withChips, activity], busy: false), ["Yes, send it.", "Not now."])
    }

    func testOffersNothingWhileBusyAfterThePersonsLineOrWithoutChips() throws {
        let user = try message(#"{"id":"u","at":3,"role":"user","kind":"text","text":"hi"}"#)
        let plain = try message(#"{"id":"p","at":1,"role":"bot","kind":"text","text":"Done."}"#)
        XCTAssertEqual(NextMessage.choices([try withChips], busy: true), [])
        XCTAssertEqual(NextMessage.choices([try withChips, user], busy: false), [])
        XCTAssertEqual(NextMessage.choices([plain], busy: false), [])
        XCTAssertEqual(NextMessage.choices([], busy: false), [])
    }

    func testASpaceInTheEmptyFieldTakesTheFirstChoiceAndNothingElseDoes() {
        let choices = ["Yes, send it.", "Not now."]
        XCTAssertEqual(NextMessage.spaceFills(previous: "", next: " ", choices: choices), "Yes, send it.")
        XCTAssertNil(NextMessage.spaceFills(previous: "", next: "a", choices: choices))
        XCTAssertNil(NextMessage.spaceFills(previous: "Yes", next: "Yes ", choices: choices))
        XCTAssertNil(NextMessage.spaceFills(previous: "", next: " ", choices: []))
    }
}
