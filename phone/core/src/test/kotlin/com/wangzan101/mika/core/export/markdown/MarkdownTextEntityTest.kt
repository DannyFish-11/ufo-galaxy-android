package com.wangzan101.mika.core.export.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * CommonMark decodes named entity references in ordinary text, so user text like `AT&amp;T`
 * or `&copy;` used to come out of the Markdown export as `AT&T` or `©`. A backslash before
 * `&` keeps the reference literal; a lone `&` needs no escape. (Numeric references are
 * already broken up by the escaped `#`.)
 */
class MarkdownTextEntityTest {
    @Test fun namedEntityStaysLiteral() {
        assertEquals("AT\\&amp;T", MarkdownText.plain("AT&amp;T"))
        assertEquals("\\&copy; 2026", MarkdownText.plain("&copy; 2026"))
    }

    @Test fun ampersandOutsideReferenceIsLeftAlone() {
        assertEquals("A & B &; &1; R&D", MarkdownText.plain("A & B &; &1; R&D"))
    }

    @Test fun referenceAtLineStartIsEscaped() {
        assertEquals("line\n\\&lt;tag\\>", MarkdownText.plain("line\n&lt;tag>"))
    }
}
