package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The port of `ios/Tests/CompanionCoreTests/MarkdownAutolinksTests.swift`. Path cases come from `linkPlainPaths`. */
class MarkdownAutolinksTest {

    private fun targets(markdown: String): List<String> = MarkdownAutolinks.scan(markdown).map { it.target }

    // ---- Paths (shared cases) -------------------------------------------------

    @Test
    fun linksPosixWindowsAndUncPathsInProseKeepingSpelling() {
        assertEquals(listOf("/Users/me/reports/q3.md"), targets("I saved it to /Users/me/reports/q3.md, take a look."))
        assertEquals(
            listOf("""C:\Users\me\.seira\report.md"""),
            targets("""Written to C:\Users\me\.seira\report.md."""),
        )
        assertEquals(
            listOf("""\\fileserver\team\plans\roadmap.docx"""),
            targets("""It's on \\fileserver\team\plans\roadmap.docx now."""),
        )
    }

    @Test
    fun linksAPathInBackticksSpacesAndFoldersIncluded() {
        assertEquals(
            listOf("/Users/me/My Reports/q3 final.md"),
            targets("Open `/Users/me/My Reports/q3 final.md`."),
        )
        assertEquals(
            listOf("""\\fileserver\team\plans"""),
            targets("See `" + """\\fileserver\team\plans""" + "`"),
        )
        assertEquals(emptyList(), targets("Run `npm test` in `src`."))
    }

    @Test
    fun readsAPosixPathsMarkdownEscapesAsEscapes() {
        assertEquals(listOf("/tmp/out/my_notes.md"), targets("""Saved /tmp/out/my\_notes.md"""))
    }

    @Test
    fun leavesProseCodeBlocksAndExistingLinksAlone() {
        assertEquals(emptyList(), targets("Use and/or, see 1/2.5 or /etc alone."))
        assertEquals(emptyList(), targets("```\ncat /Users/me/notes.md\n```"))
        assertEquals(emptyList(), targets("[the report](/Users/me/report.md)"))
        assertEquals(emptyList(), targets("[see /Users/me/report.md](https://example.com/a)"))
    }

