import Foundation

/// Takes credentials out of text before the phone writes it to disk. Port of `redactSecretsInText` in the desktop's
/// `shared/redact.ts`: only shapes that are unmistakably a credential match, so ordinary text stays as it is.
///
/// `NSRegularExpression` refuses an unbounded look-behind, so a name before `key=` is matched by its last part only.
/// That can mask more than the desktop does, never less.
public enum SecretRedaction {
    /// Text over this many UTF-16 units is masked whole, so no part of it passes unread.
    static let scanLimit = 2 * 1024 * 1024

    public static func redact(_ text: String) -> String {
        let length = text.utf16.count
        if length > scanLimit { return "[redacted \(length) chars]" }
        if length < 8 { return text }
        var out = maskPemBlocks(text)
        for prefix in keyPrefixes { out = prefix.replacing(in: out) { mask($0[0]) } }
        out = maskJwts(out)
        out = bearer.replacing(in: out) { $0[1] + mask($0[2]) }
        out = basicAuth.replacing(in: out) { $0[1] + mask($0[2]) }
        out = keyValue.replacing(in: out) { $0[1] + $0[2] + $0[3] + mask($0[4]) + $0[3] }
        out = keySuffixAssignment.replacing(in: out, with: quoted)
        out = keySuffixColon.replacing(in: out) { found in
            let value = found[3].utf8
            let looksLikeKey = value.contains { (48...57).contains($0) }
                && value.contains { (65...90).contains($0) || (97...122).contains($0) }
            return looksLikeKey ? quoted(found) : found[0]
        }
        out = secretFlag.replacing(in: out, with: quoted)
        return urlUserInfo.replacing(in: out) { $0[1] + mask($0[2]) + $0[3] }
    }

    private static func mask(_ value: String) -> String {
        marker.matches(value) ? value : "«redacted \(value.utf16.count) chars»"
    }

    private static func quoted(_ found: TextPattern.Match) -> String {
        found[1] + found[2] + mask(found[3]) + found[2]
    }

