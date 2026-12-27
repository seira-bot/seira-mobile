import Foundation

/// `~~text~~` in a bot reply is a spoiler, as on the desktop.
///
/// `mark` runs on the Markdown source before Foundation parses it, and `render`
/// runs on the parsed result. The words of a hidden spoiler are left out of
/// what `render` returns, so they are neither drawn nor read aloud. The Android
/// twin of these rules is `InlineMarkdown.kt`; keep both in step.
public enum MarkdownSpoilers {
    public static let scheme = "seira-spoiler"

    private static let open: Unicode.Scalar = "\u{10FFF0}"
    private static let close: Unicode.Scalar = "\u{10FFF1}"

    /// Replaces each `~~` pair with private markers. Every other tilde outside
    /// code and link destinations is escaped, because Foundation also strikes
    /// through text between single tildes.
    public static func mark(_ source: String) -> String {
        let text = source.unicodeScalars.filter { $0 != open && $0 != close }.map { $0 }
        let runs = tildeRuns(text)
        var markers: [Int: Unicode.Scalar] = [:]
        for pair in pairs(runs, in: text).closed {
            markers[pair.open] = open
            markers[pair.close] = close
        }
        let loose = Set(runs.flatMap { Array($0.start..<$0.start + $0.length) })

        var out = String.UnicodeScalarView()
        var index = 0
        while index < text.count {
            if let marker = markers[index] {
                out.append(marker)
                index += 2
                continue
            }
            if loose.contains(index) { out.append("\\") }
            out.append(text[index])
            index += 1
        }
        return String(out)
    }

    /// The UTF-16 offset of the last `~~` in `source` that can close a spoiler, or -1.
    static func lastCloser(in source: String) -> Int {
        let text = Array(source.unicodeScalars)
        let runs = tildeRuns(text)
        guard let last = runs.last(where: { $0.length == 2 && $0.start > 0 && !isSpace(text[$0.start - 1]) })
        else { return -1 }
        return text[..<last.start].reduce(0) { $0 + ($1.value > 0xFFFF ? 2 : 1) }
    }

    /// Whether a spoiler that starts in `source` has no closer yet when `source` ends.
    static func isOpen(atEndOf source: String) -> Bool {
        let text = Array(source.unicodeScalars)
        return pairs(tildeRuns(text), in: text).opened != nil
    }

    private static func pairs(
        _ runs: [(start: Int, length: Int)], in text: [Unicode.Scalar]
    ) -> (closed: [(open: Int, close: Int)], opened: Int?) {
        var closed: [(open: Int, close: Int)] = []
        var opened: Int?
        for run in runs where run.length == 2 {
            let start = run.start
            if let from = opened {
                if start > from + 2, !isSpace(text[start - 1]) {
                    closed.append((open: from, close: start))
                    opened = nil
                }
            } else if start + 2 < text.count, !isSpace(text[start + 2]) {
                opened = start
            }
        }
        return (closed, opened)
    }

    /// The keys of the spoilers in `text`, in reading order. `scope` keeps equal
    /// words in two places apart.
    public static func keys(in text: AttributedString, scope: String) -> [String] {
        var keys: [String] = []
        _ = render(text, scope: scope, revealLabel: "", hideLabel: "") { key in
            keys.append(key)
            return false
        }
        return keys
    }

    /// A hidden spoiler becomes `revealLabel`; a revealed one keeps its words
    /// and is followed by `hideLabel`. Both labels link to `url(for:)`.
    public static func render(
        _ input: AttributedString,
        scope: String,
        revealLabel: String,
        hideLabel: String,
        isRevealed: (String) -> Bool
    ) -> AttributedString {
        guard input.unicodeScalars.contains(open) else { return input }
        let text = withoutMarkedLinks(input)
        let scalars = text.unicodeScalars
        var out = AttributedString()
        var cursor = text.startIndex
        var number = 0
        while let start = scalars[cursor...].firstIndex(of: open) {
            let inside = scalars.index(after: start)
            guard let end = scalars[inside...].firstIndex(of: close) else { break }
            out.append(AttributedString(text[cursor..<start]))
            let covered = AttributedString(text[inside..<end])
            let key = "\(scope):\(number):\(String(covered.characters))"
            if isRevealed(key) {
                out.append(covered)
                out.append(AttributedString(" "))
                out.append(toggle(hideLabel, key: key))
            } else {
                out.append(toggle(revealLabel, key: key))
            }
            number += 1
            cursor = scalars.index(after: end)
        }
        out.append(AttributedString(text[cursor..<text.endIndex]))
        return out
    }

    /// Foundation links a bare address up to the next space, so one can run over a marker and carry hidden words.
    private static func withoutMarkedLinks(_ text: AttributedString) -> AttributedString {
        var out = text
        for run in text.runs {
            guard let link = run.link else { continue }
            // One byte that is not UTF-8, such as %FF, makes removingPercentEncoding return nil for the whole address.
            let address = link.absoluteString
            let decoded = (address.removingPercentEncoding ?? address).unicodeScalars
            let marked = [open, close].contains { marker in
                let encoded = String(marker).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
                return decoded.contains(marker) || address.range(of: encoded, options: .caseInsensitive) != nil
            }
            if marked { out[run.range].link = nil }
        }
        return out
    }

    public static func url(for key: String) -> URL? {
        guard let encoded = key.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { return nil }
        return URL(string: "\(scheme):\(encoded)")
    }

    /// The key a spoiler link carries, or nil for any other address.
    public static func key(from url: URL) -> String? {
        guard url.scheme == scheme else { return nil }
        return String(url.absoluteString.dropFirst(scheme.count + 1)).removingPercentEncoding
    }

