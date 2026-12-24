import Foundation

/// The format buttons of the message box, in the order desktop shows them.
public enum ComposerFormat: String, CaseIterable, Sendable {
    case bold, italic, code, codeBlock, quote, list, link
}

/// The message text after a format button, and the selection to put back in the box.
/// Offsets count UTF-16 units, as `UITextView.selectedRange` and desktop do.
public struct ComposerFormatEdit: Equatable, Sendable {
    public var text: String
    public var start: Int
    public var end: Int

    public init(text: String, start: Int, end: Int) {
        self.text = text
        self.start = start
        self.end = end
    }
}

/// The port of `src/lib/composer-format.ts` in seira-bot/seira: Markdown edits on the text in the message box.
public enum ComposerFormats {
    private struct Line {
        let start: Int
        let text: NSString
        var end: Int { start + text.length }
    }

    private struct LineMark {
        let at: Int
        let length: Int
        let prefix: String
    }

    /// Not the underscores inside a word, such as snake_case.
    private static let italicMark = regex(#"(?<![\p{L}\p{N}])_|_(?![\p{L}\p{N}])"#)
    private static let fence = regex(#"^ {0,3}(`{3,})([^`]*)$"#)
    private static let ticks = regex("`+")
    private static let quoteMark = regex(#"^ {0,3}> ?"#)
    private static let listLine = regex(#"^((?: {0,3}> ?)*\s*)([-*+] )?"#)
    /// The possessive runs match what desktop's pattern matches, without a deep match on a long message.
    private static let linkPattern =
        regex(#"(?<!!)\[((?:[^\[\]]++|\[[^\[\]]*+\])*+)\]\(((?:[^()\s]++|\([^()\s]*+\))*+)\)"#)
    private static let address = regex(#"^https?://\S+$"#, .caseInsensitive)

    private static func regex(_ pattern: String, _ options: NSRegularExpression.Options = []) -> NSRegularExpression {
        // swiftlint:disable:next force_try
        try! NSRegularExpression(pattern: pattern, options: options)
    }

    /// Adds the Markdown of `format` to the selection, or removes it when the selection already has it.
    public static func apply(_ text: String, start: Int, end: Int, format: ComposerFormat) -> ComposerFormatEdit {
        let source = text as NSString
        let from = min(max(min(start, end), 0), source.length)
        let to = min(max(max(start, end), 0), source.length)
        switch format {
        case .bold: return toggleMark(source, from, to, "**")
        case .italic: return toggleMark(source, from, to, "_")
        case .code: return toggleMark(source, from, to, "`")
        case .codeBlock: return toggleCodeBlock(source, from, to)
        case .quote, .list: return toggleLinePrefix(source, from, to, format)
        case .link: return toggleLink(source, from, to)
        }
    }

    private static func toggleMark(_ text: NSString, _ from: Int, _ to: Int, _ mark: String) -> ComposerFormatEdit {
        let size = mark.utf16.count
        let inner = trimmed(text, from, to)
        if inner.length == 0 {
            if from == to, has(text, mark, at: to) {
                if has(text, mark, at: from - size) {
                    let bare = text.replacingCharacters(in: NSRange(location: from - size, length: size * 2), with: "")
                    return ComposerFormatEdit(text: bare, start: from - size, end: from - size)
                }
                // At the end of what was typed between the marks: go on after them, without the format.
                let lineStart = lineStart(text, before: from)
                let line = text.substring(with: NSRange(location: lineStart, length: from - lineStart))
                let count = mark == "_"
                    ? italicMark.numberOfMatches(in: line, range: whole(line as NSString))
                    : line.components(separatedBy: mark).count - 1
                if count % 2 == 1 { return ComposerFormatEdit(text: text as String, start: to + size, end: to + size) }
            }
            let marked = text.replacingCharacters(in: NSRange(location: to, length: 0), with: mark + mark)
            return ComposerFormatEdit(text: marked, start: to + size, end: to + size)
        }
        let body = text.substring(with: inner)
        let innerEnd = inner.location + inner.length
        if has(text, mark, at: inner.location - size), has(text, mark, at: innerEnd) {
            let outer = NSRange(location: inner.location - size, length: inner.length + size * 2)
            return ComposerFormatEdit(
                text: text.replacingCharacters(in: outer, with: body), start: outer.location, end: innerEnd - size
            )
        }
        if inner.length >= size * 2, has(text, mark, at: inner.location), has(text, mark, at: innerEnd - size) {
            let bare = text.substring(with: NSRange(location: inner.location + size, length: inner.length - size * 2))
            return ComposerFormatEdit(
                text: text.replacingCharacters(in: inner, with: bare),
                start: inner.location, end: innerEnd - size * 2
            )
        }
        return ComposerFormatEdit(
            text: text.replacingCharacters(in: inner, with: mark + body + mark),
            start: inner.location + size, end: innerEnd + size
        )
    }

    /// The first and last line of the closed code block that holds the whole selection.
    private static func codeBlockAround(_ text: NSString, _ from: Int, _ to: Int) -> (open: Line, close: Line)? {
        var open: (line: Line, ticks: Int)?
        for line in lines(of: text) {
            guard let match = fence.firstMatch(in: line.text as String, range: whole(line.text)) else { continue }
            let count = match.range(at: 1).length
            if let first = open {
                let info = match.range(at: 2)
                guard count >= first.ticks, trimmed(line.text, info.location, info.location + info.length).length == 0
                else { continue }
                if first.line.start <= from, to <= line.end { return (first.line, line) }
                open = nil
            } else {
                open = (line, count)
            }
        }
        return nil
    }

    private static func toggleCodeBlock(_ text: NSString, _ from: Int, _ to: Int) -> ComposerFormatEdit {
        if let (open, close) = codeBlockAround(text, from, to) {
            let bodyStart = open.end + 1
            let empty = bodyStart == close.start
            let body = empty ? "" : text.substring(with: NSRange(location: bodyStart, length: close.start - 1 - bodyStart))
            let after = empty && close.end < text.length ? close.end + 1 : close.end
            func place(_ at: Int) -> Int { open.start + min(max(at - bodyStart, 0), body.utf16.count) }
            return ComposerFormatEdit(
                text: text.replacingCharacters(in: NSRange(location: open.start, length: after - open.start), with: body),
                start: place(from), end: place(to)
            )
        }
        let inner = trimmed(text, from, to)
        let blank = inner.length == 0
        // Empty lines before the selected text stay outside the block; the indent of its first line goes in.
        var bodyFrom = blank ? to : max(from, lineStart(text, before: inner.location))
        let bodyTo = blank ? to : inner.location + inner.length
        let lineStart = lineStart(text, before: bodyFrom)
        if !blank, trimmed(text, lineStart, bodyFrom).length == 0 { bodyFrom = lineStart }
        let body = text.substring(with: NSRange(location: bodyFrom, length: bodyTo - bodyFrom))
        let longest = ticks.matches(in: body, range: whole(body as NSString)).map(\.range.length).max() ?? 0
        let marks = String(repeating: "`", count: max(2, longest) + 1)
        let opening = (bodyFrom == 0 || has(text, "\n", at: bodyFrom - 1) ? "" : "\n") + marks + "\n"
        let closing = "\n" + marks + (bodyTo == text.length || has(text, "\n", at: bodyTo) ? "" : "\n")
        let start = bodyFrom + opening.utf16.count
        return ComposerFormatEdit(
            text: text.replacingCharacters(
                in: NSRange(location: bodyFrom, length: bodyTo - bodyFrom), with: opening + body + closing
            ),
            start: start, end: start + bodyTo - bodyFrom
        )
    }

    private static func toggleLinePrefix(
        _ text: NSString, _ from: Int, _ to: Int, _ format: ComposerFormat
    ) -> ComposerFormatEdit {
        // A selection that ends with a new line does not take in the line after it.
        let last = to > from && has(text, "\n", at: to - 1) ? to - 1 : to
        let touched = lines(of: text).filter { $0.end >= from && $0.start <= last }
        let marks: [LineMark] = touched.compactMap { line in
            let content = line.text as String
            if format == .quote {
                let length = quoteMark.firstMatch(in: content, range: whole(line.text))?.range.length ?? 0
                return LineMark(at: line.start, length: length, prefix: "> ")
            }
            let match = listLine.firstMatch(in: content, range: whole(line.text))
            let indent = match?.range(at: 1).length ?? 0
            if touched.count > 1, line.text.length == indent { return nil }
            // A group that took no part has the location NSNotFound and the length 0.
            return LineMark(at: line.start + indent, length: match?.range(at: 2).length ?? 0, prefix: "- ")
        }
        let remove = !marks.isEmpty && marks.allSatisfy { $0.length > 0 }
        let edits = marks.filter { remove || format == .quote || $0.length == 0 }
        func move(_ at: Int) -> Int {
            edits.reduce(at) { moved, mark in
                if at < mark.at { return moved }
                return remove ? moved - min(mark.length, at - mark.at) : moved + mark.prefix.utf16.count
            }
        }
        let next = NSMutableString(string: text as String)
        for mark in edits.reversed() {
            next.replaceCharacters(
                in: NSRange(location: mark.at, length: remove ? mark.length : 0), with: remove ? "" : mark.prefix
            )
        }
        return ComposerFormatEdit(text: next as String, start: move(from), end: move(to))
    }

    private static func toggleLink(_ text: NSString, _ from: Int, _ to: Int) -> ComposerFormatEdit {
        for match in linkPattern.matches(in: text as String, range: whole(text)) {
            let start = match.range.location
            let end = start + match.range.length
            // A caret beside a link is not in it, so the next press starts a new one.
            if from == to ? from <= start || to >= end : from < start || to > end { continue }
            let label = match.range(at: 1)
            let kept = label.length > 0 ? label : match.range(at: 2)
            return ComposerFormatEdit(
                text: text.replacingCharacters(in: match.range, with: text.substring(with: kept)),
                start: start, end: start + kept.length
            )
        }
        let inner = trimmed(text, from, to)
        let body = text.substring(with: inner)
        let isAddress = address.firstMatch(in: body, range: whole(body as NSString)) != nil
        let caret = isAddress || inner.length == 0 ? inner.location + 1 : inner.location + inner.length + 3
        return ComposerFormatEdit(
            text: text.replacingCharacters(in: inner, with: isAddress ? "[](\(body))" : "[\(body)]()"),
            start: caret, end: caret
        )
    }

    // MARK: - UTF-16 helpers

    private static func whole(_ text: NSString) -> NSRange { NSRange(location: 0, length: text.length) }

    /// Compares units, not characters: a mark before a combining accent is still a mark.
    private static func has(_ text: NSString, _ part: String, at index: Int) -> Bool {
        let units = Array(part.utf16)
        guard index >= 0, index + units.count <= text.length else { return false }
        return units.indices.allSatisfy { text.character(at: index + $0) == units[$0] }
    }

    /// The range without the white space at its edges; empty at `to` when it holds nothing else.
    private static func trimmed(_ text: NSString, _ from: Int, _ to: Int) -> NSRange {
        var start = from
        var end = to
        while start < end, isSpace(text.character(at: start)) { start += 1 }
        while end > start, isSpace(text.character(at: end - 1)) { end -= 1 }
        return start == end ? NSRange(location: to, length: 0) : NSRange(location: start, length: end - start)
    }

    private static func isSpace(_ unit: unichar) -> Bool {
        guard let scalar = Unicode.Scalar(unit) else { return false }
        return scalar.properties.isWhitespace || unit == 0xFEFF
    }

    private static func lineStart(_ text: NSString, before index: Int) -> Int {
        var start = index
        while start > 0, text.character(at: start - 1) != 0x0A { start -= 1 }
        return start
    }

    private static func lines(of text: NSString) -> [Line] {
        var found: [Line] = []
        var start = 0
        for index in 0...text.length where index == text.length || text.character(at: index) == 0x0A {
            let line = text.substring(with: NSRange(location: start, length: index - start))
            found.append(Line(start: start, text: line as NSString))
            start = index + 1
        }
        return found
    }
}
