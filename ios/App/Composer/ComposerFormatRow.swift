import CompanionCore
import SwiftUI
import UIKit

/// The format buttons over the message box. They scroll sideways where all seven do not fit.
struct ComposerFormatRow: View {
    let enabled: Bool
    let onFormat: (ComposerFormat) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 0) {
                ForEach(ComposerFormat.allCases, id: \.self) { format in
                    Button {
                        Haptics.selection()
                        onFormat(format)
                    } label: {
                        Image(systemName: format.systemImage)
                            .font(.system(size: 16, weight: .medium))
                            .foregroundStyle(Color.seiraInk2)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(format.title)
                    .accessibilityIdentifier("composer-format.\(format.rawValue)")
                }
            }
        }
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.45)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("composer-format-row")
    }
}

extension ComposerFormat {
    var title: LocalizedStringKey {
        switch self {
        case .bold: return "Bold"
        case .italic: return "Italic"
        case .code: return "Code"
        case .codeBlock: return "Code block"
        case .quote: return "Quote"
        case .list: return "List"
        case .link: return "Link"
        }
    }

    var systemImage: String {
        switch self {
        case .bold: return "bold"
        case .italic: return "italic"
        case .code: return "chevron.left.forwardslash.chevron.right"
        case .codeBlock: return "curlybraces"
        case .quote: return "text.quote"
        case .list: return "list.bullet"
        case .link: return "link"
        }
    }
}

/// Reaches the `UITextView` behind the message box. SwiftUI gives a text field's selection only from iOS 18.
@MainActor
final class ComposerSelection {
    fileprivate weak var probe: UIView?

    /// Formats the selection and keeps it in place. Returns the new text, for the draft.
    func apply(_ format: ComposerFormat, draft: String) -> String {
        guard let field else {
            let end = draft.utf16.count
            return ComposerFormats.apply(draft, start: end, end: end, format: format).text
        }
        // Text an input method is still composing becomes plain text first.
        field.unmarkText()
        let text = field.text ?? ""
        let selected = field.selectedRange
        let start = selected.location == NSNotFound ? text.utf16.count : selected.location
        let edit = ComposerFormats.apply(text, start: start, end: start + selected.length, format: format)
        if edit.text != text { Self.replace(text, with: edit.text, in: field) }
        guard field.text == edit.text else { return edit.text }
        let range = NSRange(location: edit.start, length: edit.end - edit.start)
        field.selectedRange = range
        // SwiftUI can move the caret when it takes the new draft in.
        DispatchQueue.main.async { [weak field] in
            guard let field, field.text == edit.text, field.selectedRange != range else { return }
            field.selectedRange = range
        }
        return edit.text
    }

    /// The nearest text view that is drawn over the probe, so a text view elsewhere in the chat is never taken.
    var field: UITextView? {
        guard let probe else { return nil }
        let center = CGPoint(x: probe.bounds.midX, y: probe.bounds.midY)
        var ancestor = probe.superview
        while let view = ancestor {
            if let found = Self.textView(in: view, where: { $0.bounds.contains(probe.convert(center, to: $0)) }) {
                return found
            }
            ancestor = view.superview
        }
        return nil
    }

    private static func textView(in view: UIView, where matches: (UITextView) -> Bool) -> UITextView? {
        if let field = view as? UITextView { return matches(field) ? field : nil }
        for child in view.subviews {
            if let found = textView(in: child, where: matches) { return found }
        }
        return nil
    }

    /// Replaces only the part that changed, as typing does, so Undo takes the format back.
    private static func replace(_ old: String, with new: String, in field: UITextView) {
        let before = Array(old.utf16)
        let after = Array(new.utf16)
        let shared = min(before.count, after.count)
        var head = 0
        while head < shared, before[head] == after[head] { head += 1 }
        var tail = 0
        while tail < shared - head, before[before.count - 1 - tail] == after[after.count - 1 - tail] { tail += 1 }
        guard let from = field.position(from: field.beginningOfDocument, offset: head),
              let to = field.position(from: field.beginningOfDocument, offset: before.count - tail),
              let range = field.textRange(from: from, to: to)
        else { return }
        field.replace(range, withText: String(decoding: after[head..<(after.count - tail)], as: UTF16.self))
    }
}

/// A clear view behind the message box that tells `ComposerSelection` where the box is.
struct ComposerSelectionProbe: UIViewRepresentable {
    let selection: ComposerSelection

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        view.isAccessibilityElement = false
        selection.probe = view
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        selection.probe = view
    }
}
