import Foundation
import XCTest
@testable import CompanionCore

/// `task-suggestions.json` is a capture from the computer (seira `capture-companion-fixtures.mjs`).
final class TaskSuggestionsTests: XCTestCase {
    private func fixture() throws -> [String: Any] {
        guard let url = Bundle.module.url(forResource: "task-suggestions", withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: "task-suggestions", withExtension: "json")
        else { throw CocoaError(.fileNoSuchFile) }
        return try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any] ?? [:]
    }

    private func decode(_ value: Any?) throws -> Message {
        let one = try XCTUnwrap(value)
        return try JSONDecoder().decode(Message.self, from: JSONSerialization.data(withJSONObject: one))
    }

    private func answer(_ name: String) throws -> Message {
        let entry = try XCTUnwrap(try fixture()[name] as? [String: Any], name)
        let body = try XCTUnwrap(entry["body"] as? [String: Any], name)
        return try decode(body["message"])
    }

    func testTheCapturedCardReadsAsThreeOpenTasks() throws {
        let card = try XCTUnwrap(TaskSuggestions.card(try decode(try fixture()["card"])))
        XCTAssertEqual(card.intro, "Hi, good morning! Tasks I could help with:")
        XCTAssertEqual(card.suggestions.map(\.id), ["s1", "s2", "s3"])
        XCTAssertEqual(card.suggestions.map(\.icon), ["document", "calendar", "mail"])
        XCTAssertEqual(Set(card.suggestions.map(\.state)), [.open])
        XCTAssertNil(card.suggestions[1].description)
    }

    func testEachCapturedAnswerCarriesTheNewState() throws {
        XCTAssertEqual(TaskSuggestions.card(try answer("hide"))?.suggestions.first?.state, .hidden)
        XCTAssertEqual(TaskSuggestions.card(try answer("show"))?.suggestions.first?.state, .open)
        XCTAssertEqual(TaskSuggestions.card(try answer("start"))?.suggestions.first?.state, .started)
        XCTAssertEqual(TaskSuggestions.card(try answer("startAgain"))?.suggestions.first?.state, .started)
    }

    func testABadEntryIsDroppedAndTheRestStillShows() throws {
        let json = """
        {"suggestions": [
          {"id": "s1", "title": "Plan the week", "icon": "rocket", "state": "open"},
          {"id": "s2", "title": "\(String(repeating: "x", count: 81))", "state": "open"},
          {"id": "s3", "title": "Sort mail", "state": "later"},
          {"id": "s1", "title": "Twice", "state": "open"},
          {"title": "No id", "state": "open"},
          7
        ]}
        """
        let card = try JSONDecoder().decode(TaskSuggestionsCard.self, from: Data(json.utf8))
        XCTAssertEqual(card.suggestions.map(\.title), ["Plan the week"])
        XCTAssertEqual(card.suggestions.first?.icon, "idea")
        XCTAssertNil(card.intro)
    }

    func testAUserLineGivesNoCard() throws {
        var line = try decode(try fixture()["card"])
        line.role = .user
        XCTAssertNil(TaskSuggestions.card(line))
    }

    func testAtMostFiveEntriesAreKept() throws {
        let entries = (0..<8).map { #"{"id": "s\#($0)", "title": "Task \#($0)", "state": "open"}"# }.joined(separator: ",")
        let card = try JSONDecoder().decode(TaskSuggestionsCard.self, from: Data(#"{"suggestions": [\#(entries)]}"#.utf8))
        XCTAssertEqual(card.suggestions.count, TaskSuggestions.max)
    }
}
