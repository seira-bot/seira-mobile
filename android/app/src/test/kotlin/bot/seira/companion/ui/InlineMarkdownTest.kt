package bot.seira.companion.ui

import bot.seira.companion.core.LocalMessageLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The inline pass renders every bot message, so it gets the thorough tests.
 *
 * The supported set mirrors Foundation's `.inlineOnlyPreservingWhitespace`, which
 * is what `ios/App/MarkdownText.swift` hands its runs to: bold, italic, code
 * spans, links. `~~` marks a spoiler, as on the desktop.
 */
class InlineMarkdownTest {

    private fun styles(source: String): List<Pair<String, Set<InlineStyle>>> =
        InlineMarkdown.parse(source).map { it.text to it.styles }

    @Test
    fun `plain text is one unstyled run`() {
        assertEquals(listOf("hello there" to emptySet<InlineStyle>()), styles("hello there"))
    }

    @Test
    fun `empty source produces nothing`() {
        assertEquals(emptyList(), InlineMarkdown.parse(""))
    }

    @Test
    fun `double asterisks are bold`() {
        assertEquals(
            listOf("a " to emptySet(), "b" to setOf(InlineStyle.BOLD), " c" to emptySet()),
            styles("a **b** c"),
        )
    }

    @Test
    fun `single asterisks are italic`() {
        assertEquals(listOf("b" to setOf(InlineStyle.ITALIC)), styles("*b*"))
    }

    @Test
    fun `triple asterisks are bold and italic`() {
        assertEquals(
            listOf("b" to setOf(InlineStyle.BOLD, InlineStyle.ITALIC)),
            styles("***b***"),
        )
    }

    @Test
    fun `underscores emphasise like asterisks`() {
        assertEquals(listOf("b" to setOf(InlineStyle.ITALIC)), styles("_b_"))
        assertEquals(listOf("b" to setOf(InlineStyle.BOLD)), styles("__b__"))
    }

    @Test
    fun `underscores inside a word are literal`() {
        assertEquals(listOf("snake_case_name" to emptySet<InlineStyle>()), styles("snake_case_name"))
    }

    @Test
    fun `emphasis nests`() {
        assertEquals(
            listOf(
                "bold " to setOf(InlineStyle.BOLD),
                "and italic" to setOf(InlineStyle.BOLD, InlineStyle.ITALIC),
            ),
            styles("**bold *and italic***"),
        )
    }

    @Test
    fun `a double tilde is a spoiler`() {
        assertEquals(
            listOf(InlineSpan("gone", spoiler = 0), InlineSpan(" here")),
            InlineMarkdown.parse("~~gone~~ here"),
        )
    }

    @Test
    fun `each spoiler has its own number and may hold styled text`() {
        assertEquals(
            listOf(
                InlineSpan("a ", spoiler = 0),
                InlineSpan("b", setOf(InlineStyle.BOLD), spoiler = 0),
                InlineSpan("c", spoiler = 1),
            ),
            InlineMarkdown.parse("~~a **b**~~ then ~~c~~").filter { it.spoiler != null },
        )
    }

    @Test
    fun `a lone tilde in a range is literal`() {
        assertEquals(listOf(InlineSpan("77~82 and 90~95")), InlineMarkdown.parse("77~82 and 90~95"))
    }

    @Test
    fun `an unclosed double tilde stays literal while a reply streams`() {
        assertEquals(listOf(InlineSpan("the answer is ~~for")), InlineMarkdown.parse("the answer is ~~for"))
        assertEquals(listOf(InlineSpan("the answer is ~~forty~")), InlineMarkdown.parse("the answer is ~~forty~"))
    }

