package bot.seira.companion.core

/** The format buttons of the message box, in the order desktop shows them. */
enum class ComposerFormat { BOLD, ITALIC, CODE, CODE_BLOCK, QUOTE, LIST, LINK }

/** The message text after a format button, and the selection to put back in the box. */
data class ComposerFormatEdit(val text: String, val start: Int, val end: Int)

/** The port of `src/lib/composer-format.ts` in seira-bot/seira: Markdown edits on the text in the message box. */
object ComposerFormats {
    private class Line(val start: Int, val end: Int, val text: String)

    private class LineMark(val line: Line, val column: Int, val length: Int, val prefix: String, val skip: Boolean) {
        val at get() = line.start + column
    }

    /** Not the underscores inside a word, such as snake_case. */
    private val ITALIC_MARK = Regex("""(?<![\p{L}\p{N}])_|_(?![\p{L}\p{N}])""")
    private val FENCE = Regex("""^ {0,3}(`{3,})([^`]*)$""")
    private val TICKS = Regex("`+")
    private val QUOTE_MARK = Regex("""^ {0,3}> ?""")
    private val LIST_LINE = Regex("""^((?: {0,3}> ?)*\s*)([-*+] )?""")

    /** The possessive runs match what desktop's pattern matches, without a deep match on a long message. */
    private val LINK = Regex("""(?<!!)\[((?:[^\[\]]++|\[[^\[\]]*+\])*+)\]\(((?:[^()\s]++|\([^()\s]*+\))*+)\)""")
    private val ADDRESS = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    /** Adds the Markdown of [format] to the selection, or removes it when the selection already has it. */
    fun apply(text: String, start: Int, end: Int, format: ComposerFormat): ComposerFormatEdit {
        val from = minOf(start, end)
        val to = maxOf(start, end)
        return when (format) {
            ComposerFormat.BOLD -> toggleMark(text, from, to, "**")
            ComposerFormat.ITALIC -> toggleMark(text, from, to, "_")
            ComposerFormat.CODE -> toggleMark(text, from, to, "`")
            ComposerFormat.CODE_BLOCK -> toggleCodeBlock(text, from, to)
            ComposerFormat.QUOTE, ComposerFormat.LIST -> toggleLinePrefix(text, from, to, format)
            ComposerFormat.LINK -> toggleLink(text, from, to)
        }
    }

    private fun toggleMark(text: String, from: Int, to: Int, mark: String): ComposerFormatEdit {
        val selected = text.substring(from, to)
        val trimmed = selected.trim()
        val size = mark.length
        if (trimmed.isEmpty()) {
            if (from == to && text.startsWith(mark, to)) {
                val before = text.substring(0, from)
                if (before.endsWith(mark)) {
                    return ComposerFormatEdit(before.dropLast(size) + text.substring(to + size), from - size, from - size)
                }
                // At the end of what was typed between the marks: go on after them, without the format.
                val line = before.substringAfterLast('\n')
                val parts = if (mark == "_") line.split(ITALIC_MARK) else line.split(mark)
                if (parts.size % 2 == 0) return ComposerFormatEdit(text, to + size, to + size)
            }
            return ComposerFormatEdit(text.substring(0, to) + mark + mark + text.substring(to), to + size, to + size)
        }
        val innerFrom = from + selected.indexOf(trimmed)
        val innerTo = innerFrom + trimmed.length
        val before = text.substring(0, innerFrom)
        val after = text.substring(innerTo)
        if (before.endsWith(mark) && after.startsWith(mark)) {
            return ComposerFormatEdit(before.dropLast(size) + trimmed + after.drop(size), innerFrom - size, innerTo - size)
        }
        if (trimmed.length >= size * 2 && trimmed.startsWith(mark) && trimmed.endsWith(mark)) {
            val bare = trimmed.substring(size, trimmed.length - size)
            return ComposerFormatEdit(before + bare + after, innerFrom, innerFrom + bare.length)
        }
        return ComposerFormatEdit(before + mark + trimmed + mark + after, innerFrom + size, innerTo + size)
    }

    private fun linesOf(text: String): List<Line> {
        var start = 0
        return text.split('\n').map { line ->
            Line(start, start + line.length, line).also { start = it.end + 1 }
        }
    }

    /** The first and last line of the closed code block that holds the whole selection. */
    private fun codeBlockAround(text: String, from: Int, to: Int): Pair<Line, Line>? {
        var open: Line? = null
        var openTicks = 0
        for (line in linesOf(text)) {
            val (ticks, info) = FENCE.find(line.text)?.destructured ?: continue
            val first = open
            if (first == null) {
                open = line
                openTicks = ticks.length
            } else if (info.isBlank() && ticks.length >= openTicks) {
                if (first.start <= from && to <= line.end) return first to line
                open = null
            }
        }
        return null
    }

