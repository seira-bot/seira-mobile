import Foundation

/// Plain web addresses and file paths in a bot reply become links.
///
/// Address rules follow the GFM autolink literal. Path rules mirror
/// `linkPlainPaths` in seira-bot/seira (`packages/phone-protocol`). The Kotlin
/// twin is `android/core/.../MarkdownAutolinks.kt`; keep both in step.
///
/// `scan` reads one run of inline Markdown. Code spans, existing links and
/// `<scheme:...>` autolinks are never searched, except a code span that is
/// wholly a path or a web address. `plainLinks` reads text that is not
/// Markdown. `rewrite` writes each match back as an explicit
/// `[label](destination)` so Foundation needs no new rule.
public enum MarkdownAutolinks {
    public enum Kind: Equatable, Sendable {
        case web, posix, windows, unc
    }

    /// `start` and `end` are UTF-16 offsets into the source. `code` is set for a code span.
    public struct Match: Equatable, Sendable {
        public let start: Int
        public let end: Int
        public let kind: Kind
        public let target: String
        public let code: Bool
        /// What the link shows when that is not its source. For a Slack link: trimmed, with each ASCII punctuation
        /// mark escaped so it shows as plain text.
        public var label: String? = nil
    }

    public static func scan(_ source: String) -> [Match] {
        let text = Array(source.utf16)
        if text.count > maxSource { return [] }
        var out: [Match] = []
        var labelCloses: [Int: Int] = [:]
        var stretchStart = 0
        var index = 0
        while index < text.count {
            let unit = text[index]
            if unit == backslash, index + 1 < text.count, isAsciiPunctuation(text[index + 1]) {
                index += 2
            } else if unit == backtick {
                let fence = runLength(text, index, backtick)
                let close = findCodeClose(text, index + fence, fence)
                if close < 0 {
                    index += fence
                } else {
                    scanStretch(text, stretchStart, index, &out)
                    if index == 0 || text[index - 1] != exclamation,
                       let match = codeMatch(text, index, close + fence, fence) {
                        out.append(match)
                    }
                    index = close + fence
                    stretchStart = index
                }
            } else if unit == openBracket {
                let labelEnd = findLabelClose(text, index, &labelCloses)
                if labelEnd >= 0, labelEnd + 1 < text.count, text[labelEnd + 1] == openParen {
                    let end = findDestinationEnd(text, labelEnd + 2)
                    scanStretch(text, stretchStart, index, &out)
                    // A link still being typed: leave the rest as it is.
                    if end < 0 { return finish(out) }
                    index = end + 1
                    stretchStart = index
                } else {
                    index += 1
                }
            } else if unit == lessThan {
                if let slack = slackLink(text, index) {
                    scanStretch(text, stretchStart, index, &out)
                    out.append(slack)
                    index = slack.end
                    stretchStart = index
                    continue
                }
                let end = angleAutolinkEnd(text, index)
                if end > 0 {
                    scanStretch(text, stretchStart, index, &out)
                    index = end
                    stretchStart = index
                } else {
                    index += 1
                }
            } else {
                index += 1
            }
        }
        scanStretch(text, stretchStart, text.count, &out)
        return finish(out)
    }