    @Test
    fun `double tildes inside a link address do not close a spoiler`() {
        for (address in listOf("http://a/~~b", "<http://a/~~b c>", "http://a/ \"t~~u\"")) {
            val spans = InlineMarkdown.parse("~~see [x]($address) end~~")
            assertEquals("see x end", InlineMarkdown.plain(spans), address)
            assertEquals(listOf<Int?>(0, 0, 0), spans.map { it.spoiler }, address)
        }
        assertEquals("http://a/~~b", InlineMarkdown.parse("~~see [x](http://a/~~b) end~~")[1].link)
        assertEquals(
            listOf(InlineSpan("see <https://a/~~b> end", spoiler = 0)),
            InlineMarkdown.parse("~~see <https://a/~~b> end~~"),
        )
    }

    @Test
    fun `double tildes inside a plain address or path do not end a spoiler`() {
        for (address in listOf("https://example.com/~~b", "/tmp/~~a/b.txt")) {
            assertEquals(
                listOf(
                    InlineSpan("see ", spoiler = 0),
                    InlineSpan(address, link = address, spoiler = 0),
                    InlineSpan(" end", spoiler = 0),
                ),
                InlineMarkdown.parse("~~see $address end~~"),
            )
        }
        for (address in listOf("https://example.com/b", "/tmp/a/b.txt")) {
            val spans = InlineMarkdown.parse("~~$address~~ and ~~see $address~~ end")
            assertEquals("$address and see $address end", InlineMarkdown.plain(spans))
            assertEquals(" and  end", InlineMarkdown.plain(spans.filter { it.spoiler == null }))
        }
    }

    @Test
    fun `text right after a spoiler that ends in an address does not reveal it`() {
        for (source in listOf("~~secret https://example.com/a~~(note)", "~~secret /tmp/a~~/b.txt", "~~secret https://example.com/a~~\u2014then")) {
            val spans = InlineMarkdown.parse(source)
            assertTrue(InlineMarkdown.plain(spans.filter { it.spoiler == 0 }).startsWith("secret "), source)
            assertTrue("secret" !in InlineMarkdown.plain(spans.filter { it.spoiler == null }), source)
        }
    }

    @Test
    fun `a double tilde in code or a link address does not stand in for the closer`() {
        for (tail in listOf("`x~~`", "[x](http://a/~~b)", "<http://a/b~~>")) {
            val spans = InlineMarkdown.parse("~~secret https://example.com/a~~(note) $tail")
            assertTrue("secret" !in InlineMarkdown.plain(spans.filter { it.spoiler == null }), tail)
        }
    }

    @Test
    fun `a closer outside emphasis does not uncover a spoiler inside it`() {
        for (mark in listOf("*", "**", "_")) {
            val source = "$mark~~secret https://example.com/a~~(note) y$mark x~~"
            val spans = InlineMarkdown.parse(source)
            assertTrue("secret" !in InlineMarkdown.plain(spans.filter { it.spoiler == null }), source)
        }
    }

    @Test
    fun `a spoiler that closes inside an address shows no link markup and no second copy of the address`() {
        val cases = listOf(
            Triple("https://example.com/a", "(note)", ""),
            Triple("https://example.com/a", "/b", ""),
            Triple("/tmp/a.txt", "/b.txt", ""),
            Triple("https://example.com/a", "(note)", " then more"),
            Triple("https://one.example/x~~y https://example.com/a", "/b", ""),
        )
        for ((address, rest, after) in cases) {
            val source = "~~secret $address~~$rest$after"
            val spans = InlineMarkdown.parse(source)
            val linked = address.substringAfterLast(' ')
            assertEquals(InlineSpan(rest + after), spans.last(), source)
            assertEquals("secret $address", InlineMarkdown.plain(spans.dropLast(1)), source)
            assertTrue(spans.dropLast(1).all { it.spoiler == 0 }, source)
            assertEquals(InlineSpan(linked, link = linked, spoiler = 0), spans[spans.size - 2], source)
        }
        assertEquals(
            listOf(InlineSpan("secret /tmp/a", spoiler = 0), InlineSpan("/b.txt")),
            InlineMarkdown.parse("~~secret /tmp/a~~/b.txt"),
        )
    }