    private static let marker = TextPattern(#"^«redacted \d+ chars»$"#)

    private static let keyPrefixes = [
        #"\bom[dg]_[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])"#,
        #"\bseira_ec_[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])"#,
        #"\bsk-(?:ant-|proj-|live-|test-)?[A-Za-z0-9_-]{16,}"#,
        #"\b(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{16,}"#,
        #"\bxai-[A-Za-z0-9_-]{20,}"#,
        #"\bgsk_[A-Za-z0-9]{40,}"#,
        #"\bcsk-[A-Za-z0-9]{32,}"#,
        #"\bLLM\|\d{6,}\|[A-Za-z0-9_-]{16,}"#,
        #"\bhf_[A-Za-z0-9]{30,}"#,
        #"\bpypi-AgE[A-Za-z0-9_-]{82,}"#,
        #"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}"#,
        #"\bgithub_pat_[A-Za-z0-9_]{20,}"#,
        #"\bgl(?:pat|dt|rtr?)-[A-Za-z0-9_-]{20,}(?:\.[A-Za-z0-9_-]+)*"#,
        #"\bxox[abposr]-[A-Za-z0-9-]{20,}"#,
        #"\bxapp-\d-[A-Za-z0-9-]{20,}"#,
        #"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b"#,
        #"\bAIza[0-9A-Za-z_-]{30,}"#,
        #"\bnpm_[A-Za-z0-9]{20,}"#,
        #"\bntn_[A-Za-z0-9]{46}(?![A-Za-z0-9_-])"#,
        #"\bpplx-[A-Za-z0-9]{48}(?![A-Za-z0-9_-])"#,
        #"\bwhsec_[A-Za-z0-9_-]{20,}"#,
        #"\bSG\.[A-Za-z0-9_-]{22}\.[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])"#,
        #"\bbak_[A-Za-z0-9_-]{20,}"#,
    ].map { TextPattern($0) }

    private static let pemOpen = TextPattern("-----BEGIN [A-Z ]*PRIVATE KEY-----")
    private static let pemClose = TextPattern("-----END [A-Z ]*PRIVATE KEY-----")
    private static let jwtTail = TextPattern(#"\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}"#)
    private static let bearer = TextPattern(#"(\bBearer\s+)([A-Za-z0-9._~+/=-]{12,})"#)
    private static let basicAuth = TextPattern(
        #"(\bAuthorization["']?\s*[:=]\s*["']?Basic\s+)([A-Za-z0-9+/]{4,}={0,2})(?![A-Za-z0-9._~+/=-])"#,
        ignoringCase: true
    )
    private static let keyValue = TextPattern(
        #"((?:\b|(?<=_))(?:api[_-]?key|apikey|secret|token|password|passwd|authorization|auth[_-]?token|"#
            + #"access[_-]?key|private[_-]?key)s?)(["']?\s*[=:]\s*)(["']?)([A-Za-z0-9._~+/=-]{8,})\3"#,
        ignoringCase: true
    )
    private static let keySuffixAssignment = TextPattern(
        #"((?<=[A-Za-z0-9_-])[_-]keys?=)(["']?)([A-Za-z0-9._~+/=-]+)\2"#,
        ignoringCase: true
    )
    private static let keySuffixColon = TextPattern(
        #"((?<=[A-Za-z0-9_-])[_-]keys?["']?:[ \t]*)(["']?)([A-Za-z0-9._~+/=-]{16,})\2"#,
        ignoringCase: true
    )
    private static let secretFlag = TextPattern(
        #"(--(?:token|password|passwd|api-key|apikey|secret|access-key|auth-token)(?:=|\s+))(["']?)(?!-)([A-Za-z0-9._~+/=-]+)\2"#,
        ignoringCase: true
    )
    private static let urlUserInfo = TextPattern(#"(://[^\s/:@'"]*:)([^\s/'"«»]+)(@)"#)

    /// A block with no END was cut short: the rest of the text is the key.
    private static func maskPemBlocks(_ text: String) -> String {
        guard text.contains("-----BEGIN ") else { return text }
        let source = text as NSString
        var out = ""
        var position = 0
        while let open = pemOpen.firstRange(in: text, from: position) {
            let body = NSMaxRange(open)
            out += source.substring(with: NSRange(location: position, length: body - position)) + "\n"
            guard let close = pemClose.firstRange(in: text, from: body) else {
                return out + mask(source.substring(from: body).trimmingCharacters(in: .whitespacesAndNewlines))
            }
            let key = source.substring(with: NSRange(location: body, length: close.location - body))
            out += mask(key.trimmingCharacters(in: .whitespacesAndNewlines)) + "\n" + source.substring(with: close)
            position = NSMaxRange(close)
        }
        return out + source.substring(from: position)
    }

    /// Found from the first dot, then read back to the header, so a long unbroken run costs linear time.
    private static func maskJwts(_ text: String) -> String {
        guard text.contains("eyJ") else { return text }
        let source = text as NSString
        let units = Array(text.utf16)
        var out = ""
        var last = 0
        for tail in jwtTail.ranges(in: text) {
            let dot = tail.location
            var start = dot
            while start > last, isWord(units[start - 1]) || units[start - 1] == 45 { start -= 1 }
            let head = (start..<max(start, dot - 10)).first { index in
                units[index] == 101 && units[index + 1] == 121 && units[index + 2] == 74
                    && (index == 0 || !isWord(units[index - 1]))
            }
            guard let head else { continue }
            let end = NSMaxRange(tail)
            out += source.substring(with: NSRange(location: last, length: head - last))
            out += mask(source.substring(with: NSRange(location: head, length: end - head)))
            last = end
        }
        return out + source.substring(from: last)
    }

    private static func isWord(_ unit: UInt16) -> Bool {
        (48...57).contains(unit) || (65...90).contains(unit) || (97...122).contains(unit) || unit == 95
    }
}

/// A fixed regular expression with replacement by closure.
struct TextPattern {
    struct Match {
        fileprivate let source: NSString
        fileprivate let result: NSTextCheckingResult

        subscript(group: Int) -> String {
            let range = result.range(at: group)
            return range.location == NSNotFound ? "" : source.substring(with: range)
        }
    }

    private let expression: NSRegularExpression

    init(_ pattern: String, ignoringCase: Bool = false) {
        expression = try! NSRegularExpression(pattern: pattern, options: ignoringCase ? [.caseInsensitive] : [])
    }

    func matches(_ text: String) -> Bool {
        expression.firstMatch(in: text, range: Self.range(of: text)) != nil
    }

    func ranges(in text: String) -> [NSRange] {
        expression.matches(in: text, range: Self.range(of: text)).map(\.range)
    }

    func firstRange(in text: String, from start: Int) -> NSRange? {
        let length = text.utf16.count
        return expression.firstMatch(in: text, range: NSRange(location: start, length: length - start))?.range
    }

    func replacing(in text: String, with replacement: (Match) -> String) -> String {
        let results = expression.matches(in: text, range: Self.range(of: text))
        guard !results.isEmpty else { return text }
        let source = text as NSString
        var out = ""
        var position = 0
        for result in results {
            out += source.substring(with: NSRange(location: position, length: result.range.location - position))
            out += replacement(Match(source: source, result: result))
            position = NSMaxRange(result.range)
        }
        return out + source.substring(from: position)
    }

    private static func range(of text: String) -> NSRange {
        NSRange(location: 0, length: text.utf16.count)
    }
}