    private fun toggleCodeBlock(text: String, from: Int, to: Int): ComposerFormatEdit {
        codeBlockAround(text, from, to)?.let { (open, close) ->
            val bodyStart = open.end + 1
            val empty = bodyStart == close.start
            val body = if (empty) "" else text.substring(bodyStart, close.start - 1)
            val after = if (empty && close.end < text.length) close.end + 1 else close.end
            fun place(at: Int) = open.start + (at - bodyStart).coerceIn(0, body.length)
            return ComposerFormatEdit(text.substring(0, open.start) + body + text.substring(after), place(from), place(to))
        }
        val selected = text.substring(from, to)
        val blank = selected.isBlank()
        // Empty lines before the selected text stay outside the block; the indent of its first line goes in.
        val lead = if (blank) selected.length else selected.takeWhile { it.isWhitespace() }.lastIndexOf('\n') + 1
        var bodyFrom = from + lead
        val bodyTo = if (blank) bodyFrom else from + selected.trimEnd().length
        val lineStart = text.substring(0, bodyFrom).lastIndexOf('\n') + 1
        if (!blank && text.substring(lineStart, bodyFrom).isBlank()) bodyFrom = lineStart
        val body = text.substring(bodyFrom, bodyTo)
        val fence = "`".repeat(maxOf(2, TICKS.findAll(body).maxOfOrNull { it.value.length } ?: 0) + 1)
        val before = text.substring(0, bodyFrom)
        val after = text.substring(bodyTo)
        val opening = (if (before.isEmpty() || before.endsWith('\n')) "" else "\n") + fence + "\n"
        val closing = "\n" + fence + (if (after.isEmpty() || after.startsWith('\n')) "" else "\n")
        val start = before.length + opening.length
        return ComposerFormatEdit(before + opening + body + closing + after, start, start + body.length)
    }

    private fun toggleLinePrefix(text: String, from: Int, to: Int, format: ComposerFormat): ComposerFormatEdit {
        // A selection that ends with a new line does not take in the line after it.
        val last = if (to > from && text[to - 1] == '\n') to - 1 else to
        val touched = linesOf(text).filter { it.end >= from && it.start <= last }
        val marks = touched.map { line ->
            if (format == ComposerFormat.QUOTE) {
                LineMark(line, 0, QUOTE_MARK.find(line.text)?.value?.length ?: 0, "> ", skip = false)
            } else {
                val (indent, bullet) = LIST_LINE.find(line.text)!!.destructured
                LineMark(line, indent.length, bullet.length, "- ", skip = touched.size > 1 && line.text.length == indent.length)
            }
        }.filterNot { it.skip }
        val remove = marks.isNotEmpty() && marks.all { it.length > 0 }
        val edits = marks.filter { remove || format == ComposerFormat.QUOTE || it.length == 0 }
        fun move(at: Int) = edits.fold(at) { moved, mark ->
            when {
                at < mark.at -> moved
                remove -> moved - minOf(mark.length, at - mark.at)
                else -> moved + mark.prefix.length
            }
        }
        val next = StringBuilder(text)
        edits.asReversed().forEach { mark ->
            if (remove) next.delete(mark.at, mark.at + mark.length) else next.insert(mark.at, mark.prefix)
        }
        return ComposerFormatEdit(next.toString(), move(from), move(to))
    }

    private fun toggleLink(text: String, from: Int, to: Int): ComposerFormatEdit {
        for (match in LINK.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            // A caret beside a link is not in it, so the next press starts a new one.
            if (if (from == to) from <= start || to >= end else from < start || to > end) continue
            val (label, address) = match.destructured
            val kept = label.ifEmpty { address }
            return ComposerFormatEdit(text.substring(0, start) + kept + text.substring(end), start, start + kept.length)
        }
        val selected = text.substring(from, to)
        val trimmed = selected.trim()
        val innerFrom = if (trimmed.isEmpty()) to else from + selected.indexOf(trimmed)
        val innerTo = innerFrom + trimmed.length
        val address = ADDRESS.matches(trimmed)
        val link = if (address) "[]($trimmed)" else "[$trimmed]()"
        val caret = if (address || trimmed.isEmpty()) innerFrom + 1 else innerTo + 3
        return ComposerFormatEdit(text.substring(0, innerFrom) + link + text.substring(innerTo), caret, caret)
    }
}