    @Test
    fun `an escape in an address that a spoiler closes in does not show`() {
        for ((address, shown) in listOf("a[1]" to "a[1]", "a\\~" to "a~", "a\\_b" to "a_b")) {
            val spans = InlineMarkdown.parse("~~secret https://example.com/$address~~/b")
            assertEquals(InlineSpan("/b"), spans.last(), address)
            assertEquals("secret https://example.com/$shown", InlineMarkdown.plain(spans.dropLast(1)), address)
            assertTrue(spans.dropLast(1).all { it.spoiler == 0 && it.link == null }, address)
        }
    }

    @Test
    fun `a spoiler wholly inside an address leaves no link that spells it out`() {
        assertEquals(
            listOf(
                InlineSpan("https://example.com/"),
                InlineSpan("secret", spoiler = 0),
                InlineSpan("/b"),
            ),
            InlineMarkdown.parse("https://example.com/~~secret~~/b"),
        )
    }

    @Test
    fun `a double tilde in an address that ends no spoiler keeps the whole link`() {
        for (address in listOf("https://example.com/a~~b", "/tmp/a~~/b.txt")) {
            assertEquals(
                listOf(InlineSpan("see "), InlineSpan(address, link = address)),
                InlineMarkdown.parse("see $address"),
            )
        }
    }

    @Test
    fun `an emphasis mark inside a plain address does not close the emphasis`() {
        assertEquals(
            listOf(InlineSpan("*see "), InlineSpan("https://example.com/a*b", link = "https://example.com/a*b")),
            InlineMarkdown.parse("*see https://example.com/a*b"),
        )
        val spans = InlineMarkdown.parse("*~~secret https://example.com/a*b~~c")
        assertEquals("*c", InlineMarkdown.plain(spans.filter { it.spoiler == null }))
    }

    @Test
    fun `nested links with emphasis marks are read quickly`() {
        val depth = 1500
        val source = "[".repeat(depth) + "x" + "](u)*".repeat(depth)
        val started = System.nanoTime()
        InlineMarkdown.parse(source)
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(millis < 2_000, "took $millis ms")
    }

    @Test
    fun `a spoiler stays hidden in a very deep link label`() {
        val depth = 150
        for (inner in listOf("~~secret~~", "[a](u~~)x~~secret~~")) {
            val spans = InlineMarkdown.parse("[".repeat(depth) + inner + "](u)".repeat(depth))
            assertTrue("secret" !in InlineMarkdown.plain(spans.filter { it.spoiler == null }), inner)
            assertTrue(spans.any { it.spoiler != null }, inner)
        }
    }

    @Test
    fun `spoilers that close inside addresses do not nest without limit`() {
        val spans = InlineMarkdown.parse("~~a ".repeat(2000) + "https://e.co/a~~b ".repeat(2000))
        val visible = InlineMarkdown.plain(spans.filter { it.spoiler == null })
        assertTrue("a " !in visible && "e.co" !in visible, visible.take(200))
        assertTrue(spans.any { it.spoiler != null })
    }

    @Test
    fun `an unmatched run of backticks does not uncover a spoiler`() {
        val text = "**``** ~~W ` y~~"
        for (source in listOf("`` ~~W ` y~~", text, "[".repeat(100) + text + "](u)".repeat(100))) {
            val spans = InlineMarkdown.parse(source)
            assertTrue("W" !in InlineMarkdown.plain(spans.filter { it.spoiler == null }), source)
            assertTrue(spans.any { it.spoiler != null }, source)
        }
    }

    @Test
    fun `backticks in a link label or address do not uncover a spoiler`() {
        for (source in listOf(
            "` ~~secret~~ <http://a.b|``>",
            "` ~~secret~~ <http://a.b|x `` y>",
            "~~[~~a ](h`z)`` ~~secret~~` ",
            "[<http://a.b/`>`](http://c.d)`~~secret~~`",
            "[[](`)`]()`~~secret~~`",
            "```[[**~~a~~~~b~~](h`z)`<tp:]>](h``z)](u)`~~secret~~`<http://q.c/",
            "[<https://a.b/]>](https://c.d)~~secret~~",
        )) {
            val spans = InlineMarkdown.parse(source)
            assertTrue("secret" !in InlineMarkdown.plain(spans.filter { it.spoiler == null }), source)
            assertTrue(spans.any { it.spoiler != null }, source)
        }
    }

