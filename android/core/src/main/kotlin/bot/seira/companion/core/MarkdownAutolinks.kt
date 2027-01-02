package bot.seira.companion.core

import java.util.regex.Pattern

/**
 * Plain web addresses and file paths in a bot reply become links.
 *
 * Address rules follow the GFM autolink literal. Path rules mirror
 * `linkPlainPaths` in seira-bot/seira (`packages/phone-protocol`). The Swift
 * twin is `ios/Sources/CompanionCore/MarkdownAutolinks.swift`; keep both in step.
 *
 * [scan] reads one run of inline Markdown. Code spans, existing links and
 * `<scheme:...>` autolinks are never searched, except a code span that is wholly
 * a path or a web address. [plainLinks] reads text that is not Markdown. [rewrite] writes each match back as an explicit `[label](destination)`
 * so the inline parser needs no new rule.
 *
 * Slack writes a link as `<https://example.com|label>`; the label links to the
 * address, as on the desktop (seira `markdown-slack-links.ts`). Only http and
 * https change.
 */
object MarkdownAutolinks {

    enum class Kind { WEB, POSIX, WINDOWS, UNC }

    /** [start] and [end] are source offsets. [code] is set for a code span. */
    data class Match(
        val start: Int,
        val end: Int,
        val kind: Kind,
        val target: String,
        val code: Boolean,
        /** The label of a Slack link, trimmed, with each ASCII punctuation mark escaped so it shows as plain text. */
        val label: String? = null,
    )

    fun scan(source: String): List<Match> {
        if (source.length > MAX_SOURCE) return emptyList()
        val out = mutableListOf<Match>()
        val labelCloses = HashMap<Int, Int>()
        var stretchStart = 0
        var index = 0
        while (index < source.length) {
            val character = source[index]
            when {
                character == '\\' && index + 1 < source.length && isAsciiPunctuation(source[index + 1]) ->
                    index += 2
                character == '`' -> {
                    val fence = runLength(source, index, '`')
                    val close = findCodeClose(source, index + fence, fence)
                    if (close < 0) {
                        index += fence
                    } else {
                        scanStretch(source, stretchStart, index, out)
                        if (index == 0 || source[index - 1] != '!') codeMatch(source, index, close + fence, fence)?.let { out += it }
                        index = close + fence
                        stretchStart = index
                    }
                }
                character == '[' -> {
                    val labelEnd = findLabelClose(source, index, labelCloses)
                    if (labelEnd >= 0 && source.getOrNull(labelEnd + 1) == '(') {
                        val end = findDestinationEnd(source, labelEnd + 2)
                        scanStretch(source, stretchStart, index, out)
                        // A link still being typed: leave the rest as it is.
                        if (end < 0) return finish(out)
                        index = end + 1
                        stretchStart = index
                    } else {
                        index += 1
                    }
                }
                character == '<' -> {
                    val slack = slackLink(source, index)
                    val end = slack?.end ?: angleAutolinkEnd(source, index)
                    if (slack != null) {
                        scanStretch(source, stretchStart, index, out)
                        out += slack
                        index = end
                        stretchStart = index
                    } else if (end > 0) {
                        scanStretch(source, stretchStart, index, out)
                        index = end
                        stretchStart = index
                    } else {
                        index += 1
                    }
                }
                else -> index += 1
            }
        }
        scanStretch(source, stretchStart, source.length, out)
        return finish(out)
    }

    private fun finish(out: List<Match>): List<Match> =
        out.filter { it.kind == Kind.WEB || it.target.none(Char::isISOControl) }.sortedBy { it.start }

    fun rewrite(source: String): String = rewriteWithAddressLabels(source).text

    /**
     * [addressLabels] are the links in [text] whose label spells out a web address or POSIX path. A `~~` in such a
     * label is part of the address unless nothing else can close the spoiler, which only the inline parser can tell.
     */
    data class Rewritten(val text: String, val addressLabels: List<AddressLabel>)

    /** The offsets of a label, without its brackets, and the offset after the whole `[label](destination)`. */
    data class AddressLabel(val start: Int, val end: Int, val linkEnd: Int)

