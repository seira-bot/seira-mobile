import Foundation
import XCTest
@testable import CompanionCore

/// Shapes follow the server's answered asks contract; they are written by hand, not captured.
final class AnsweredAsksTests: XCTestCase {
    private func items(_ name: String) throws -> [AnsweredAsk] {
        let url = try XCTUnwrap(Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures")
            ?? Bundle.module.url(forResource: name, withExtension: "json"))
        return try JSONDecoder().decode(AnsweredAsksResponse.self, from: Data(contentsOf: url)).items
    }

    func testReadsAnswersInTheServersOrder() throws {
        let items = try items("needs-you-answered")

        XCTAssertEqual(items.map(\.id), ["m_3", "m_2", "m_1"])
        XCTAssertEqual(items[0].tool, "Bash")
        XCTAssertEqual(items[0].answer, "deny")
        XCTAssertNil(items[0].answeredBy?.name)
        XCTAssertEqual(items[1].text, "CSV")
        XCTAssertEqual(items[1].answeredBy?.name, "Atlas")
        XCTAssertNil(items[2].tool)
    }

    func testReadsAnEmptyList() throws {
        XCTAssertEqual(try items("needs-you-answered-empty"), [])
    }
}