    @Test
    fun `emphasis and links do not cut a spoiler`() {
        for ((source, shown) in listOf(
            "*~~code 2*3 secret~~*" to "",
            "*~~secret* word~~" to "*",
            "_~~secret_ word~~" to "_",
            "**~~secret** word~~" to "**",
            "[~~secret](http://a.co) word~~" to "[",
        )) {
            val spans = InlineMarkdown.parse(source)
            assertEquals(shown, InlineMarkdown.plain(spans.filter { it.spoiler == null }), source)
            assertTrue(spans.any { it.spoiler != null }, source)
        }
    }

    @Test
    fun `emphasis around a whole spoiler still applies`() {
        val spans = InlineMarkdown.parse("*a ~~b*c~~ d*")
        assertEquals("a b*c d", InlineMarkdown.plain(spans))
        assertTrue(spans.all { InlineStyle.ITALIC in it.styles })
        assertEquals("b*c", InlineMarkdown.plain(spans.filter { it.spoiler != null }))
    }

    @Test
    fun `an address that is not a link does not hide a spoiler closer`() {
        for (source in listOf(
            "~~secret [x](<a)~~ and b > c)",
            "~~secret [x](<b<c)~~ d>)",
            "~~secret [x](<a) b~~> c) z",
            "~~secret [1](see page 2~~)",
            "~~secret <3:x~~>",
            "~~secret a](b~~)",
        )) {
            val shown = InlineMarkdown.plain(InlineMarkdown.parse(source).filter { it.spoiler == null })
            assertTrue("secret" !in shown, "$source: $shown")
        }
    }

    @Test
    fun `a long message with many links is read quickly`() {
        val depth = 1000
        val source = "[".repeat(depth) + "[x](".repeat(depth) + "](u)*".repeat(depth)
        val started = System.nanoTime()
        InlineMarkdown.parse(source)
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(millis < 10_000, "took $millis ms")
    }

    @Test
    fun `double tildes inside a link address do not open a spoiler`() {
        assertEquals(
            listOf(
                InlineSpan("a", link = "https://example.com/~~b~~"),
                InlineSpan(" <https://example.com/~~c~~>"),
            ),
            InlineMarkdown.parse("[a](https://example.com/~~b~~) <https://example.com/~~c~~>"),
        )
        assertEquals(
            listOf(InlineSpan("~~one "), InlineSpan("x", link = "http://a/~~b")),
            InlineMarkdown.parse("~~one [x](http://a/~~b)"),
        )
    }

    @Test
    fun `double tildes in a link label or after a half-typed link still count`() {
        assertEquals(
            listOf(InlineSpan("a [b", spoiler = 0), InlineSpan(" c](http://a)")),
            InlineMarkdown.parse("~~a [b~~ c](http://a)"),
        )
        assertEquals(
            listOf(InlineSpan("b", link = "http://a", spoiler = 0)),
            InlineMarkdown.parse("[~~b~~](http://a)"),
        )
        assertEquals(
            listOf(InlineSpan("see [x](http://a/", spoiler = 0), InlineSpan("b")),
            InlineMarkdown.parse("~~see [x](http://a/~~b"),
        )
        assertEquals(listOf(InlineSpan("a ~~ b", spoiler = 0)), InlineMarkdown.parse("""~~a \~~ b~~"""))
    }

    @Test
    fun `an emphasis mark inside a link address does not close the emphasis`() {
        val spans = InlineMarkdown.parse("*see [x](http://a/*b) end*")
        assertEquals("see x end", InlineMarkdown.plain(spans))
        assertTrue(spans.all { InlineStyle.ITALIC in it.styles })
    }