    private static func toggle(_ label: String, key: String) -> AttributedString {
        var out = AttributedString(label)
        out.link = url(for: key)
        return out
    }

    /// Runs of tildes that are neither escaped nor part of a code span, a link
    /// destination or an angle autolink.
    private static func tildeRuns(_ text: [Unicode.Scalar]) -> [(start: Int, length: Int)] {
        func length(of scalar: Unicode.Scalar, at start: Int) -> Int {
            var end = start
            while end < text.count, text[end] == scalar { end += 1 }
            return end - start
        }

        var runs: [(start: Int, length: Int)] = []
        var openBrackets = 0
        var index = 0
        while index < text.count {
            switch text[index] {
            case "\\":
                index += 2
            case "`":
                let fence = length(of: "`", at: index)
                var scan = index + fence
                index += fence
                while scan < text.count {
                    let found = length(of: "`", at: scan)
                    if found == fence {
                        index = scan + found
                        break
                    }
                    scan += max(found, 1)
                }
            case "[":
                openBrackets += 1
                index += 1
            case "]" where openBrackets > 0:
                openBrackets -= 1
                if index + 1 < text.count, text[index + 1] == "(", let end = linkTailEnd(text, index + 2) {
                    index = end
                } else {
                    index += 1
                }
            case "<":
                index = angleAutolinkEnd(text, index) ?? index + 1
            case "~":
                let run = length(of: "~", at: index)
                runs.append((index, run))
                index += run
            default:
                index += 1
            }
        }
        return runs
    }

    /// The offset after the `)` of a CommonMark inline-link tail that starts just after its `(`, or nil when what
    /// follows is not one. The Android twin is `parseLinkTail`.
    private static func linkTailEnd(_ text: [Unicode.Scalar], _ from: Int) -> Int? {
        guard var index = skipSeparators(text, from) else { return nil }
        if index < text.count, text[index] == "<" {
            var scan = index + 1
            while scan < text.count, text[scan] != ">" {
                if text[scan] == "<" || isLineEnding(text[scan]) { return nil }
                scan += text[scan] == "\\" && scan + 1 < text.count && isPunctuation(text[scan + 1]) ? 2 : 1
            }
            if scan >= text.count { return nil }
            index = scan + 1
        } else {
            var depth = 0
            while index < text.count {
                let scalar = text[index]
                if scalar == "\\", index + 1 < text.count, isPunctuation(text[index + 1]) {
                    index += 2
                    continue
                }
                if scalar == " " || scalar == "\t" || isLineEnding(scalar) { break }
                if scalar.value < 0x20 || scalar.value == 0x7F { return nil }
                if scalar == "(" {
                    depth += 1
                } else if scalar == ")" {
                    if depth == 0 { break }
                    depth -= 1
                }
                index += 1
            }
            if depth != 0 { return nil }
        }
        let afterDestination = index
        guard var next = skipSeparators(text, index) else { return nil }
        if next > afterDestination, next < text.count, ["\"", "'", "("].contains(text[next]) {
            guard let end = titleEnd(text, next) else { return nil }
            next = end
        }
        guard let end = skipSeparators(text, next), end < text.count, text[end] == ")" else { return nil }
        return end + 1
    }

    private static func titleEnd(_ text: [Unicode.Scalar], _ from: Int) -> Int? {
        let opener = text[from]
        let closer: Unicode.Scalar = opener == "(" ? ")" : opener
        var index = from + 1
        while index < text.count {
            if text[index] == "\\", index + 1 < text.count, isPunctuation(text[index + 1]) {
                index += 2
                continue
            }
            if text[index] == closer { return index + 1 }
            if opener == "(", text[index] == "(" { return nil }
            index += 1
        }
        return nil
    }

    /// Spaces, tabs and at most one line ending. Nil after a second one, which ends the link.
    private static func skipSeparators(_ text: [Unicode.Scalar], _ from: Int) -> Int? {
        var index = from
        var lineEndings = 0
        while index < text.count {
            if text[index] == "\r" {
                lineEndings += 1
                index += index + 1 < text.count && text[index + 1] == "\n" ? 2 : 1
            } else if text[index] == "\n" {
                lineEndings += 1
                index += 1
            } else if text[index] == " " || text[index] == "\t" {
                index += 1
            } else {
                break
            }
        }
        return lineEndings > 1 ? nil : index
    }

    /// The offset after the `>` of a `<scheme:address>` that starts at `from`, or nil.
    private static func angleAutolinkEnd(_ text: [Unicode.Scalar], _ from: Int) -> Int? {
        var index = from + 1
        while index < text.count, text[index] != "<", text[index].value > 0x20, text[index].value != 0x7F {
            if text[index] == ">" {
                let address = String(String.UnicodeScalarView(text[from + 1..<index]))
                let scheme = "^[A-Za-z][A-Za-z0-9+.-]{1,31}:"
                return address.range(of: scheme, options: .regularExpression) == nil ? nil : index + 1
            }
            index += 1
        }
        return nil
    }

    private static func isLineEnding(_ scalar: Unicode.Scalar) -> Bool {
        scalar == "\n" || scalar == "\r"
    }

    private static func isPunctuation(_ scalar: Unicode.Scalar) -> Bool {
        scalar.isASCII && scalar.value > 0x20 && scalar.value < 0x7F && !scalar.properties.isAlphabetic
            && !("0"..."9").contains(scalar)
    }

    private static func isSpace(_ scalar: Unicode.Scalar) -> Bool {
        scalar.properties.isWhitespace
    }
}