    fun rewriteWithAddressLabels(source: String): Rewritten {
        val matches = scan(source)
        if (matches.isEmpty()) return Rewritten(source, emptyList())
        val out = StringBuilder(source.length + matches.size * 32)
        val addressLabels = mutableListOf<AddressLabel>()
        var cursor = 0
        for (match in matches) {
            if (match.start < cursor) continue
            out.append(source, cursor, match.start)
            val raw = source.substring(match.start, match.end)
            val destination = destination(match)
            if (destination == null) {
                out.append(raw)
            } else {
                out.append('[')
                val from = out.length
                out.append(label(match, match.label ?: raw))
                val to = out.length
                out.append("](").append(destination).append(')')
                if (!match.code && (match.kind == Kind.WEB || match.kind == Kind.POSIX)) {
                    addressLabels += AddressLabel(from, to, out.length)
                }
            }
            cursor = match.end
        }
        out.append(source, cursor, source.length)
        return Rewritten(out.toString(), addressLabels)
    }

    internal fun destination(match: Match): String? {
        val target = if (match.kind == Kind.WEB) encodeWeb(match.target) else match.target
        if (target.any { it == '<' || it == '\n' || it == '\r' }) return null
        return "<" + target.replace("\\", "\\\\").replace(">", "\\>") + ">"
    }

    private fun label(match: Match, raw: String): String {
        if (match.code) return raw
        val windows = match.kind == Kind.WINDOWS || match.kind == Kind.UNC
        val escaped = StringBuilder(raw.length + 4)
        var index = 0
        while (index < raw.length) {
            val character = raw[index]
            if (!windows && character == '\\' && index + 1 < raw.length && isAsciiPunctuation(raw[index + 1])) {
                escaped.append(character).append(raw[index + 1])
                index += 2
                continue
            }
            val escape = if (windows) character in "\\_*~&" else character in "[]\\"
            if (escape) escaped.append('\\')
            escaped.append(character)
            index += 1
        }
        return escaped.toString()
    }

    /** A web address in text that is not Markdown. [start] and [end] are source offsets, [url] is what a tap opens. */
    data class PlainLink(val start: Int, val end: Int, val url: String)

    /** The web addresses in text shown as typed, such as your own message. */
    fun plainLinks(source: String): List<PlainLink> {
        if (source.length > MAX_SOURCE || !source.contains("://")) return emptyList()
        val out = mutableListOf<PlainLink>()
        var index = 0
        while (index < source.length) {
            while (index < source.length && isSpace(source[index])) index += 1
            val from = index
            while (index < source.length && !isSpace(source[index])) index += 1
            if (index == from || index - from > MAX_WEB_TOKEN) continue
            scanWeb(source, from, index, literal = true).mapTo(out) { PlainLink(it.start, it.end, encodeWeb(it.target)) }
        }
        return out
    }

    // ---- Stretches and tokens -------------------------------------------------

    private fun scanStretch(source: String, from: Int, to: Int, out: MutableList<Match>) {
        var index = from
        while (index < to) {
            while (index < to && isSpace(source[index])) index += 1
            val tokenStart = index
            while (index < to && !isSpace(source[index])) index += 1
            if (index > tokenStart) scanToken(source, tokenStart, index, out)
        }
    }

    private fun scanToken(source: String, from: Int, to: Int, out: MutableList<Match>) {
        val webs = if (to - from > MAX_WEB_TOKEN) emptyList() else scanWeb(source, from, to)
        out += webs
        if (to - from > MAX_PATH_TOKEN) return
        val token = source.substring(from, to)
        if (token.indexOf('/') < 0 && token.indexOf('\\') < 0) return
        val matcher = PROSE_PATH.matcher(token)
        try {
            while (matcher.find()) {
                val start = from + matcher.start()
                val end = from + matcher.end()
                if (webs.any { start < it.end && it.start < end }) continue
                if (start > 0 && source[start - 1] == '!') continue
                val spelled = matcher.group()
                val kind = when {
                    spelled.startsWith("/") -> Kind.POSIX
                    spelled.startsWith("\\\\") -> Kind.UNC
                    else -> Kind.WINDOWS
                }
                // POSIX backslashes are Markdown escapes; Windows and UNC ones are the path.
                val target = if (kind == Kind.POSIX) unescape(spelled) else spelled
                out += Match(start, end, kind, target, code = false)
            }
        } catch (_: StackOverflowError) {
            return
        }
    }

    // ---- Web addresses (GFM autolink literal) --------------------------------

    private fun scanWeb(source: String, from: Int, to: Int, literal: Boolean = false): List<Match> {
        val out = mutableListOf<Match>()
        var index = from
        while (index < to) {
            val schemeEnd = schemeEnd(source, index, to)
            if (schemeEnd < 0 || !startsAutolink(source, index, literal)) {
                index += 1
                continue
            }
            val end = webEnd(source, index, schemeEnd, to, literal)
            if (end < 0) {
                index += 1
                continue
            }
            out += Match(index, end, Kind.WEB, source.substring(index, end), code = false)
            index = end
        }
        return out
    }