    @Test
    fun `double tildes inside code are not a spoiler`() {
        assertEquals(
            listOf(InlineSpan("~~a~~", setOf(InlineStyle.CODE))),
            InlineMarkdown.parse("`~~a~~`"),
        )
    }

    @Test
    fun `a single tilde is literal`() {
        assertEquals(listOf("~home" to emptySet<InlineStyle>()), styles("~home"))
    }

    @Test
    fun `code spans are monospaced and not reparsed`() {
        assertEquals(
            listOf("**not bold**" to setOf(InlineStyle.CODE)),
            styles("`**not bold**`"),
        )
    }

    @Test
    fun `double backticks let a backtick appear inside`() {
        assertEquals(listOf("a ` b" to setOf(InlineStyle.CODE)), styles("``a ` b``"))
    }

    @Test
    fun `one space is stripped from each end of a code span`() {
        assertEquals(listOf("`" to setOf(InlineStyle.CODE)), styles("`` ` ``"))
    }

    @Test
    fun `links carry a destination`() {
        val spans = InlineMarkdown.parse("see [the docs](https://example.com/a) now")
        assertEquals("the docs", spans[1].text)
        assertEquals("https://example.com/a", spans[1].link)
        assertNull(spans[0].link)
    }

    @Test
    fun `link titles are dropped`() {
        val spans = InlineMarkdown.parse("[x](https://example.com \"Title\")")
        assertEquals("https://example.com", spans.single().link)
    }

    @Test
    fun `angle bracket link destinations are unwrapped`() {
        val spans = InlineMarkdown.parse("[x](<https://example.com/a b>)")
        assertEquals("https://example.com/a b", spans.single().link)
    }

    @Test
    fun `link labels may carry emphasis`() {
        val spans = InlineMarkdown.parse("[**bold link**](https://example.com)")
        assertEquals("bold link", spans.single().text)
        assertEquals(setOf(InlineStyle.BOLD), spans.single().styles)
        assertEquals("https://example.com", spans.single().link)
    }

    @Test
    fun `escaped punctuation is literal`() {
        assertEquals(listOf("*not italic*" to emptySet<InlineStyle>()), styles("\\*not italic\\*"))
    }

    // Streaming: a reply grows one character at a time, and every prefix has to
    // render as the characters typed so far.

    @Test
    fun `an unterminated bold marker is literal`() {
        assertEquals(listOf("**half" to emptySet<InlineStyle>()), styles("**half"))
    }

    @Test
    fun `an unterminated code span is literal`() {
        assertEquals(listOf("`half" to emptySet<InlineStyle>()), styles("`half"))
    }

    @Test
    fun `an unterminated link is literal`() {
        assertEquals(listOf("[label](https://ex" to emptySet<InlineStyle>()), styles("[label](https://ex"))
        assertEquals(listOf("[label" to emptySet<InlineStyle>()), styles("[label"))
    }

    @Test
    fun `empty emphasis is literal`() {
        assertEquals(listOf("**" to emptySet<InlineStyle>()), styles("**"))
        assertEquals(listOf("****" to emptySet<InlineStyle>()), styles("****"))
    }

    @Test
    fun `growing a reply one character at a time never loses content characters`() {
        // The streaming invariant from `MarkdownTests.swift`: every prefix must
        // render, and the characters that are not syntax must all survive.
        val full = "Here is **bold**, `code`, ~~gone~~ and _more_ after."
        val markers = "*`~_".toSet()
        for (length in 0..full.length) {
            val prefix = full.take(length)
            val rendered = InlineMarkdown.plain(InlineMarkdown.parse(prefix))
            assertEquals(
                prefix.filterNot { it in markers },
                rendered.filterNot { it in markers },
                "prefix of $length characters lost or invented content: <$rendered>",
            )
        }
    }

