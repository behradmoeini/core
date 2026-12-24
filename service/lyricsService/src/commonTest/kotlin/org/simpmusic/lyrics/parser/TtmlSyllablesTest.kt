package org.simpmusic.lyrics.parser

import kotlin.test.Test
import kotlin.test.assertEquals

class TtmlSyllablesTest {
    private fun words(inner: String) =
        parseTtmlLyrics("""<p begin="0:01.000" end="0:04.000">$inner</p>""")
            .lyrics
            ?.lines
            ?.single()
            ?.words

    @Test
    fun syllablesThatTouchStayTogether() {
        assertEquals(
            "<00:01.00>Dracu<00:01.50>la <00:02.00>calls",
            words(
                """<span begin="0:01.000" end="0:01.500">Dracu</span><span begin="0:01.500" end="0:02.000">la</span> """ +
                    """<span begin="0:02.000" end="0:03.000">calls</span>""",
            ),
        )
    }

    @Test
    fun aSpaceInsideTheSpanCountsToo() {
        assertEquals(
            "<00:01.00>my <00:01.50>love",
            words("""<span begin="0:01.000" end="0:01.500">my </span><span begin="0:01.500" end="0:02.000">love</span>"""),
        )
    }
}