    private fun schemeEnd(source: String, at: Int, to: Int): Int {
        for (scheme in arrayOf("https://", "http://")) {
            if (at + scheme.length <= to && source.regionMatches(at, scheme, 0, scheme.length, ignoreCase = true)) {
                return at + scheme.length
            }
        }
        return -1
    }

    /**
     * An address starts at a line start, after whitespace, or after one of `*_~(`. In [literal] text, quotes,
     * brackets, separators and non-ASCII characters come before one too.
     */
    private fun startsAutolink(source: String, at: Int, literal: Boolean): Boolean {
        if (at == 0) return true
        val previous = source[at - 1]
        return isSpace(previous) || previous in "*_~(" ||
            literal && (previous.code >= 128 || previous in "[{<>\"'`|:,;=")
    }

    private fun domainEnd(source: String, domainStart: Int, to: Int, literal: Boolean): Int {
        var end = domainStart
        while (end < to && isDomainCharacter(source[end]) && !(literal && source[end] in WIDE_CLOSERS)) end += 1
        return end
    }

    /** The end of the domain without its closing periods, or -1 when it is not a domain. */
    private fun trimmedDomainEnd(source: String, domainStart: Int, domainEnd: Int): Int {
        var trimmed = domainEnd
        while (trimmed > domainStart && source[trimmed - 1] == '.') trimmed -= 1
        val segments = source.substring(domainStart, trimmed).split('.')
        if (segments.size < 2 || segments.any { it.isEmpty() }) return -1
        if (segments.takeLast(2).any { '_' in it }) return -1
        return trimmed
    }

    /** `,` or `;` with the next address right after it. */
    private fun separatesAddresses(source: String, at: Int, to: Int): Boolean =
        source[at] in ",;" && at + 1 < to && schemeEnd(source, at + 1, to) >= 0

    private fun webEnd(source: String, start: Int, domainStart: Int, to: Int, literal: Boolean): Int {
        val domainEnd = domainEnd(source, domainStart, to, literal)
        val trimmed = trimmedDomainEnd(source, domainStart, domainEnd)
        if (trimmed < 0) return -1

        fun stops(at: Int): Boolean = source[at] == '<' || literal &&
            (source[at] in ">\"`|\\" || source[at] in WIDE_CLOSERS || source.startsWith("](", at) || separatesAddresses(source, at, to))

        var end = domainEnd
        while (end < to && !stops(end)) end += 1
        var opens = 0
        var closes = 0
        for (position in start until end) {
            if (source[position] == '(') opens += 1 else if (source[position] == ')') closes += 1
        }
        val hasBrace = literal && (start until end).any { source[it] == '{' }
        while (end > trimmed) {
            val last = source[end - 1]
            if (last in TRAILING_PUNCTUATION || literal && last == '}' && !hasBrace) {
                end -= 1
            } else if (last == ')' && closes > opens) {
                end -= 1
                closes -= 1
            } else {
                break
            }
        }
        return if (end > domainStart) end else -1
    }

    private fun isDomainCharacter(character: Char): Boolean =
        character.code >= 128 || character.isLetterOrDigit() || character == '-' || character == '_' || character == '.'

    private const val TRAILING_PUNCTUATION = "?!.,:;*_~'\"]"

    /** Closing quotes, brackets and full-width punctuation: they end an address in text shown as typed. */
    private const val WIDE_CLOSERS = "\u201D\u2019\u00BB\u300D\u300F\uFF09\u3011\u300B\u3009\u3002\uFF0C\u3001\uFF01\uFF1F\uFF1B\uFF1A"

    // ---- Code spans -----------------------------------------------------------

    private fun codeMatch(source: String, start: Int, end: Int, fence: Int): Match? {
        var content = source.substring(start + fence, end - fence)
        if (content.length >= 2 && content.first() == ' ' && content.last() == ' ' && content.isNotBlank()) {
            content = content.substring(1, content.length - 1)
        }
        val address = content.trim(' ')
        if (isAddress(address)) return Match(start, end, Kind.WEB, address, code = true)
        val path = content.trim()
        val kind = codePathKind(path) ?: return null
        return Match(start, end, kind, path, code = true)
    }

