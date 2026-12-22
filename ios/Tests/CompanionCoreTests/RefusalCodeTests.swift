import Foundation
import XCTest
@testable import CompanionCore

final class RefusalCodeTests: XCTestCase {
    func testRefusalShowsOnlyValidTopLevelCodesOnce() throws {
        let response = try XCTUnwrap(HTTPURLResponse(
            url: URL(string: "https://example.com")!, statusCode: 403, httpVersion: nil, headerFields: nil
        ))
        let cases = [
            (#"{"error":"Denied","errorCode":"SEI-AUTH-101"}"#, "Denied (SEI-AUTH-101)"),
            (#"{"error":"Denied"}"#, "Denied"),
            (#"{"error":"Denied","errorCode":"SEI-auth-101"}"#, "Denied"),
            (#"{"error":"Denied","errorCode":"SEI-AUTH-600"}"#, "Denied"),
            (#"{"error":"Denied","errorCode":"SEI-AUTH-101\n"}"#, "Denied"),
            (#"{"error":"Denied","errorCode":{}}"#, "Denied"),
            (#"{"error":"Denied SEI-AUTH-101","errorCode":"SEI-AUTH-101"}"#, "Denied SEI-AUTH-101"),
            (#"{"error":{"code":"SEI-DATA-500","message":"Denied"}}"#, "Denied"),
            (#"{"error":{"code":"busy","message":"Denied"},"errorCode":"SEI-DATA-599"}"#, "Denied (SEI-DATA-599)"),
        ]
        for (body, expected) in cases {
            XCTAssertThrowsError(try CompanionClient.check(response, Data(body.utf8))) { error in
                guard case APIError.status(_, let message) = error else { return XCTFail(body) }
                XCTAssertEqual(message, expected, body)
            }
        }
    }

    func testACapturedServerRefusalShowsItsCode() throws {
        let response = try XCTUnwrap(HTTPURLResponse(
            url: URL(string: "https://example.com")!, statusCode: 401, httpVersion: nil, headerFields: nil
        ))
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "pair-code-wrong", withExtension: "json", subdirectory: "Fixtures")
                ?? Bundle.module.url(forResource: "pair-code-wrong", withExtension: "json")
        )
        XCTAssertThrowsError(try CompanionClient.check(response, Data(contentsOf: url))) { error in
            guard case APIError.status(_, let message) = error else { return XCTFail("not a status error") }
            XCTAssertEqual(message, "pairing code is wrong or has expired; create a new one on the server (SEI-AUTH-101)")
        }
    }

    func testAnErrorCodeAfterTheAdminScopeSentenceStillHidesTheBoard() {
        let error = APIError.status(code: 403, message: "forbidden: this session lacks the admin scope (SEI-AUTH-299)")
        XCTAssertEqual(BoardAnswer(error: error), .unavailable)
    }
}