    @Test
    fun `a link renders its label at every prefix`() {
        val full = "see [the docs](https://example.com/a) now"
        for (length in 0..full.length) {
            val rendered = InlineMarkdown.plain(InlineMarkdown.parse(full.take(length)))
            assertTrue(
                rendered.isNotEmpty() || length <= 1,
                "prefix of $length characters rendered nothing",
            )
            assertTrue(rendered.startsWith("see".take(maxOf(0, minOf(3, length)))))
        }
    }

    // Regression: a destination with an unescaped space is not a link. Accepting
    // one swallowed the text after it the moment `)` arrived, which is exactly
    // the content loss the streaming renderer must never cause.

    @Test
    fun `a destination containing a space is not a link`() {
        val spans = InlineMarkdown.parse("[x](https://e trailing text)")
        assertEquals("[x](https://e trailing text)", InlineMarkdown.plain(spans))
        assertTrue(spans.all { it.link == null })
    }

    @Test
    fun `a malformed link loses nothing at any prefix`() {
        val full = "before [x](https://e trailing text) after"
        for (length in 0..full.length) {
            val prefix = full.take(length)
            assertEquals(
                prefix,
                InlineMarkdown.plain(InlineMarkdown.parse(prefix)),
                "prefix of $length characters was not rendered verbatim",
            )
        }
    }

    @Test
    fun `an empty destination is still a link`() {
        // CommonMark and the desktop both accept these; rejecting them would
        // have shown the brackets instead of the label.
        for (source in listOf("[x]()", "[x](<>)", "[x](  )")) {
            val spans = InlineMarkdown.parse(source)
            assertEquals("x", InlineMarkdown.plain(spans), source)
            assertEquals("", spans.single().link, source)
        }
    }

    @Test
    fun `a parenthesis inside an angle destination does not close the link`() {
        assertEquals("b)c", InlineMarkdown.parse("[a](<b)c>)").single().link)
        assertEquals("a", InlineMarkdown.plain(InlineMarkdown.parse("[a](<b)c>)")))
    }

    @Test
    fun `unbalanced parentheses inside an angle destination are kept`() {
        val spans = InlineMarkdown.parse("[link](<foo(and(bar)>)")
        assertEquals("foo(and(bar)", spans.single().link)
        assertEquals("link", InlineMarkdown.plain(spans))
    }

    @Test
    fun `a parenthesis inside a quoted title does not close the link`() {
        val spans = InlineMarkdown.parse("""[x](/url "a)b")""")
        assertEquals("/url", spans.single().link)
        assertEquals("x", InlineMarkdown.plain(spans))
    }

    @Test
    fun `balanced parentheses are part of a bare destination`() {
        assertEquals(
            "https://e/foo(bar)",
            InlineMarkdown.parse("[x](https://e/foo(bar))").single().link,
        )
    }

    @Test
    fun `an unbalanced bare destination is not a link`() {
        val source = "[x](https://e/foo(bar)"
        assertEquals(source, InlineMarkdown.plain(InlineMarkdown.parse(source)))
    }

    @Test
    fun `a non-breaking space belongs to the destination`() {
        // CommonMark separators are spaces, tabs and line endings. A NBSP is an
        // ordinary character, so this is one long destination and no title.
        val nbsp = '\u00A0'
        val spans = InlineMarkdown.parse("[x](/url$nbsp\"title\")")
        assertEquals("/url$nbsp\"title\"", spans.single().link)
        assertEquals("x", InlineMarkdown.plain(spans))
    }

    @Test
    fun `a tab separates a destination from its title`() {
        assertEquals("/url", InlineMarkdown.parse("[x](/url\t\"title\")").single().link)
    }

    @Test
    fun `other Unicode spaces belong to the destination too`() {
        for (space in listOf('\u2007', '\u202F', '\u2009')) {
            val spans = InlineMarkdown.parse("[x](/url${space}tail)")
            assertEquals("/url${space}tail", spans.single().link, "U+%04X".format(space.code))
        }
    }