    @Test
    fun linksAWindowsPathInBackticksWithATrailingBackslashOrNone() {
        fun code(path: String) = targets("`$path`")
        assertEquals(listOf("""C:\Users\me\My Reports\q3 final.md"""), code("""C:\Users\me\My Reports\q3 final.md"""))
        assertEquals(listOf("""C:\Users\me\"""), code("""C:\Users\me\"""))
        assertEquals(emptyList(), code("""C:\"""))
        assertEquals(emptyList(), code("""C:\a\\b"""))
    }

    @Test
    fun answersAnAttackStringInUnder500Ms() {
        val attacks = listOf(
            """A:\""" + """\[""".repeat(30_000),
            """A:\x""" + """\x""".repeat(30_000) + """\\""",
            """A:\""" + """a\""".repeat(30_000) + """\\""",
        )
        for (attack in attacks) {
            val started = System.nanoTime()
            targets("`$attack`")
            assertTrue((System.nanoTime() - started) / 1_000_000 < 500)
        }
    }

    // ---- Web addresses --------------------------------------------------------

    @Test
    fun linksAPlainWebAddressAndKeepsTrailingPunctuationOut() {
        assertEquals(listOf("https://example.com/docs"), targets("See https://example.com/docs for more."))
        assertEquals(listOf("https://example.com/docs"), targets("Open https://example.com/docs."))
        assertEquals(listOf("https://example.com/a?b=1"), targets("Is it https://example.com/a?b=1?"))
        assertEquals(listOf("http://example.com"), targets("Go to http://example.com, then stop."))
        assertEquals(listOf("https://example.com/a"), targets("**https://example.com/a**"))
        assertEquals(listOf("https://example.com/a"), targets("Done: https://example.com/a; next."))
    }

    @Test
    fun balancesParenthesesAtTheEndOfAnAddress() {
        assertEquals(listOf("https://example.com/a_(b)"), targets("See https://example.com/a_(b)."))
        assertEquals(listOf("https://example.com/a"), targets("(see https://example.com/a)"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), targets("https://en.wikipedia.org/wiki/Foo_(bar)"))
    }

    @Test
    fun trimsALongRunOfClosingParenthesesQuickly() {
        val started = System.nanoTime()
        val found = targets("See https://example.com/a" + ")".repeat(20_000))
        assertEquals(listOf("https://example.com/a"), found)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 500)
    }

    @Test
    fun startsAnAddressOnlyAfterABoundary() {
        assertEquals(emptyList(), targets("xhttps://example.com"))
        assertEquals(emptyList(), targets("see ftp://example.com"))
        assertEquals(emptyList(), targets("see https://localhost/a"))
        assertEquals(emptyList(), targets("see https://exa_mple.com/a"))
        assertEquals(listOf("https://example.com"), targets("(https://example.com)"))
    }

    @Test
    fun leavesAddressesInCodeLinksAndAngleAutolinksAlone() {
        assertEquals(emptyList(), targets("Run `curl https://example.com/a` now."))
        assertEquals(emptyList(), targets("```\ncurl https://example.com/a\n```"))
        assertEquals(emptyList(), targets("[docs](https://example.com/a)"))
        assertEquals(emptyList(), targets("[https://example.com/a](https://example.com/b)"))
        assertEquals(emptyList(), targets("<https://example.com/a>"))
        assertEquals(emptyList(), targets("![chart](https://example.com/a.png)"))
    }

    @Test
    fun doesNotLinkAFilePathInsideAnAddress() {
        assertEquals(listOf("https://example.com/x|y"), targets("See https://example.com/x|y now"))
        assertEquals(listOf("https://example.com/docs/guide.md"), targets("See https://example.com/docs/guide.md for more."))
    }

    @Test
    fun linksAddressesAndPathsInOneSentence() {
        assertEquals(
            listOf("https://example.com/a", "/tmp/out/r.md"),
            targets("Read https://example.com/a and /tmp/out/r.md."),
        )
    }

    // ---- An address in backticks ----------------------------------------------

    @Test
    fun linksACodeSpanThatIsWhollyOneAddress() {
        for (address in listOf(
            "https://example.com/page",
            "http://example.com",
            "https://example.com:8443/a?b=1&c=2#top",
            "https://example.com/wiki/Foo_(bar)",
            "https://example.com/a_",
            "https://example.com/~~a~~b",
            "https://web.archive.org/web/2026/https://example.com",
            "HTTPS://Example.com/A",
        )) {
            val match = MarkdownAutolinks.scan("Open `$address`.").single()
            assertEquals(address, match.target)
            assertEquals(MarkdownAutolinks.Kind.WEB, match.kind)
            assertTrue(match.code)
        }
        assertEquals(listOf("https://example.com/a"), targets("`` https://example.com/a ``"))
        assertEquals("Open [`https://example.com/a`](<https://example.com/a>)", MarkdownAutolinks.rewrite("Open `https://example.com/a`"))
    }

    @Test
    fun leavesACodeSpanWithAnythingElseAlone() {
        for (code in listOf(
            "curl https://example.com",
            "https://a.example https://b.example",
            "https://a.example,https://b.example",
            "https://a.example;https://b.example",
            "ftp://example.com/a",
            "https://a.example/1,https://b.example/2",
            "https://example.com:443@b.example/a",
            "javascript:alert(1)",
            "mailto:a@example.com",
            "https://",
            "https://localhost:3000",
            "https://example.com/<id>",
            "https://example.com/{id}",
            "https://example.com@b.example/a",
            "https://exa_mple.com/a",
            "(https://example.com/a)",
            "example.com/a",
        )) {
            assertEquals(emptyList(), targets("Use `$code` now."), code)
        }
        assertEquals(emptyList(), targets("```\nhttps://example.com/a\n```"))
    }

    // ---- Text shown as typed --------------------------------------------------

    @Test
    fun findsTheAddressesInTextThatIsNotMarkdown() {
        val cases = listOf(
            "See https://example.com/a." to listOf("https://example.com/a"),
            "**https://example.com/a** and `https://b.example/c`" to listOf("https://example.com/a", "https://b.example/c"),
            "[docs](https://example.com/a_(b)) <https://b.example>" to listOf("https://example.com/a_(b)", "https://b.example"),
            "[https://a.example/x](https://b.example/y)" to listOf("https://a.example/x", "https://b.example/y"),
            "{\"url\":\"https://example.com/a\",\"n\":1}" to listOf("https://example.com/a"),
            "https://a.example/1,https://b.example/2;https://c.example" to listOf("https://a.example/1", "https://b.example/2", "https://c.example"),
            "Link:https://example.com/a\nlihat\uFF1Ahttps://b.example" to listOf("https://example.com/a", "https://b.example"),
            "curl -X POST https://example.com/a?b[]=1" to listOf("https://example.com/a?b[]=1"),
            "| https://example.com/a|next |" to listOf("https://example.com/a"),
            "xhttps://example.com ftp://example.com https://localhost/a /tmp/a/b.md example.com" to emptyList<String>(),
            "\u201Chttps://a.example/x\u201D {https://b.example/y}" to listOf("https://a.example/x", "https://b.example/y"),
            "\u300Chttps://a.example\u300D\u3067\u3059 https://b.example/{id}" to listOf("https://a.example", "https://b.example/{id}"),
            "https://a.example\\@b.example/c" to listOf("https://a.example"),
            "No address here: **bold** and `code`" to emptyList<String>(),
        )
        for ((source, expected) in cases) {
            assertEquals(expected, MarkdownAutolinks.plainLinks(source).map { source.substring(it.start, it.end) }, source)
        }
    }

    @Test
    fun encodesTheAddressThatATapOpens() {
        assertEquals(
            listOf(MarkdownAutolinks.PlainLink(3, 28, "https://example.com/a%5Bb%5Dc")),
            MarkdownAutolinks.plainLinks("go https://example.com/a[b]c now"),
        )
    }

    @Test
    fun readsALongPasteOfAddressesQuickly() {
        for (piece in listOf("https://a.example/1,", "https://x,", "(https://a.example)", "https://a.example/](")) {
            val started = System.nanoTime()
            MarkdownAutolinks.plainLinks(piece.repeat(32_000 / piece.length))
            targets("`" + piece.repeat(32_000 / piece.length) + "`")
            assertTrue((System.nanoTime() - started) / 1_000_000 < 500, piece)
        }
    }

    // ---- Rewrite --------------------------------------------------------------

    @Test
    fun rewritesEachMatchAsAnExplicitLink() {
        assertEquals(
            "See [https://example.com/a](<https://example.com/a>).",
            MarkdownAutolinks.rewrite("See https://example.com/a."),
        )
        assertEquals(
            "Open [`/Users/me/My Reports/q3.md`](</Users/me/My Reports/q3.md>)",
            MarkdownAutolinks.rewrite("Open `/Users/me/My Reports/q3.md`"),
        )
        assertEquals(
            """Saved [C:\\Users\\me\\r.md](<C:\\Users\\me\\r.md>)""",
            MarkdownAutolinks.rewrite("""Saved C:\Users\me\r.md"""),
        )
    }

    @Test
    fun encodesCharactersAUriParserRejects() {
        assertEquals("https://example.com/a%20b%7Cc", MarkdownAutolinks.encodeWeb("https://example.com/a b|c"))
        assertEquals("https://example.com/100%25", MarkdownAutolinks.encodeWeb("https://example.com/100%"))
        assertEquals("https://example.com/a%20b", MarkdownAutolinks.encodeWeb("https://example.com/a%20b"))
    }

    @Test
    fun leavesAnUnfinishedLinkAndTheTextAfterItAlone() {
        val source = "[docs](https://exam and https://example.com/a"
        assertEquals(source, MarkdownAutolinks.rewrite(source))
    }

    @Test
    fun walksALongRunOfOpeningBracketsOnce() {
        val started = System.nanoTime()
        val source = "[".repeat(90_000) + " see https://example.com/a"
        assertEquals(listOf("https://example.com/a"), targets(source))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 500)
    }

    @Test
    fun doesNotStartAPosixPathAfterAPlusOrAnEscapedStar() {
        assertEquals(emptyList(), targets("x+/a/b.md"))
        assertEquals(emptyList(), targets("""\*/a/b.md"""))
        assertEquals(listOf("/a/b.md"), targets("(/a/b.md)"))
    }

    @Test
    fun keepsABackslashFromBreakingTheLabel() {
        assertEquals(
            """[https://e.com/a\]b](<https://e.com/a%5C%5Db>)""",
            MarkdownAutolinks.rewrite("""https://e.com/a\]b"""),
        )
        assertEquals(
            """[https://e.com/a\\](<https://e.com/a%5C>)""",
            MarkdownAutolinks.rewrite("""https://e.com/a\"""),
        )
    }

    @Test
    fun escapesAnAmpersandInAWindowsLabel() {
        val rewritten = MarkdownAutolinks.rewrite("""See C:\a\&copy;.md""")
        assertTrue(rewritten.startsWith("""See [C:\\a\\\&copy;.md]("""), rewritten)
    }

    @Test
    fun doesNotTreatAWindowsPathAsAnAngleAutolink() {
        assertEquals(listOf("""C:\Users\me\r.md"""), targets("""<C:\Users\me\r.md>"""))
        assertEquals(emptyList(), targets("<https://example.com/a>"))
    }

    @Test
    fun leavesAMatchAfterAnExclamationMarkAsText() {
        assertEquals(emptyList(), targets("Done!/a/b.md"))
        assertEquals(emptyList(), targets("Done!`/a/b.md`"))
    }

    @Test
    fun givesNoLinkToAPathWithAControlCharacter() {
        assertEquals(emptyList(), targets("`/a/b\tc.md`"))
        assertEquals(emptyList(), targets("`/a/b\u0000c.md`"))
    }

    // ---- Slack link markup (seira markdown-slack-links) -------------------------

    @Test
    fun linksASlackLabelToItsAddress() {
        assertEquals("See [docs](<https://example.com/docs>) now.", MarkdownAutolinks.rewrite("See <https://example.com/docs|docs> now."))
        assertEquals(
            "See [the full docs](<https://example.com/docs?a=1&b=2>) now.",
            MarkdownAutolinks.rewrite("See <https://example.com/docs?a=1&b=2|the full docs> now."),
        )
    }

    @Test
    fun linksTwoSlackMarkupsInOneLine() {
        assertEquals(
            "[one](<https://a.example>) and [two words](<https://b.example>)",
            MarkdownAutolinks.rewrite("<https://a.example|one> and <https://b.example|two words>"),
        )
    }

    @Test
    fun leavesALinkWithABracketInAnAddressInItsLabelAsTyped() {
        val source = "[<https://a.b/]>](https://c.d)"
        assertEquals(source, MarkdownAutolinks.rewrite(source))
    }

    @Test
    fun leavesASlackLabelWithABacktickAsTyped() {
        for (source in listOf("<https://a.example|``>", "<https://a.example|run `it`>")) {
            assertEquals(source, MarkdownAutolinks.rewrite(source))
        }
    }

    @Test
    fun showsASlackLabelAsPlainText() {
        assertEquals("[\\*not bold\\*](<https://a.example>)", MarkdownAutolinks.rewrite("<https://a.example|*not bold*>"))
        assertEquals("[a \\[b\\]](<https://a.example>)", MarkdownAutolinks.rewrite("<https://a.example| a [b] >"))
    }

    @Test
    fun leavesOtherAngleMarkupAsItWas() {
        for (text in listOf(
            "See <https://example.com> now.",
            "Bad <javascript:alert(1)|click me>",
            "Bad <ftp://example.com|files>",
            "Open <https://example.com|> now",
            "Open <https://example.com|   > now",
            "Open <https://example.com|two\nlines>",
            "Inline `<https://example.com|x y>` code",
            "<https://example.com|<b>x</b>>",
        )) {
            assertTrue(MarkdownAutolinks.scan(text).none { it.label != null }, text)
        }
    }
}
