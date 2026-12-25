import CompanionCore
import SwiftUI
import UIKit
import XCTest
@testable import SeiraCompanion

/// The format buttons act on the selection of the real field that SwiftUI builds for the message box.
@MainActor
final class ComposerFormatRowTests: XCTestCase {
    private final class Draft: ObservableObject {
        @Published var text: String
        init(_ text: String) { self.text = text }
    }

    private struct Box: View {
        @ObservedObject var draft: Draft
        let selection: ComposerSelection

        var body: some View {
            TextField("Message", text: $draft.text, axis: .vertical)
                .lineLimit(1...5)
                .padding(.vertical, 10)
                .background(ComposerSelectionProbe(selection: selection))
        }
    }

    func testAPressFormatsTheSelectionAndASecondPressRemovesIt() throws {
        try withField("make it bold") { draft, selection, field in
            field.selectedRange = NSRange(location: 8, length: 4)

            press(.bold, draft, selection)
            XCTAssertEqual(draft.text, "make it **bold**")
            XCTAssertEqual(field.text, "make it **bold**")
            XCTAssertEqual(field.selectedRange, NSRange(location: 10, length: 4))
            XCTAssertTrue(field.isFirstResponder)

            press(.bold, draft, selection)
            XCTAssertEqual(draft.text, "make it bold")
            XCTAssertEqual(field.text, "make it bold")
            XCTAssertEqual(field.selectedRange, NSRange(location: 8, length: 4))
            XCTAssertTrue(field.isFirstResponder)
        }
    }

    func testTypingGoesOnBetweenTheMarks() throws {
        try withField("🙂 ") { draft, selection, field in
            field.selectedRange = NSRange(location: 3, length: 0)
            press(.code, draft, selection)
            field.insertText("x")
            settle()
            XCTAssertEqual(draft.text, "🙂 `x`")
        }
    }

    func testAnEmptyBoxTakesEveryFormat() throws {
        // Focus loads the system keyboard even with an empty `inputView`, and these checks do not need focus.
        try withField("", focused: false) { draft, selection, field in
            for format in ComposerFormat.allCases {
                draft.text = ""
                settle()
                XCTAssertEqual(field.text, "", format.rawValue)
                let expected = ComposerFormats.apply("", start: 0, end: 0, format: format)
                press(format, draft, selection)
                XCTAssertEqual(draft.text, expected.text, format.rawValue)
                XCTAssertEqual(field.selectedRange.location, expected.start, format.rawValue)
            }
        }
    }

    func testWithoutAFieldTheFormatGoesAtTheEnd() {
        XCTAssertEqual(ComposerSelection().apply(.italic, draft: "one "), "one __")
    }

    private func press(_ format: ComposerFormat, _ draft: Draft, _ selection: ComposerSelection) {
        draft.text = selection.apply(format, draft: draft.text)
        settle()
    }

    private func settle() {
        RunLoop.main.run(until: Date().addingTimeInterval(0.1))
    }

    private func withField(
        _ text: String, focused: Bool = true, body: (Draft, ComposerSelection, UITextView) throws -> Void
    ) throws {
        let draft = Draft(text)
        let selection = ComposerSelection()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 320, height: 200)
        window.rootViewController = UIHostingController(rootView: Box(draft: draft, selection: selection))
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        window.layoutIfNeeded()

        let deadline = Date().addingTimeInterval(5)
        while selection.field == nil, Date() < deadline { settle() }
        let field = try XCTUnwrap(selection.field, "found no text view behind the SwiftUI field")
        if focused {
            // The software keyboard takes many seconds to load on a slow simulator, and no test here needs it.
            field.inputView = UIView()
            XCTAssertTrue(field.becomeFirstResponder())
            settle()
        }
        try body(draft, selection, field)
    }
}