    /// A path the open flow would refuse gets no link.
    private static func finish(_ out: [Match]) -> [Match] {
        out.filter { match in
            match.kind == .web || !match.target.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains)
        }.sorted { $0.start < $1.start }
    }

    /// One run of inline Markdown, parsed, with its addresses, paths and spoiler markers. `MarkdownSpoilers.render`
    /// draws the result.
    ///
    /// Foundation drops the code look of a code span inside a link, so a private mark carries it through the parse.
    public static func attributed(_ source: String) throws -> AttributedString {
        let clean = source.unicodeScalars.contains(codeMark)
            ? String(String.UnicodeScalarView(source.unicodeScalars.filter { $0 != codeMark }))
            : source
        var parsed = try AttributedString(
            markdown: MarkdownSpoilers.mark(rewrite(clean, markingCode: true)),
            options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        )
        let scalars = parsed.unicodeScalars
        let marks = scalars.indices.filter { scalars[$0] == codeMark }
        if marks.isEmpty { return parsed }
        for run in parsed.runs where run.link != nil {
            guard parsed[run.range].unicodeScalars.contains(codeMark) else { continue }
            parsed[run.range].inlinePresentationIntent = (run.inlinePresentationIntent ?? []).union(.code)
        }
        var out = AttributedString()
        var cursor = parsed.startIndex
        for mark in marks {
            out.append(AttributedString(parsed[cursor..<mark]))
            cursor = parsed.unicodeScalars.index(after: mark)
        }
        out.append(AttributedString(parsed[cursor..<parsed.endIndex]))
        return out
    }

    private static let codeMark: Unicode.Scalar = "\u{10FFF2}"

    public static func rewrite(_ source: String) -> String {
        rewrite(source, markingCode: false)
    }

    private static func rewrite(_ source: String, markingCode: Bool) -> String {
        var matches = scan(source)
        if matches.isEmpty { return source }
        let text = Array(source.utf16)
        if markingCode {
            for index in matches.indices where matches[index].code {
                matches[index].label = String(codeMark) + string(text, matches[index].start, matches[index].end)
            }
        }
        let plain = rewrite(text, matches, escapingTildesUpTo: -1)
        if !source.contains("~~") { return plain }
        return rewrite(text, matches, escapingTildesUpTo: MarkdownSpoilers.lastCloser(in: plain))
    }

    /// A label that ends at or before `lastClose`, an offset in the output without any tilde escaped, gets its
    /// tildes escaped. A label that `lastClose` is in loses its link where a spoiler covers part of the address,
    /// because the destination would spell out the hidden words.
    private static func rewrite(_ text: [UInt16], _ matches: [Match], escapingTildesUpTo lastClose: Int) -> String {
        var out = ""
        var length = 0
        var cursor = 0
        func append(_ piece: String) {
            out += piece
            length += piece.utf16.count
        }
        for match in matches {
            if match.start < cursor { continue }
            append(string(text, cursor, match.start))
            let raw = string(text, match.start, match.end)
            if let destination = destination(for: match) {
                let spelled = match.label ?? raw
                let shown = label(for: match, raw: spelled, escapeTilde: false)
                let end = length + 1 + shown.utf16.count
                let link = "](" + destination + ")"
                if length < lastClose, lastClose < end, let replaced = cutLink(match, spelled, shown, after: out) {
                    out += replaced
                } else {
                    let escape = end <= lastClose
                    out += "[" + (escape ? label(for: match, raw: spelled, escapeTilde: true) : shown) + link
                }
                length = end + link.utf16.count
            } else {
                append(raw)
            }
            cursor = match.end
        }
        append(string(text, cursor, text.count))
        return out
    }

    /// What replaces the link of `match` when a spoiler covers part of its address, or nil when none does.
    private static func cutLink(_ match: Match, _ spelled: String, _ shown: String, after before: String) -> String? {
        let units = Array(spelled.utf16)
        let runs = doubleTildes(units)
        guard let first = runs.first else { return nil }
        if MarkdownSpoilers.isOpen(atEndOf: before + "[") {
            let part = string(units, 0, first)
            let rest = string(units, first, units.count)
            // An address never ends in a tilde: linking the part would move an escaped one next to the closer.
            let kept = part.hasSuffix("~") ? unlinked(label(for: match, raw: part, escapeTilde: false)) : rewrite(part)
            return kept + label(for: match, raw: rest, escapeTilde: false)
        }
        return runs.count > 1 ? unlinked(shown) : nil
    }

    /// GFM links a bare address by itself; an escaped colon prevents that.
    private static func unlinked(_ label: String) -> String {
        label.replacingOccurrences(of: "://", with: "\\://")
    }

    /// Where each unescaped run of exactly two tildes starts.
    private static func doubleTildes(_ units: [UInt16]) -> [Int] {
        var starts: [Int] = []
        var index = 0
        while index < units.count {
            if units[index] == backslash, index + 1 < units.count, isAsciiPunctuation(units[index + 1]) {
                index += 2
                continue
            }
            let run = runLength(units, index, tilde)
            if run == 2 { starts.append(index) }
            index += max(run, 1)
        }
        return starts
    }

    /// A URL string that `LocalMessageLink.resolve(_ url: URL)` reads back as the same address or path.
    /// POSIX paths use the `file://` spelling. Windows and UNC paths are percent-encoded whole, so
    /// their backslashes survive.
    static func destination(for match: Match) -> String? {
        switch match.kind {
        case .web:
            return encodeWeb(match.target)
        case .posix:
            return "file://" + percentEncode(match.target, keeping: "/")
        case .windows, .unc:
            return percentEncode(match.target, keeping: "")
        }
    }

    /// The label of a web address or POSIX path keeps its `~~` only when no later one can close a spoiler: an address
    /// also takes in the `~~` of `~~see https://example.com/a~~(note)`, and that one closes the spoiler.
    private static func label(for match: Match, raw: String, escapeTilde: Bool) -> String {
        if match.code { return raw }
        let windows = match.kind == .windows || match.kind == .unc
        let units = Array(raw.utf16)
        var escaped: [UInt16] = []
        var index = 0
        while index < units.count {
            let unit = units[index]
            if !windows, unit == backslash, index + 1 < units.count, isAsciiPunctuation(units[index + 1]) {
                escaped.append(unit)
                escaped.append(units[index + 1])
                index += 2
                continue
            }
            let escape = windows ? windowsLabelEscapes.contains(unit) : webLabelEscapes.contains(unit) || (escapeTilde && unit == tilde)
            if escape { escaped.append(backslash) }
            escaped.append(unit)
            index += 1
        }
        return String(decoding: escaped, as: UTF16.self)
    }

    private static let windowsLabelEscapes: Set<UInt16> = Set("\\_*~&".utf16)
    private static let webLabelEscapes: Set<UInt16> = Set("[]\\".utf16)

    /// A web address in text that is not Markdown. `start` and `end` are UTF-16 offsets, `url` is what a tap opens.
    public struct PlainLink: Equatable, Sendable {
        public let start: Int
        public let end: Int
        public let url: String
    }

    /// The web addresses in text shown as typed, such as your own message.
    public static func plainLinks(_ source: String) -> [PlainLink] {
        if !source.contains("://") { return [] }
        return plainLinks(Array(source.utf16))
    }

    private static func plainLinks(_ text: [UInt16]) -> [PlainLink] {
        if text.count > maxSource { return [] }
        var out: [PlainLink] = []
        var index = 0
        while index < text.count {
            while index < text.count, isSpace(text[index]) { index += 1 }
            let from = index
            while index < text.count, !isSpace(text[index]) { index += 1 }
            if index == from || index - from > maxWebToken { continue }
            for match in scanWeb(text, from, index, literal: true) {
                out.append(PlainLink(start: match.start, end: match.end, url: encodeWeb(match.target)))
            }
        }
        return out
    }

    /// `source` as typed, with a link on each web address, or nil when it has none.
    public static func linkedPlainText(_ source: String) -> AttributedString? {
        if !source.contains("://") { return nil }
        let text = Array(source.utf16)
        let links = plainLinks(text)
        if links.isEmpty { return nil }
        var out = AttributedString()
        var cursor = 0
        for link in links {
            out += AttributedString(string(text, cursor, link.start))
            var address = AttributedString(string(text, link.start, link.end))
            address.link = URL(string: link.url)
            out += address
            cursor = link.end
        }
        out += AttributedString(string(text, cursor, text.count))
        return out
    }

    // MARK: Stretches and tokens

    private static func scanStretch(_ text: [UInt16], _ from: Int, _ to: Int, _ out: inout [Match]) {
        var index = from
        while index < to {
            while index < to, isSpace(text[index]) { index += 1 }
            let tokenStart = index
            while index < to, !isSpace(text[index]) { index += 1 }
            if index > tokenStart { scanToken(text, tokenStart, index, &out) }
        }
    }

    private static func scanToken(_ text: [UInt16], _ from: Int, _ to: Int, _ out: inout [Match]) {
        let webs = to - from > maxWebToken ? [] : scanWeb(text, from, to)
        out.append(contentsOf: webs)
        if to - from > maxPathToken { return }
        if !text[from..<to].contains(where: { $0 == slash || $0 == backslash }) { return }
        let token = string(text, from, to)
        let range = NSRange(location: 0, length: to - from)
        for found in prosePath.matches(in: token, options: [], range: range) {
            let start = from + found.range.location
            let end = start + found.range.length
            if webs.contains(where: { start < $0.end && $0.start < end }) { continue }
            if start > 0, text[start - 1] == exclamation { continue }
            let spelled = string(text, start, end)
            let kind: Kind
            if spelled.hasPrefix("/") {
                kind = .posix
            } else if spelled.hasPrefix("\\\\") {
                kind = .unc
            } else {
                kind = .windows
            }
            // POSIX backslashes are Markdown escapes; Windows and UNC ones are the path.
            let target = kind == .posix ? unescape(spelled) : spelled
            out.append(Match(start: start, end: end, kind: kind, target: target, code: false))
        }
    }

    // MARK: Web addresses (GFM autolink literal)

    private static func scanWeb(_ text: [UInt16], _ from: Int, _ to: Int, literal: Bool = false) -> [Match] {
        var out: [Match] = []
        var index = from
        while index < to {
            let afterScheme = schemeEndIndex(text, index, to)
            if afterScheme < 0 || !startsAutolink(text, index, literal) {
                index += 1
                continue
            }
            let end = webEnd(text, index, afterScheme, to, literal)
            if end < 0 {
                index += 1
                continue
            }
            out.append(Match(start: index, end: end, kind: .web, target: string(text, index, end), code: false))
            index = end
        }
        return out
    }

    private static func schemeEndIndex(_ text: [UInt16], _ at: Int, _ to: Int) -> Int {
        if lowercase(text[at]) != 104 { return -1 }
        for letters in schemes {
            if at + letters.count > to { continue }
            var same = true
            for offset in 0..<letters.count where lowercase(text[at + offset]) != letters[offset] {
                same = false
                break
            }
            if same { return at + letters.count }
        }
        return -1
    }

    /// An address starts at a line start, after whitespace, or after one of `*_~(`. In `literal` text, quotes,
    /// brackets, separators and non-ASCII characters come before one too.
    private static func startsAutolink(_ text: [UInt16], _ at: Int, _ literal: Bool) -> Bool {
        if at == 0 { return true }
        let previous = text[at - 1]
        if isSpace(previous) || previous == asterisk || previous == underscore
            || previous == tilde || previous == openParen { return true }
        return literal && (previous >= 128 || literalOpeners.contains(previous))
    }

    private static func domainEnd(_ text: [UInt16], _ domainStart: Int, _ to: Int, _ literal: Bool) -> Int {
        var end = domainStart
        while end < to, isDomainUnit(text[end]), !(literal && wideClosers.contains(text[end])) { end += 1 }
        return end
    }

    /// The end of the domain without its closing periods, or -1 when it is not a domain.
    private static func trimmedDomainEnd(_ text: [UInt16], _ domainStart: Int, _ domainEnd: Int) -> Int {
        var trimmed = domainEnd
        while trimmed > domainStart, text[trimmed - 1] == period { trimmed -= 1 }
        let segments = text[domainStart..<trimmed].split(separator: period, omittingEmptySubsequences: false)
        if segments.count < 2 || segments.contains(where: { $0.isEmpty }) { return -1 }
        if segments.suffix(2).contains(where: { $0.contains(underscore) }) { return -1 }
        return trimmed
    }

    /// `,` or `;` with the next address right after it.
    private static func separatesAddresses(_ text: [UInt16], _ at: Int, _ to: Int) -> Bool {
        (text[at] == comma || text[at] == semicolon) && at + 1 < to && schemeEndIndex(text, at + 1, to) >= 0
    }

    private static func webEnd(
        _ text: [UInt16], _ start: Int, _ domainStart: Int, _ to: Int, _ literal: Bool
    ) -> Int {
        let hostEnd = domainEnd(text, domainStart, to, literal)
        let trimmed = trimmedDomainEnd(text, domainStart, hostEnd)
        if trimmed < 0 { return -1 }

        func stops(_ at: Int) -> Bool {
            if text[at] == lessThan { return true }
            if !literal { return false }
            if literalStops.contains(text[at]) || wideClosers.contains(text[at]) { return true }
            if text[at] == closeBracket, at + 1 < text.count, text[at + 1] == openParen { return true }
            return separatesAddresses(text, at, to)
        }

        var end = hostEnd
        while end < to, !stops(end) { end += 1 }
        var opens = 0
        var closes = 0
        for position in start..<end {
            if text[position] == openParen {
                opens += 1
            } else if text[position] == closeParen {
                closes += 1
            }
        }
        let hasBrace = literal && text[start..<end].contains(openBrace)
        while end > trimmed {
            let last = text[end - 1]
            if trailingPunctuation.contains(last) || (literal && last == closeBrace && !hasBrace) {
                end -= 1
            } else if last == closeParen, closes > opens {
                end -= 1
                closes -= 1
            } else {
                break
            }
        }
        return end > domainStart ? end : -1
    }

    private static func isDomainUnit(_ unit: UInt16) -> Bool {
        if unit >= 128 { return true }
        return isAsciiAlphanumeric(unit) || unit == hyphen || unit == underscore || unit == period
    }

    private static let literalOpeners: Set<UInt16> = Set("[{<>\"'`|:,;=".utf16)
    private static let literalStops: Set<UInt16> = Set(">\"`|\\".utf16)
    /// Closing quotes, brackets and full-width punctuation: they end an address in text shown as typed.
    private static let wideClosers: Set<UInt16> = Set("\u{201D}\u{2019}\u{00BB}\u{300D}\u{300F}\u{FF09}\u{3011}\u{300B}\u{3009}\u{3002}\u{FF0C}\u{3001}\u{FF01}\u{FF1F}\u{FF1B}\u{FF1A}".utf16)
    private static let trailingPunctuation: Set<UInt16> = Set("?!.,:;*_~'\"]".utf16)

    // MARK: Code spans

    private static func codeMatch(_ text: [UInt16], _ start: Int, _ end: Int, _ fence: Int) -> Match? {
        var content = string(text, start + fence, end - fence)
        if content.count >= 2, content.hasPrefix(" "), content.hasSuffix(" "),
           !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            content = String(content.dropFirst().dropLast())
        }
        let address = content.trimmingCharacters(in: CharacterSet(charactersIn: " "))
        if isAddress(Array(address.utf16)) {
            return Match(start: start, end: end, kind: .web, target: address, code: true)
        }
        let path = content.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let kind = codePathKind(path) else { return nil }
        return Match(start: start, end: end, kind: kind, target: path, code: true)
    }

    /// Whether `text` is one `http(s)` address and nothing else. A character RFC 3986 excludes means it is not.
    private static func isAddress(_ text: [UInt16]) -> Bool {
        if text.isEmpty || text.count > maxWebToken { return false }
        let domainStart = schemeEndIndex(text, 0, text.count)
        if domainStart < 0 { return false }
        if text.contains(where: { isSpace($0) || $0 < 32 || (127...159).contains($0) || neverInAddress.contains($0) }) {
            return false
        }
        let end = domainEnd(text, domainStart, text.count, false)
        if trimmedDomainEnd(text, domainStart, end) < 0 { return false }
        var hostEnd = end
        if hostEnd < text.count, text[hostEnd] == colon {
            hostEnd += 1
            while hostEnd < text.count, (48...57).contains(text[hostEnd]) { hostEnd += 1 }
        }
        if hostEnd < text.count, !afterHost.contains(text[hostEnd]) { return false }
        return !(end..<text.count).contains(where: { separatesAddresses(text, $0, text.count) })
    }

    private static let neverInAddress: Set<UInt16> = Set("<>\"`{}|\\^".utf16)
    private static let afterHost: Set<UInt16> = Set("/?#".utf16)

    /// In backticks the whole span is the path, so spaces are allowed and no extension is needed.
    static func codePathKind(_ path: String) -> Kind? {
        let units = Array(path.utf16)
        if units.count >= 2, units[0] == backslash, units[1] == backslash {
            let parts = units[2...].split(separator: backslash, omittingEmptySubsequences: false)
            return parts.count >= 2 && !parts.contains(where: { $0.isEmpty }) ? .unc : nil
        }
        if units.first == slash {
            let parts = units[1...].split(separator: slash, omittingEmptySubsequences: false)
            if parts.count < 2 { return nil }
            for folder in parts.dropLast() where folder.isEmpty || isSpace(folder[folder.startIndex]) {
                return nil
            }
            return parts[parts.count - 1].isEmpty ? nil : .posix
        }
        if units.count >= 4, isAsciiLetter(units[0]) {
            if units[1] != colon || units[2] != backslash { return nil }
            var rest = Array(units[3...])
            if rest.last == backslash { rest.removeLast() }
            let parts = rest.split(separator: backslash, omittingEmptySubsequences: false)
            return parts.contains(where: { $0.isEmpty }) ? nil : .windows
        }
        return nil
    }

    // MARK: Skipping what is already a link or code

    private static func runLength(_ text: [UInt16], _ from: Int, _ unit: UInt16) -> Int {
        var length = 0
        while from + length < text.count, text[from + length] == unit { length += 1 }
        return length
    }

    private static func findCodeClose(_ text: [UInt16], _ from: Int, _ fence: Int) -> Int {
        var index = from
        while index < text.count {
            if text[index] == backtick {
                let run = runLength(text, index, backtick)
                if run == fence { return index }
                index += run
            } else {
                index += 1
            }
        }
        return -1
    }

    /// One walk records the close of every `[` it passes, so a run of `[` costs one pass, not one each.
    private static func findLabelClose(_ text: [UInt16], _ open: Int, _ known: inout [Int: Int]) -> Int {
        if let close = known[open] { return close }
        var opens = [open]
        var index = open + 1
        while index < text.count {
            let current = text[index]
            if current == backtick {
                let fence = runLength(text, index, backtick)
                let close = findCodeClose(text, index + fence, fence)
                index = close >= 0 ? close + fence : index + fence
                continue
            }
            if current == backslash, index + 1 < text.count {
                index += 1
            } else if current == openBracket {
                opens.append(index)
            } else if current == closeBracket {
                known[opens.removeLast()] = index
                if opens.isEmpty { return index }
            }
            index += 1
        }
        for start in opens { known[start] = -1 }
        return -1
    }

    /// The index of the `)` that closes a link destination read from `from`, or -1.
    private static func findDestinationEnd(_ text: [UInt16], _ from: Int) -> Int {
        var index = from
        while index < text.count, text[index] == space || text[index] == tab { index += 1 }
        if index < text.count, text[index] == lessThan {
            index += 1
            while index < text.count, text[index] != greaterThan {
                if text[index] == backslash { index += 1 }
                index += 1
            }
            if index >= text.count { return -1 }
            index += 1
        }
        var depth = 0
        while index < text.count {
            let current = text[index]
            if current == backslash {
                index += 1
            } else if current == openParen {
                depth += 1
            } else if current == closeParen {
                if depth == 0 { return index }
                depth -= 1
            } else if current == newline, index + 1 < text.count, text[index + 1] == newline {
                return -1
            }
            index += 1
        }
        return -1
    }

    /// `<https://address|label>`: an http or https address with no space, `|`, `<` or `>`, then a label on one line.
    /// Slack writes links this way; the label links to the address, as on the desktop (seira `markdown-slack-links.ts`).
    /// A label with a backtick stays as typed: a backslash does not stop a backtick from closing a code span.
    private static func slackLink(_ text: [UInt16], _ from: Int) -> Match? {
        func starts(_ prefix: String) -> Bool {
            let units = Array(prefix.utf16)
            return from + 1 + units.count <= text.count && Array(text[(from + 1)..<(from + 1 + units.count)]) == units
        }
        let schemeEnd: Int
        if starts("https://") {
            schemeEnd = from + 9
        } else if starts("http://") {
            schemeEnd = from + 8
        } else {
            return nil
        }
        let bar = UInt16(UInt8(ascii: "|"))
        let greaterThan = UInt16(UInt8(ascii: ">"))
        var index = schemeEnd
        while index < text.count, text[index] != bar {
            let unit = text[index]
            if unit == lessThan || unit == greaterThan || isSpace(unit) { return nil }
            index += 1
        }
        if index == schemeEnd || index >= text.count { return nil }
        let barIndex = index
        index += 1
        while index < text.count, text[index] != greaterThan {
            let unit = text[index]
            if unit == lessThan || unit == 10 || unit == 13 { return nil }
            index += 1
        }
        if index >= text.count { return nil }
        let trimmed = string(text, barIndex + 1, index).trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed.contains("`") { return nil }
        var escaped: [UInt16] = []
        for unit in trimmed.utf16 {
            if isAsciiPunctuation(unit) { escaped.append(backslash) }
            escaped.append(unit)
        }
        let label = String(decoding: escaped, as: UTF16.self)
        return Match(start: from, end: index + 1, kind: .web, target: string(text, from + 1, barIndex), code: false, label: label)
    }

    /// `<scheme:...>` is an autolink that Markdown already links.
    private static func angleAutolinkEnd(_ text: [UInt16], _ from: Int) -> Int {
        var index = from + 1
        let schemeStart = index
        if index >= text.count || !isAsciiLetter(text[index]) { return -1 }
        while index < text.count,
              isAsciiAlphanumeric(text[index]) || text[index] == plus || text[index] == period || text[index] == hyphen {
            index += 1
        }
        if index >= text.count || text[index] != colon { return -1 }
        if index - schemeStart < 2 || index - schemeStart > 32 { return -1 }
        index += 1
        while index < text.count {
            let current = text[index]
            if current == greaterThan { return index + 1 }
            if current == lessThan || isSpace(current) { return -1 }
            index += 1
        }
        return -1
    }

    // MARK: Helpers

    private static func string(_ text: [UInt16], _ from: Int, _ to: Int) -> String {
        if to <= from { return "" }
        return String(decoding: text[from..<to], as: UTF16.self)
    }

    private static func isSpace(_ unit: UInt16) -> Bool {
        switch unit {
        case 9...13, 32, 0xA0, 0x1680, 0x2000...0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF:
            return true
        default:
            return false
        }
    }

    private static func isAsciiPunctuation(_ unit: UInt16) -> Bool {
        (33...47).contains(unit) || (58...64).contains(unit) || (91...96).contains(unit) || (123...126).contains(unit)
    }

    private static func isAsciiLetter(_ unit: UInt16) -> Bool {
        (65...90).contains(unit) || (97...122).contains(unit)
    }

    private static func isAsciiAlphanumeric(_ unit: UInt16) -> Bool {
        isAsciiLetter(unit) || (48...57).contains(unit)
    }

    private static func lowercase(_ unit: UInt16) -> UInt16 {
        (65...90).contains(unit) ? unit + 32 : unit
    }

    /// Removes Markdown's backslash escapes, the one decoding a plain path's text goes through.
    private static func unescape(_ raw: String) -> String {
        let units = Array(raw.utf16)
        var out: [UInt16] = []
        var index = 0
        while index < units.count {
            if units[index] == backslash, index + 1 < units.count, isAsciiPunctuation(units[index + 1]) {
                out.append(units[index + 1])
                index += 2
            } else {
                out.append(units[index])
                index += 1
            }
        }
        return String(decoding: out, as: UTF16.self)
    }

    /// Percent-encodes what a URL parser rejects, and parentheses so the address cannot end its link
    /// early. Valid escapes stay as they are.
    static func encodeWeb(_ raw: String) -> String {
        let bytes = Array(raw.utf8)
        var out = ""
        var index = 0
        let safe = Set("-._~:/?#@!$&'*+,;=".utf8)
        while index < bytes.count {
            let byte = bytes[index]
            var keep = false
            if byte < 128 {
                if isAsciiAlphanumeric(UInt16(byte)) || safe.contains(byte) {
                    keep = true
                } else if byte == 37 {
                    keep = index + 2 < bytes.count && isHex(bytes[index + 1]) && isHex(bytes[index + 2])
                }
            }
            out += keep ? String(UnicodeScalar(byte)) : percent(byte)
            index += 1
        }
        return out
    }

    private static func percentEncode(_ raw: String, keeping extra: String) -> String {
        let kept = Set(extra.utf8)
        var out = ""
        for byte in raw.utf8 {
            if byte < 128, isAsciiAlphanumeric(UInt16(byte)) || byte == 45 || byte == 46 || byte == 95 || byte == 126
                || kept.contains(byte) {
                out += String(UnicodeScalar(byte))
            } else {
                out += percent(byte)
            }
        }
        return out
    }

    private static func percent(_ byte: UInt8) -> String {
        let digits = Array("0123456789ABCDEF")
        return "%" + String(digits[Int(byte >> 4)]) + String(digits[Int(byte & 15)])
    }

    private static func isHex(_ byte: UInt8) -> Bool {
        (48...57).contains(byte) || (65...70).contains(byte) || (97...102).contains(byte)
    }

    private static let schemes: [[UInt16]] = [Array("https://".utf16), Array("http://".utf16)]
    private static let exclamation: UInt16 = 33
    private static let maxSource = 100_000
    private static let maxPathToken = 2_048
    private static let maxWebToken = 32_768

    private static let backslash: UInt16 = 92
    private static let backtick: UInt16 = 96
    private static let openBracket: UInt16 = 91
    private static let closeBracket: UInt16 = 93
    private static let openParen: UInt16 = 40
    private static let closeParen: UInt16 = 41
    private static let lessThan: UInt16 = 60
    private static let greaterThan: UInt16 = 62
    private static let asterisk: UInt16 = 42
    private static let underscore: UInt16 = 95
    private static let tilde: UInt16 = 126
    private static let period: UInt16 = 46
    private static let hyphen: UInt16 = 45
    private static let plus: UInt16 = 43
    private static let colon: UInt16 = 58
    private static let slash: UInt16 = 47
    private static let openBrace: UInt16 = 123
    private static let closeBrace: UInt16 = 125
    private static let comma: UInt16 = 44
    private static let semicolon: UInt16 = 59
    private static let space: UInt16 = 32
    private static let tab: UInt16 = 9
    private static let newline: UInt16 = 10

    private static let ext = #"\.[A-Za-z0-9]{1,10}"#
    private static let posixPart = #"(?:[A-Za-z0-9_.@+~-]|\\[_*~.-])"#
    private static let winPart = #"[^\s\\/:*?\x22<>|\x60()\[\]]"#

    // A path needs a folder and a file name with an extension, so "and/or" or a lone "/etc" stays prose.
    private static let prosePath: NSRegularExpression = {
        let posix = [
            #"(?<![A-Za-z0-9_.~/\\:@+-]|\\\*)/(?:"#, posixPart, #"+/)+"#, posixPart,
            #"*[A-Za-z0-9_@+~-]"#, ext, #"(?![A-Za-z0-9_/\\])"#,
        ].joined()
        let windows = [
            #"(?<![A-Za-z0-9_\\/])[A-Za-z]:\\(?:"#, winPart, #"+\\)*"#, winPart,
            #"*[^\s\\/:*?\x22<>|\x60()\[\].]"#, ext, #"(?![A-Za-z0-9_\\])"#,
        ].joined()
        let unc = [
            #"(?<![A-Za-z0-9_\\])\\\\"#, winPart, #"+(?:\\"#, winPart, #"+)+"#, ext,
            #"(?![A-Za-z0-9_\\])"#,
        ].joined()
        // swiftlint:disable:next force_try
        return try! NSRegularExpression(pattern: [posix, windows, unc].joined(separator: "|"))
    }()
}