    /** Whether [text] is one `http(s)` address and nothing else. A character RFC 3986 excludes means it is not. */
    private fun isAddress(text: String): Boolean {
        if (text.length > MAX_WEB_TOKEN) return false
        val domainStart = schemeEnd(text, 0, text.length)
        if (domainStart < 0) return false
        if (text.any { isSpace(it) || it.isISOControl() || it in "<>\"`{}|\\^" }) return false
        val domainEnd = domainEnd(text, domainStart, text.length, literal = false)
        if (trimmedDomainEnd(text, domainStart, domainEnd) < 0) return false
        var hostEnd = domainEnd
        if (text.getOrNull(hostEnd) == ':') {
            hostEnd += 1
            while (hostEnd < text.length && text[hostEnd] in '0'..'9') hostEnd += 1
        }
        if (hostEnd < text.length && text[hostEnd] !in "/?#") return false
        return (domainEnd until text.length).none { separatesAddresses(text, it, text.length) }
    }

    /** In backticks the whole span is the path, so spaces are allowed and no extension is needed. */
    internal fun codePathKind(path: String): Kind? {
        if (path.startsWith("\\\\")) {
            val parts = path.substring(2).split('\\')
            return if (parts.size >= 2 && parts.all { it.isNotEmpty() }) Kind.UNC else null
        }
        if (path.startsWith("/")) {
            val parts = path.substring(1).split('/')
            if (parts.size < 2) return null
            val folders = parts.dropLast(1)
            if (folders.any { it.isEmpty() || isSpace(it[0]) }) return null
            return if (parts.last().isNotEmpty()) Kind.POSIX else null
        }
        if (path.length >= 4 && (path[0] in 'A'..'Z' || path[0] in 'a'..'z')) {
            if (path[1] != ':' || path[2] != '\\') return null
            var rest = path.substring(3)
            if (rest.endsWith("\\")) rest = rest.dropLast(1)
            val parts = rest.split('\\')
            return if (parts.all { it.isNotEmpty() }) Kind.WINDOWS else null
        }
        return null
    }

    // ---- Skipping what is already a link or code ------------------------------

    private fun runLength(source: String, from: Int, character: Char): Int {
        var length = 0
        while (from + length < source.length && source[from + length] == character) length += 1
        return length
    }

    private fun findCodeClose(source: String, from: Int, fence: Int): Int {
        var index = from
        while (index < source.length) {
            if (source[index] == '`') {
                val run = runLength(source, index, '`')
                if (run == fence) return index
                index += run
            } else {
                index += 1
            }
        }
        return -1
    }

    /** One walk records the close of every `[` it passes, so a run of `[` costs one pass, not one each. */
    private fun findLabelClose(source: String, open: Int, known: HashMap<Int, Int>): Int {
        known[open]?.let { return it }
        val opens = ArrayList<Int>()
        opens.add(open)
        var index = open + 1
        while (index < source.length) {
            val current = source[index]
            if (current == '`') {
                val fence = runLength(source, index, '`')
                val close = findCodeClose(source, index + fence, fence)
                index = if (close >= 0) close + fence else index + fence
                continue
            }
            val addressEnd = if (current == '<') angleAutolinkEnd(source, index) else -1
            if (addressEnd >= 0) {
                index = addressEnd
                continue
            }
            if (current == '\\' && index + 1 < source.length) {
                index += 1
            } else if (current == '[') {
                opens.add(index)
            } else if (current == ']') {
                known[opens.removeAt(opens.size - 1)] = index
                if (opens.isEmpty()) return index
            }
            index += 1
        }
        for (start in opens) known[start] = -1
        return -1
    }

    /** The index of the `)` that closes a link destination read from [from], or -1. */
    private fun findDestinationEnd(source: String, from: Int): Int {
        var index = from
        while (index < source.length && (source[index] == ' ' || source[index] == '\t')) index += 1
        if (index < source.length && source[index] == '<') {
            index += 1
            while (index < source.length && source[index] != '>') {
                if (source[index] == '\\') index += 1
                index += 1
            }
            if (index >= source.length) return -1
            index += 1
        }
        var depth = 0
        while (index < source.length) {
            val current = source[index]
            when {
                current == '\\' -> index += 1
                current == '(' -> depth += 1
                current == ')' -> {
                    if (depth == 0) return index
                    depth -= 1
                }
                current == '\n' && source.getOrNull(index + 1) == '\n' -> return -1
            }
            index += 1
        }
        return -1
    }

