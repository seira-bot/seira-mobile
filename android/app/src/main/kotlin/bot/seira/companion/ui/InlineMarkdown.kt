package bot.seira.companion.ui

import bot.seira.companion.core.MarkdownAutolinks

/** One styled run of inline text. */
data class InlineSpan(
    val text: String,
    val styles: Set<InlineStyle> = emptySet(),
    val link: String? = null,
    /** Set on the runs of one `~~` spoiler; runs that share a number are revealed together. */
    val spoiler: Int? = null,
)

enum class InlineStyle { BOLD, ITALIC, CODE }

/**
 * The inline half of markdown, in-house.
 *
 * `Markdown.blocks` (`:core`) already split the source into paragraphs, headings,
 * list items, quotes and fences; this walks one block's text and produces styled
 * runs. iOS hands the same job to Foundation
 * (`AttributedString(markdown:options:.inlineOnlyPreservingWhitespace)`), whose
 * supported set is bold, italic, code spans and links. `~~` marks a spoiler, as
 * on the desktop, so that is the set understood here. Markwon would be a 300KB dependency and a
 * second block parser competing with `:core`'s.
 *
 * Two rules matter more than completeness, because this renders a reply while it
 * is still being typed:
 *
 * - An **unterminated** marker is literal text. A half-written `[label](` shows
 *   the characters the model has sent so far rather than vanishing until the
 *   bracket closes.
 * - Code-span content is never re-parsed, so a snippet full of `*` stays a
 *   snippet.
 */
object InlineMarkdown {

    /** Each nested level is a stack frame, so a message cannot be allowed to choose how many there are. */
    private const val MAX_DEPTH = 100

    fun parse(source: String): List<InlineSpan> {
        var spoilers = 0
        val rewritten = MarkdownAutolinks.rewriteWithAddressLabels(source)
        val scan = scanLinks(rewritten.text)
        val labels = addressLabels(rewritten, scan)
        return merge(render(rewritten.text, 0, scan, labels, emptySet(), null, null, 0) { spoilers++ })
    }

    /** Flatten the runs back to the text they render. */
    fun plain(spans: List<InlineSpan>): String = spans.joinToString("") { it.text }

    /**
     * The address labels of the whole text: which one each offset is in (-1 outside them), and where the last `~~`
     * outside all of them, code and link addresses starts. With one of those later on, a `~~` in a label is plain.
     */
    private class AddressLabels(
        private val all: List<MarkdownAutolinks.AddressLabel>,
        private val labelAt: IntArray,
        val lastCloser: Int,
    ) {
        fun at(offset: Int): Int = if (offset < labelAt.size) labelAt[offset] else -1

        operator fun get(number: Int): MarkdownAutolinks.AddressLabel = all[number]

        /** The label that the `[` at [offset] opens, or null. */
        fun openedAt(offset: Int): MarkdownAutolinks.AddressLabel? =
            all.getOrNull(at(offset + 1))?.takeIf { it.start == offset + 1 }

        companion object {
            val NONE = AddressLabels(emptyList(), IntArray(0), -1)
        }
    }

    private fun addressLabels(rewritten: MarkdownAutolinks.Rewritten, scan: Scan): AddressLabels {
        val text = rewritten.text
        if (rewritten.addressLabels.isEmpty()) return AddressLabels.NONE
        val labelAt = IntArray(text.length) { -1 }
        rewritten.addressLabels.forEachIndexed { number, label -> labelAt.fill(number, label.start, label.end) }
        if ("~~" !in text) return AddressLabels(rewritten.addressLabels, labelAt, -1)
        var lastCloser = -1
        var search = 0
        while (search < text.length) {
            val at = findRun(text, search, '~', 2) { scan.addressEnds[it] }
            if (at < 0) break
            val run = runLength(text, at, '~')
            if (run == 2 && at > 0 && !text[at - 1].isWhitespace() && labelAt[at] < 0) lastCloser = at
            search = at + run
        }
        return AddressLabels(rewritten.addressLabels, labelAt, lastCloser)
    }