    @Test
    fun `a line ending inside an angle destination is not a link`() {
        for (source in listOf("[x](<foo\nbar>)", "[x](<foo\rbar>)")) {
            val spans = InlineMarkdown.parse(source)
            assertEquals(source, InlineMarkdown.plain(spans), source)
            assertTrue(spans.all { it.link == null }, source)
        }
    }

    @Test
    fun `a backslash cannot smuggle a line ending into an angle destination`() {
        // `\\` + LF is not an escape (a line ending is not escapable punctuation),
        // and the line ending is rejected before any escape is consumed.
        for (source in listOf("[x](<foo\\\nbar>)", "[x](<foo\\\rbar>)")) {
            val spans = InlineMarkdown.parse(source)
            assertTrue(spans.all { it.link == null }, source.replace("\n", "\\n"))
            assertEquals(source, InlineMarkdown.plain(spans))
        }
    }

    @Test
    fun `a backslash still escapes a closing angle bracket`() {
        assertEquals("foo>bar", InlineMarkdown.parse("""[x](<foo\>bar>)""").single().link)
    }

    @Test
    fun `a control character in a bare destination is not a link`() {
        val source = "[x](/ur\u0007l)"
        assertEquals(source, InlineMarkdown.plain(InlineMarkdown.parse(source)))
    }

    @Test
    fun `a single line ending may separate the components`() {
        assertEquals("/url", InlineMarkdown.parse("[x](/url\n\"title\")").single().link)
    }

    @Test
    fun `a blank line ends the link`() {
        val source = "[x](/url\n\n\"title\")"
        assertEquals(source, InlineMarkdown.plain(InlineMarkdown.parse(source)))
    }

    @Test
    fun `whitespace around the destination is allowed`() {
        assertEquals(
            "https://e",
            InlineMarkdown.parse("[x](  https://e  )").single().link,
        )
    }

    @Test
    fun `a quoted or parenthesised title after the destination is still a link`() {
        for (source in listOf(
            "[x](https://e \"t\")",
            "[x](https://e 't')",
            "[x](https://e (t))",
        )) {
            val spans = InlineMarkdown.parse(source)
            assertEquals("https://e", spans.single().link, source)
        }
    }

    @Test
    fun `a title must be exactly one title and nothing else`() {
        // Title-shaped only from its ends: the inner unescaped quote closes it,
        // and `junk "` is left over, so none of this is a link.
        for (source in listOf(
            """[x](https://e "t" junk ")""",
            """[x](https://e 't' junk ')""",
            """[x](https://e (t) junk (b))""",
            """[x](https://e "t" "u")""",
            """[x](https://e "t"junk)""",
            """[x](https://e junk "t")""",
        )) {
            val spans = InlineMarkdown.parse(source)
            assertEquals(source, InlineMarkdown.plain(spans), source)
            assertTrue(spans.all { it.link == null }, source)
        }
    }

    @Test
    fun `an escaped delimiter inside a title is still one title`() {
        val spans = InlineMarkdown.parse("""[x](https://e "a \" b")""")
        assertEquals("https://e", spans.single().link)
    }

    @Test
    fun `a malformed title loses nothing at any prefix`() {
        val full = """before [x](https://e "t" junk ") after"""
        for (length in 0..full.length) {
            val prefix = full.take(length)
            assertEquals(
                prefix,
                InlineMarkdown.plain(InlineMarkdown.parse(prefix)),
                "prefix of $length characters was not rendered verbatim",
            )
        }
    }

    @Test
    fun `an escaped angle bracket does not close the destination`() {
        val spans = InlineMarkdown.parse("""[x](<foo\>bar>)""")
        assertEquals("foo>bar", spans.single().link)
        assertEquals("x", InlineMarkdown.plain(spans))
    }

    @Test
    fun `an unclosed angle destination is literal`() {
        val source = "[x](<foo bar)"
        assertEquals(source, InlineMarkdown.plain(InlineMarkdown.parse(source)))
        assertTrue(InlineMarkdown.parse(source).all { it.link == null })
    }