    /** `<https://address|label>`: an http or https address with no space, `|`, `<` or `>`, then a label on one line.
     * A label with a backtick stays as typed: a backslash does not stop a backtick from closing a code span.
     */
    private fun slackLink(source: String, from: Int): Match? {
        val schemeEnd = when {
            source.startsWith("https://", from + 1) -> from + 9
            source.startsWith("http://", from + 1) -> from + 8
            else -> return null
        }
        var index = schemeEnd
        while (index < source.length && source[index] != '|') {
            val current = source[index]
            if (current == '<' || current == '>' || isSpace(current)) return null
            index += 1
        }
        if (index == schemeEnd || index >= source.length) return null
        val bar = index
        index += 1
        while (index < source.length && source[index] != '>') {
            val current = source[index]
            if (current == '<' || current == '\n' || current == '\r') return null
            index += 1
        }
        if (index >= source.length) return null
        val trimmed = source.substring(bar + 1, index).trim()
        if (trimmed.isEmpty() || '`' in trimmed) return null
        val label = trimmed
            .map { if (isAsciiPunctuation(it)) "\\$it" else it.toString() }
            .joinToString("")
        return Match(from, index + 1, Kind.WEB, source.substring(from + 1, bar), code = false, label = label)
    }

    /** `<scheme:...>` is an autolink that Markdown already links. */
    private fun angleAutolinkEnd(source: String, from: Int): Int {
        var index = from + 1
        val schemeStart = index
        if (index >= source.length || source[index] !in 'A'..'Z' && source[index] !in 'a'..'z') return -1
        while (index < source.length &&
            (source[index].code < 128 && (source[index].isLetterOrDigit() || source[index] in "+.-"))
        ) {
            index += 1
        }
        if (index >= source.length || source[index] != ':') return -1
        if (index - schemeStart !in 2..32) return -1
        index += 1
        while (index < source.length) {
            val current = source[index]
            if (current == '>') return index + 1
            if (current == '<' || isSpace(current)) return -1
            index += 1
        }
        return -1
    }

    // ---- Helpers --------------------------------------------------------------

    private fun isSpace(character: Char): Boolean = when (character.code) {
        in 9..13, 32, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF -> true
        else -> false
    }

    private fun isAsciiPunctuation(character: Char): Boolean =
        character.code in 33..47 || character.code in 58..64 || character.code in 91..96 || character.code in 123..126

    /** Removes Markdown's backslash escapes, the one decoding a plain path's text goes through. */
    private fun unescape(raw: String): String {
        if ('\\' !in raw) return raw
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val current = raw[index]
            if (current == '\\' && index + 1 < raw.length && isAsciiPunctuation(raw[index + 1])) {
                out.append(raw[index + 1])
                index += 2
            } else {
                out.append(current)
                index += 1
            }
        }
        return out.toString()
    }

    /** Percent-encodes what a URI parser rejects and keeps valid escapes as they are. */
    internal fun encodeWeb(raw: String): String {
        val bytes = raw.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size + 8)
        var index = 0
        while (index < bytes.size) {
            val value = bytes[index].toInt() and 0xFF
            val character = value.toChar()
            val keep = when {
                value >= 128 -> false
                character.isLetterOrDigit() -> true
                character == '%' ->
                    index + 2 < bytes.size && isHex(bytes[index + 1]) && isHex(bytes[index + 2])
                else -> character in "-._~:/?#@!$&'()*+,;="
            }
            if (keep) {
                out.append(character)
            } else {
                out.append('%').append("0123456789ABCDEF"[value shr 4]).append("0123456789ABCDEF"[value and 15])
            }
            index += 1
        }
        return out.toString()
    }

    private fun isHex(byte: Byte): Boolean {
        val character = (byte.toInt() and 0xFF).toChar()
        return character in '0'..'9' || character in 'a'..'f' || character in 'A'..'F'
    }

    private const val MAX_SOURCE = 100_000
    private const val MAX_PATH_TOKEN = 2_048
    private const val MAX_WEB_TOKEN = 32_768

    private const val EXT = """\.[A-Za-z0-9]{1,10}"""
    private const val POSIX_PART = """(?:[A-Za-z0-9_.@+~-]|\\[_*~.-])"""
    private const val WIN_PART = """[^\s\\/:*?\x22<>|\x60()\[\]]"""

    // A path needs a folder and a file name with an extension, so "and/or" or a lone "/etc" stays prose.
    private val PROSE_PATH: Pattern = Pattern.compile(
        listOf(
            """(?<![A-Za-z0-9_.~/\\:@+-]|\\\*)/(?:$POSIX_PART+/)+$POSIX_PART*[A-Za-z0-9_@+~-]$EXT(?![A-Za-z0-9_/\\])""",
            """(?<![A-Za-z0-9_\\/])[A-Za-z]:\\(?:$WIN_PART+\\)*$WIN_PART*[^\s\\/:*?\x22<>|\x60()\[\].]$EXT(?![A-Za-z0-9_\\])""",
            """(?<![A-Za-z0-9_\\])\\\\$WIN_PART+(?:\\$WIN_PART+)+$EXT(?![A-Za-z0-9_\\])""",
        ).joinToString("|"),
    )
}