    /** [offset] is where [source] starts in the whole text, which [scan] and [labels] describe. */
    private fun render(
        source: String,
        offset: Int,
        scan: Scan,
        labels: AddressLabels,
        styles: Set<InlineStyle>,
        link: String?,
        spoiler: Int?,
        depth: Int,
        nextSpoiler: () -> Int,
    ): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        val buffer = StringBuilder()
        val level = Level(source, offset, scan, labels)
        var index = 0

        fun flush() {
            if (buffer.isEmpty()) return
            out += InlineSpan(buffer.toString(), styles, link, spoiler)
            buffer.setLength(0)
        }

        while (index < source.length) {
            val character = source[index]

            // Escapes first: a backslashed punctuation mark is that character.
            if (character == '\\' && index + 1 < source.length && source[index + 1] in ESCAPABLE) {
                buffer.append(source[index + 1])
                index += 2
                continue
            }

            // An address that did not become a link stays as typed, so nothing in it pairs with the text around it.
            val tooDeep = depth >= MAX_DEPTH
            val verbatimEnd = level.addressEnd(index)
            if (verbatimEnd != null) {
                buffer.append(source, index, verbatimEnd)
                index = verbatimEnd
                continue
            }

            if (character == '`') {
                val fence = runLength(source, index, '`')
                val close = findCodeClose(source, index + fence, fence)
                if (close >= 0) {
                    flush()
                    out += InlineSpan(
                        stripCodeSpacing(source.substring(index + fence, close)),
                        styles + InlineStyle.CODE,
                        link,
                        spoiler,
                    )
                    index = close + fence
                    continue
                }
                buffer.append(source, index, index + fence)
                index += fence
                continue
            }

            if (character == '~') {
                val run = runLength(source, index, '~')
                // Past the limit a spoiler inside a spoiler adds nothing: its words are hidden already.
                val close = if (tooDeep && spoiler != null) -1 else level.spoilerClose(index)
                if (close >= 0) {
                    flush()
                    out += render(
                        source.substring(index + 2, close),
                        offset + index + 2,
                        scan,
                        labels,
                        styles,
                        link,
                        spoiler ?: nextSpoiler(),
                        depth + 1,
                        nextSpoiler,
                    )
                    val cut = labels.at(offset + close)
                    if (cut < 0 || cut == labels.at(offset + index)) {
                        index = close + 2
                        continue
                    }
                    // The address holds hidden words, so what is left of its label is text without a link.
                    val rest = source.substring(close + 2, minOf(labels[cut].end - offset, source.length))
                    out += render(rest, offset + close + 2, scan, labels, styles, link, spoiler, depth + 1, nextSpoiler)
                    index = labels[cut].linkEnd - offset
                    continue
                }
                buffer.append(source, index, index + run)
                index += run
                continue
            }

            if (!tooDeep && (character == '*' || character == '_')) {
                val run = runLength(source, index, character)
                val width = minOf(run, 3)
                // `_` does not open or close inside a word — snake_case_names are
                // not emphasis. `*` may, exactly as GFM has it.
                val opensHere = character == '*' || !isWordCharacter(source.getOrNull(index - 1))
                val closeStart = if (opensHere) {
                    level.emphasisClose(index + width, character, width)
                } else {
                    -1
                }
                // Close at the *end* of the closing run, so a longer run leaves
                // its surplus inside: `**bold *and italic***` is bold wrapping
                // an italic, not bold followed by a stray asterisk.
                val close = if (closeStart < 0) {
                    -1
                } else {
                    closeStart + (runLength(source, closeStart, character) - width)
                }
                if (close >= index + width) {
                    val inner = source.substring(index + width, close)
                    if (inner.isNotEmpty()) {
                        flush()
                        out += render(
                            inner,
                            offset + index + width,
                            scan,
                            labels,
                            styles + emphasisStyles(width),
                            link,
                            spoiler,
                            depth + 1,
                            nextSpoiler,
                        )
                        index = close + width
                        continue
                    }
                }
                buffer.append(character)
                index += 1
                continue
            }

            if (character == '[') {
                val address = labels.openedAt(offset + index)
                if (address != null && address.end - offset >= source.length) {
                    flush()
                    val part = source.substring(index + 1)
                    // A backslash may be one the label added, and then the part does not spell the address.
                    val linked = if ('\\' in part) part else MarkdownAutolinks.rewrite(part)
                    val partScan = scanLinks(linked)
                    out += render(linked, 0, partScan, AddressLabels.NONE, styles, link, spoiler, depth + 1, nextSpoiler)
                    index = source.length
                    continue
                }
                val labelEnd = if (tooDeep && address == null) -1 else level.labelEnd(index)
                val tail = if (labelEnd >= 0) parseLinkTail(source, labelEnd + 2) else null
                if (tail != null) {
                    flush()
                    val label = render(
                        source.substring(index + 1, labelEnd),
                        offset + index + 1,
                        scan,
                        labels,
                        styles,
                        tail.destination,
                        spoiler,
                        depth + 1,
                        nextSpoiler,
                    )
                    val hides = address != null && spoiler == null && label.any { it.spoiler != null }
                    out += if (hides) label.map { it.copy(link = null) } else label
                    index = tail.end + 1
                    continue
                }
                buffer.append(character)
                index += 1
                continue
            }

            val autolinkEnd = if (character == '<') autolinkEnd(source, index) else -1
            if (autolinkEnd >= 0) {
                buffer.append(source, index, autolinkEnd)
                index = autolinkEnd
                continue
            }

            buffer.append(character)
            index += 1
        }

