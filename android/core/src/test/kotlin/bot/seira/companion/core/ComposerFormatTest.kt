package bot.seira.companion.core

import bot.seira.companion.core.ComposerFormat.BOLD
import bot.seira.companion.core.ComposerFormat.CODE
import bot.seira.companion.core.ComposerFormat.CODE_BLOCK
import bot.seira.companion.core.ComposerFormat.ITALIC
import bot.seira.companion.core.ComposerFormat.LINK
import bot.seira.companion.core.ComposerFormat.LIST
import bot.seira.companion.core.ComposerFormat.QUOTE
import kotlin.test.Test
import kotlin.test.assertEquals

/** The cases of desktop's `composer-format.test.ts`. `«` and `»` mark the selection, `|` a caret. */
class ComposerFormatTest {
    private fun press(marked: String, format: ComposerFormat): String {
        val caret = marked.indexOf('|')
        val text = marked.replace(Regex("[«»|]"), "")
        val start = if (caret >= 0) caret else marked.indexOf('«')
        val end = if (caret >= 0) caret else marked.indexOf('»') - 1
        return show(ComposerFormats.apply(text, start, end, format))
    }

    private fun show(edit: ComposerFormatEdit): String = with(edit) {
        if (start == end) {
            text.substring(0, start) + "|" + text.substring(start)
        } else {
            text.substring(0, start) + "«" + text.substring(start, end) + "»" + text.substring(end)
        }
    }

    private fun check(format: ComposerFormat, before: String, after: String) =
        assertEquals(after, press(before, format), "$format on $before")

    @Test
    fun `the buttons are in desktop's order`() {
        assertEquals(listOf(BOLD, ITALIC, CODE, CODE_BLOCK, QUOTE, LIST, LINK), ComposerFormat.entries.toList())
    }

    @Test
    fun `each format goes on and a second press removes it`() {
        listOf(
            Triple(BOLD, "a «big» dog", "a **«big»** dog"),
            Triple(BOLD, "hi |", "hi **|**"),
            Triple(ITALIC, "a «big» dog", "a _«big»_ dog"),
            Triple(ITALIC, "|", "_|_"),
            Triple(CODE, "run «ls» now", "run `«ls»` now"),
            Triple(CODE, "|", "`|`"),
            Triple(CODE_BLOCK, "«ls\ncd»", "```\n«ls\ncd»\n```"),
            Triple(CODE_BLOCK, "one\n«  two»\nthree", "one\n```\n«  two»\n```\nthree"),
            Triple(CODE_BLOCK, "|", "```\n|\n```"),
            Triple(QUOTE, "«one\n\ntwo»\nthree", "> «one\n> \n> two»\nthree"),
            Triple(QUOTE, "one\nt|wo", "one\n> t|wo"),
            Triple(QUOTE, "|", "> |"),
            Triple(LIST, "«one\ntwo»\nthree", "- «one\n- two»\nthree"),
            Triple(LIST, "one\nt|wo", "one\n- t|wo"),
            Triple(LIST, "|", "- |"),
            Triple(LIST, "> o|ne", "> - o|ne"),
            Triple(LINK, "|", "[|]()"),
        ).forEach { (format, before, after) ->
            check(format, before, after)
            check(format, after, before)
        }
    }

    @Test
    fun `spaces at the edge of the selection stay outside the marks`() {
        check(BOLD, "a« big »dog", "a **«big»** dog")
        check(ITALIC, "a«  »b", "a  _|_b")
    }

    @Test
    fun `marks inside the selection go too`() {
        check(BOLD, "a «**big**» dog", "a «big» dog")
    }

    @Test
    fun `bold marks are not italic marks`() {
        check(ITALIC, "a **«big»** dog", "a **_«big»_** dog")
    }

    @Test
    fun `a backwards selection works`() {
        assertEquals("a `«dog»`", show(ComposerFormats.apply("a dog", 5, 2, CODE)))
    }

