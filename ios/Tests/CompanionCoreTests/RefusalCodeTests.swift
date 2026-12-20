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
}