        flush()
        return out
    }

    private fun emphasisStyles(width: Int): Set<InlineStyle> = when (width) {
        1 -> setOf(InlineStyle.ITALIC)
        2 -> setOf(InlineStyle.BOLD)
        else -> setOf(InlineStyle.BOLD, InlineStyle.ITALIC)
    }

    private fun merge(spans: List<InlineSpan>): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        for (span in spans) {
            if (span.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (
                last != null &&
                last.styles == span.styles &&
                last.link == span.link &&
                last.spoiler == span.spoiler
            ) {
                out[out.lastIndex] = last.copy(text = last.text + span.text)
            } else {
                out += span
            }
        }
        return out
    }

    private fun runLength(source: String, from: Int, character: Char): Int {
        var length = 0
        while (from + length < source.length && source[from + length] == character) length += 1
        return length
    }

    /** A code span closes on a backtick run of exactly the opening length. */
    private fun findCodeClose(source: String, from: Int, fence: Int): Int {
        var index = from
        while (index < source.length) {
            if (source[index] == '`') {
                val run = runLength(source, index, '`')
                if (run == fence) return index
                index += run
                continue
            }
            index += 1
        }
        return -1
    }

    /**
     * The links of a whole text, found once. [addressEnds] maps where the address part of a link starts to where it
     * ends: the `](address)` of a link, and all of `<scheme:address>`. A marker in there is part of the address, not of
     * the text around it. [labelEnds] maps the `[` of each link to the `]` of its label.
     */
    private class Scan(val addressEnds: Map<Int, Int>, val labelEnds: Map<Int, Int>)

    private fun scanLinks(source: String): Scan {
        val ends = HashMap<Int, Int>()
        val labelEnds = HashMap<Int, Int>()
        val labelCloses = HashMap<Int, Int>()
        var index = 0
        while (index < source.length) {
            when (source[index]) {
                '\\' -> index += 2
                '`' -> {
                    val fence = runLength(source, index, '`')
                    val close = findCodeClose(source, index + fence, fence)
                    index = if (close >= 0) close + fence else index + fence
                }
                '[' -> {
                    val labelEnd = findLabelClose(source, index, labelCloses)
                    if (labelEnd >= 0 && source.getOrNull(labelEnd + 1) == '(') {
                        parseLinkTail(source, labelEnd + 2)?.let {
                            ends[labelEnd] = it.end + 1
                            labelEnds[index] = labelEnd
                        }
                    }
                    index += 1
                }
                '<' -> {
                    val end = autolinkEnd(source, index)
                    if (end >= 0) ends[index] = end
                    index = if (end >= 0) end else index + 1
                }
                else -> index = ends[index] ?: (index + 1)
            }
        }
        return Scan(ends, labelEnds)
    }

    /** The offset after the `>` of a `<scheme:address>` that starts at [from], or -1. */
    private fun autolinkEnd(source: String, from: Int): Int {
        var index = from + 1
        while (index < source.length && source[index] != '<' && !source[index].isWhitespace()) {
            if (source[index] == '>') {
                return if (AUTOLINK_SCHEME.matchesAt(source, from + 1)) index + 1 else -1
            }
            index += 1
        }
        return -1
    }

    /** Next run of [character] at least [width] long, skipping escapes, code spans and link addresses. */
    private fun findRun(source: String, from: Int, character: Char, width: Int, addressEndAt: (Int) -> Int?): Int {
        var index = from
        while (index < source.length) {
            val addressEnd = addressEndAt(index)
            if (addressEnd != null) {
                index = addressEnd
                continue
            }
            val current = source[index]
            if (current == '\\' && index + 1 < source.length) {
                index += 2
                continue
            }
            if (current == '`') {
                val fence = runLength(source, index, '`')
                val close = findCodeClose(source, index + fence, fence)
                index = if (close >= 0) close + fence else index + fence
                continue
            }
            if (current == character) {
                val run = runLength(source, index, character)
                if (run >= width) return index
                index += run
                continue
            }
            index += 1
        }
        return -1
    }

    /** The spoilers and links of one [source], which starts at [offset] in the text that [scan] and [labels] describe. */
    private class Level(
        private val source: String,
        private val offset: Int,
        private val scan: Scan,
        private val labels: AddressLabels,
    ) {
        private val hasSpoilerMarks = "~~" in source
        private val spoilerCloses = HashMap<Int, Int>()
        private val labelEnds = HashMap<Int, Int>()
        private var noCloserFrom = Int.MAX_VALUE

        /** Where the address that starts at [index] ends, or null. One that runs past [source] is not one here. */
        fun addressEnd(index: Int): Int? =
            scan.addressEnds[offset + index]?.let { it - offset }?.takeIf { it <= source.length }

        /** The `~~` that closes a spoiler opened at [index], or -1 when none opens there. */
        fun spoilerClose(index: Int): Int {
            val opens = index < noCloserFrom && runLength(source, index, '~') == 2 &&
                source.getOrNull(index + 2)?.isWhitespace() == false &&
                (labels.at(offset + index) < 0 || offset + index > labels.lastCloser)
            if (!opens) return -1
            return spoilerCloses.getOrPut(index) {
                // Without a closer here there is none for a later opener either.
                findSpoilerClose(index + 2).also { if (it < 0) noCloserFrom = index }
            }
        }

        /**
         * The `]` that ends the label of the link opened by the `[` at [index], or -1. A link may not cut a spoiler:
         * one that starts in the label has to close in it too.
         */
        fun labelEnd(index: Int): Int = labelEnds.getOrPut(index) {
            val end = scan.labelEnds[offset + index]?.let { it - offset } ?: return@getOrPut -1
            when {
                end >= source.length || addressEnd(end) == null -> -1
                labels.openedAt(offset + index) == null && spoilerLeaves(index + 1, end) -> -1
                else -> end
            }
        }

        private fun spoilerLeaves(from: Int, to: Int): Boolean {
            if (!hasSpoilerMarks) return false
            var index = from
            while (index < to) {
                val current = source[index]
                val addressEnd = addressEnd(index)
                index = when {
                    addressEnd != null -> addressEnd
                    current == '\\' -> index + 2
                    current == '`' -> afterCode(index)
                    current == '~' -> {
                        val close = spoilerClose(index)
                        if (close >= to) return true
                        if (close >= 0) close + 2 else index + runLength(source, index, '~')
                    }
                    else -> index + 1
                }
            }
            return false
        }

        private fun afterCode(index: Int): Int {
            val fence = runLength(source, index, '`')
            val close = findCodeClose(source, index + fence, fence)
            return if (close >= 0) close + fence else index + fence
        }

        /**
         * The next `~~` of exactly two tildes that follows a non-space and is outside the address labels. Without one,
         * the first in the last label that has any, so that more is hidden rather than less. -1 when there is none.
         */
        private fun findSpoilerClose(from: Int): Int {
            var fallback = -1
            var search = from
            while (search < source.length) {
                val at = findRun(source, search, '~', 2, ::addressEnd)
                if (at < 0) break
                val run = runLength(source, at, '~')
                if (run == 2 && at > from && !source[at - 1].isWhitespace()) {
                    val label = labels.at(offset + at)
                    if (label < 0) return at
                    if (fallback < 0 || labels.at(offset + fallback) != label) fallback = at
                }
                search = at + run
            }
            return fallback
        }

        /**
         * The run that closes emphasis opened just before [from], or -1. Spoilers and links are read as wholes, so no
         * mark inside one closes emphasis that opened outside it. The same holds for the address labels, and `_` does
         * not close inside a word.
         */
        fun emphasisClose(from: Int, character: Char, width: Int): Int {
            val opened = labels.at(offset + from - 1)
            var index = from
            while (index < source.length) {
                val current = source[index]
                val addressEnd = addressEnd(index)
                index = when {
                    addressEnd != null -> addressEnd
                    current == '\\' && index + 1 < source.length -> index + 2
                    current == '`' -> afterCode(index)
                    current == '~' -> {
                        val close = spoilerClose(index)
                        if (close >= 0) close + 2 else index + runLength(source, index, '~')
                    }
                    current == '[' -> {
                        val end = labelEnd(index)
                        if (end >= 0) addressEnd(end) ?: (index + 1) else index + 1
                    }
                    current == character -> {
                        val run = runLength(source, index, character)
                        val closesHere = run >= width && labels.at(offset + index) == opened &&
                            (character == '*' || !isWordCharacter(source.getOrNull(index + run)))
                        if (closesHere) return index
                        index + run
                    }
                    else -> index + 1
                }
            }
            return -1
        }
    }

    private fun isWordCharacter(character: Char?): Boolean =
        character != null && (character.isLetterOrDigit() || character == '_')

    /**
     * The `]` that closes the `[` at [open], or -1. One walk records the close of every `[` it passes, so nested links
     * cost one pass, not one each.
     */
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
            // As in scanLinks: a mark inside `<scheme:address>` is part of the address.
            val addressEnd = if (current == '<') autolinkEnd(source, index) else -1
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
                // As in scanLinks: the address of a link inside the label holds no marks.
                val tail = if (source.getOrNull(index + 1) == '(') parseLinkTail(source, index + 2) else null
                if (tail != null) {
                    index = tail.end + 1
                    continue
                }
            }
            index += 1
        }
        for (start in opens) known[start] = -1
        return -1
    }

    private data class LinkTail(val destination: String, val end: Int)

    /**
     * CommonMark's inline-link tail — `'(' ws? destination? (ws title)? ws? ')'`
     * — read in one pass from just after the `(`, ending at the index of the
     * closing `)`.
     *
     * One pass, rather than "find the closing paren, then parse what is inside",
     * because a `)` is only the closing paren when it is not inside an angle
     * destination or a quoted title. `[a](<b)c>)`, `[link](<foo(and(bar)>)` and
     * `[x](/url "a)b")` are all links the desktop renders, and scanning for the
     * bracket first rejected every one of them.
     *
     * Returning null is how a not-a-link renders as the characters it is made
     * of, which is the invariant a half-typed reply depends on.
     */
    private fun parseLinkTail(source: String, from: Int): LinkTail? {
        var index = skipSeparators(source, from) ?: return null
        val destination: String

        if (index < source.length && source[index] == '<') {
            // Angle destinations may hold anything but an unescaped `<` or `>`
            // and a line ending — parentheses and spaces included.
            var scan = index + 1
            var close = -1
            while (scan < source.length) {
                val current = source[scan]
                // Rejected before any escape is consumed: a backslash may hide a
                // `>` but it may not hide a line ending, and `\` + newline would
                // otherwise smuggle one past this check.
                if (current == '<' || isLineEnding(current)) return null
                if (current == '\\' &&
                    scan + 1 < source.length &&
                    source[scan + 1] in ESCAPABLE
                ) {
                    scan += 2
                    continue
                }
                if (current == '>') {
                    close = scan
                    break
                }
                scan += 1
            }
            if (close < 0) return null
            destination = unescape(source.substring(index + 1, close))
            index = close + 1
        } else {
            // A bare destination runs to whitespace or to the `)` that closes the
            // link, and may hold parentheses only in balanced pairs or escaped.
            val start = index
            var depth = 0
            loop@ while (index < source.length) {
                val current = source[index]
                when {
                    current == '\\' && index + 1 < source.length && source[index + 1] in ESCAPABLE ->
                        index += 2
                    // Only the grammar's separators end a destination. A
                    // non-breaking space is an ordinary character and belongs to
                    // the URL, exactly as the desktop reads it.
                    isSeparator(current) || isLineEnding(current) -> break@loop
                    isControl(current) -> return null
                    current == '(' -> {
                        depth += 1
                        index += 1
                    }
                    current == ')' -> {
                        if (depth == 0) break@loop
                        depth -= 1
                        index += 1
                    }
                    else -> index += 1
                }
            }
            if (depth != 0) return null
            destination = unescape(source.substring(start, index))
        }

        // An empty destination is legal: `[x]()` and `[x](<>)` are links on the
        // desktop, and rejecting them would drop the label.
        val afterDestination = index
        index = skipSeparators(source, index) ?: return null
        if (index > afterDestination && index < source.length && source[index] in TITLE_OPENERS) {
            index = titleEnd(source, index) ?: return null
        }
        index = skipSeparators(source, index) ?: return null
        return if (index < source.length && source[index] == ')') {
            LinkTail(destination, index)
        } else {
            null
        }
    }

    /**
     * The index just past a title beginning at [from], or null when it never
     * closes — so `[x](/url "a" junk ")` is text, not a link that swallows
     * `junk`.
     */
    private fun titleEnd(source: String, from: Int): Int? {
        val open = source[from]
        val close = if (open == '(') ')' else open
        var index = from + 1
        while (index < source.length) {
            val current = source[index]
            if (current == '\\' && index + 1 < source.length && source[index + 1] in ESCAPABLE) {
                index += 2
                continue
            }
            if (current == close) return index + 1
            // A parenthesised title may hold neither bracket unescaped.
            if (open == '(' && current == '(') return null
            index += 1
        }
        return null
    }

    /**
     * The separators the link grammar allows between components: spaces, tabs,
     * and at most one line ending. Returns null when more than one line ending
     * was crossed — that is a blank line, which ends the link.
     *
     * Deliberately not `Char.isWhitespace()`, which also matches a non-breaking
     * space; CommonMark counts that as an ordinary character, so `[x](/url "t")`
     * written with a NBSP is one long destination, not a destination and a title.
     */
    private fun skipSeparators(source: String, from: Int): Int? {
        var index = from
        var lineEndings = 0
        while (index < source.length) {
            val current = source[index]
            when {
                isSeparator(current) -> index += 1
                current == '\r' -> {
                    lineEndings += 1
                    index += 1
                    if (index < source.length && source[index] == '\n') index += 1
                }
                current == '\n' -> {
                    lineEndings += 1
                    index += 1
                }
                else -> return if (lineEndings > 1) null else index
            }
        }
        return if (lineEndings > 1) null else index
    }

    private fun isSeparator(character: Char): Boolean = character == ' ' || character == '\t'

    private fun isLineEnding(character: Char): Boolean = character == '\n' || character == '\r'

    private fun isControl(character: Char): Boolean =
        character.code < 0x20 || character.code == 0x7F

    private val AUTOLINK_SCHEME = Regex("[A-Za-z][A-Za-z0-9+.-]{1,31}:")

    private val TITLE_OPENERS = setOf('"', '\'', '(')

    /** Backslash escapes are resolved in destinations, as CommonMark resolves them. */
    private fun unescape(source: String): String {
        if ('\\' !in source) return source
        val out = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            val current = source[index]
            if (current == '\\' && index + 1 < source.length && source[index + 1] in ESCAPABLE) {
                out.append(source[index + 1])
                index += 2
                continue
            }
            out.append(current)
            index += 1
        }
        return out.toString()
    }

    /** CommonMark: one space is stripped from each end when both are present. */
    private fun stripCodeSpacing(raw: String): String {
        if (raw.length >= 2 && raw.first() == ' ' && raw.last() == ' ' && raw.isNotBlank()) {
            return raw.substring(1, raw.length - 1)
        }
        return raw
    }

    private val ESCAPABLE: Set<Char> =
        "\\`*_{}[]()#+-.!|~<>\"'$%&,/:;=?@^".toSet()
}