    @Test
    fun `a second press at the end of what was typed between the marks goes on after them`() {
        check(BOLD, "a **word|**", "a **word**|")
        check(ITALIC, "_word|_ b", "_word_| b")
        check(CODE, "`a` `ls|`", "`a` `ls`|")
        check(BOLD, "x |**word**", "x **|****word**")
        check(ITALIC, "snake|_case", "snake_|__case")
        check(ITALIC, "snake_case _word|_", "snake_case _word_|")
        check(ITALIC, "_snake_case|_", "_snake_case_|")
        check(ITALIC, "a_b|_c", "a_b_|__c")
        check(BOLD, "**open\nword|**", "**open\nword**|****")
    }

    @Test
    fun `a code block goes on lines of its own when the selection is inside a line`() {
        check(CODE_BLOCK, "run «ls» now", "run \n```\n«ls»\n```\n now")
        check(CODE_BLOCK, "run |now", "run \n```\n|\n```\nnow")
    }

    @Test
    fun `a code block leaves empty lines before the selected text outside`() {
        check(CODE_BLOCK, "a«\n\n  ls\n»b", "a\n\n```\n«  ls»\n```\nb")
    }

    @Test
    fun `a code block takes a longer fence around text that has one`() {
        check(CODE_BLOCK, "«```\nls\n``` x»", "````\n«```\nls\n``` x»\n````")
    }

    @Test
    fun `a code block is removed from a caret, a part of the code, or the fences in the selection`() {
        check(CODE_BLOCK, "a\n```js\none\nt|wo\n```\nb", "a\none\nt|wo\nb")
        check(CODE_BLOCK, "«```\none\n```»", "«one»")
    }

    @Test
    fun `a second block starts on the line after a closed one`() {
        check(CODE_BLOCK, "```\nls\n```\n|", "```\nls\n```\n```\n|\n```")
        check(CODE_BLOCK, "```\nls\n```\n|cd", "```\nls\n```\n```\n|\n```\ncd")
        check(CODE_BLOCK, "```\nls\n```|", "ls|")
    }

    @Test
    fun `an unclosed fence is left alone`() {
        check(CODE_BLOCK, "```\n«one»", "```\n```\n«one»\n```")
    }

    @Test
    fun `quote and list leave the line after the selection alone when it ends with a new line`() {
        assertEquals("- one\ntwo", ComposerFormats.apply("one\ntwo", 0, 4, LIST).text)
        assertEquals("> one\ntwo", ComposerFormats.apply("one\ntwo", 0, 4, QUOTE).text)
    }

    @Test
    fun `list marks only the lines without a mark, skips empty lines and keeps the indent`() {
        check(LIST, "«- one\n\n  two»", "«- one\n\n  - two»")
    }

    @Test
    fun `marks that the selection starts inside of go too`() {
        check(QUOTE, "«> one\n> two»", "«one\ntwo»")
        check(LIST, "«* one»", "«one»")
    }

    @Test
    fun `a link puts the caret where the address goes, and a second press gives the text back`() {
        check(LINK, "see «the docs» now", "see [the docs](|) now")
        check(LINK, "see [the docs](|) now", "see «the docs» now")
    }

    @Test
    fun `a selected address becomes the address, with the caret in the text`() {
        check(LINK, "«https://example.com/a_(b)»", "[|](https://example.com/a_(b))")
        check(LINK, "[|](https://example.com/a_(b))", "«https://example.com/a_(b)»")
    }

    @Test
    fun `a link that is selected whole goes, and a new one starts right after a link`() {
        check(LINK, "«[docs](https://example.com)»", "«docs»")
        check(LINK, "[docs](https://example.com)|", "[docs](https://example.com)[|]()")
    }

    @Test
    fun `an image is not a link`() {
        check(LINK, "![a|b](c)", "![a[|]()b](c)")
    }

    @Test
    fun `a long message does not run out of stack`() {
        val long = "word ".repeat(40_000)
        ComposerFormat.entries.forEach { ComposerFormats.apply("[$long$long](", 5, 9, it) }
        assertEquals("«$long»", press("«[$long](https://example.com)»", LINK))
    }
}