    @Test
    fun `an escaped bracket that never closes the destination is not a link`() {
        // The backslash is markdown syntax and is consumed as an escape, so the
        // text shows `>` — but no character of content is lost and no link is
        // invented from a destination that never closed.
        val spans = InlineMarkdown.parse("""[x](<foo\>bar)""")
        assertTrue(spans.all { it.link == null })
        assertEquals("[x](<foo>bar)", InlineMarkdown.plain(spans))
    }

    @Test
    fun `escapes in a bare destination are resolved`() {
        val spans = InlineMarkdown.parse("""[x](https://e/a\)b)""")
        assertEquals("https://e/a)b", spans.single().link)
    }

    @Test
    fun `a bracket inside a code span does not end the link label`() {
        val spans = InlineMarkdown.parse("[see `a]b`](https://x)")
        assertEquals("https://x", spans.first().link)
        assertEquals("see a]b", InlineMarkdown.plain(spans))
        assertTrue(spans.all { it.link == "https://x" })
    }

    @Test
    fun `no span is empty`() {
        val spans = InlineMarkdown.parse("**a** `b` ~~c~~ [d](https://e) _f_")
        assertTrue(spans.all { it.text.isNotEmpty() })
    }

    @Test
    fun `a plain web address becomes a link and keeps its text`() {
        val spans = InlineMarkdown.parse("See https://example.com/docs. Then stop.")
        assertEquals("See https://example.com/docs. Then stop.", InlineMarkdown.plain(spans))
        val link = spans.single { it.link != null }
        assertEquals("https://example.com/docs", link.text)
        assertEquals("https://example.com/docs", link.link)
        assertEquals(LocalMessageLink.Web("https://example.com/docs"), LocalMessageLink.resolve(link.link!!))
    }

    @Test
    fun `an address inside a code span or an existing link stays as it is`() {
        val code = InlineMarkdown.parse("Run `curl https://example.com/a` now")
        assertTrue(code.all { it.link == null })
        val existing = InlineMarkdown.parse("[https://example.com/a](https://example.com/b)")
        assertEquals("https://example.com/b", existing.single().link)
    }

    @Test
    fun `a plain path opens through the desktop file flow`() {
        val cases = mapOf(
            "Saved to /Users/me/reports/q3.md, done." to "/Users/me/reports/q3.md",
            """Saved to C:\Users\me\.seira\report.md.""" to """C:\Users\me\.seira\report.md""",
            """On \\fileserver\team\plans\roadmap.docx now""" to """\\fileserver\team\plans\roadmap.docx""",
            "Open `/Users/me/My Reports/q3 final.md`." to "/Users/me/My Reports/q3 final.md",
        )
        for ((source, path) in cases) {
            val link = InlineMarkdown.parse(source).single { it.link != null }.link!!
            assertEquals(path, link, source)
            assertEquals(LocalMessageLink.DesktopFile(path), LocalMessageLink.resolve(link), source)
        }
    }

    @Test
    fun `a linked code span path keeps its code style`() {
        val span = InlineMarkdown.parse("Open `/Users/me/My Reports/q3.md`").single { it.link != null }
        assertEquals("/Users/me/My Reports/q3.md", span.text)
        assertEquals(setOf(InlineStyle.CODE), span.styles)
    }

    @Test
    fun `a Windows path in prose keeps its backslashes on screen`() {
        val spans = InlineMarkdown.parse("""Written to C:\Users\me\.seira\report.md.""")
        assertEquals("""Written to C:\Users\me\.seira\report.md.""", InlineMarkdown.plain(spans))
    }

    @Test
    fun `an address is linked while the reply is still being typed`() {
        val full = "Read https://example.com/docs and /tmp/out/r.md now"
        for (length in 1..full.length) {
            val prefix = full.take(length)
            assertEquals(prefix, InlineMarkdown.plain(InlineMarkdown.parse(prefix)), prefix)
        }
    }
}
