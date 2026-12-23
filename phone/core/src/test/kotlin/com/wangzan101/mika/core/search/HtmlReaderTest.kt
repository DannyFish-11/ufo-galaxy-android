package com.wangzan101.mika.core.search

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 网页读成给模型看的文字:表格单元格里的 pre 是这一格的文字,不打断表格的那一行;
 * 表格之外的 pre 照旧单独成块、保留缩进。
 */
class HtmlReaderTest {
    private fun text(html: String) = HtmlReader.read(Jsoup.parse(html)).text

    @Test fun preformattedTextInsideACellKeepsTheRowOnOneLine() {
        assertEquals("a | c | b", text("<table><tr><td>a</td><td><pre><code>c</code></pre></td><td>b</td></tr></table>"))
    }

    @Test fun multilinePreformattedTextInACellKeepsTheSeparatorsWithTheirCells() {
        assertEquals("a | x\ny | b", text("<table><tr><td>a</td><td><pre>x\n    y</pre></td><td>b</td></tr></table>"))
    }

    /** 单元格里套着块级元素(div)时,它自己会换行(有没有 pre 都一样);pre 不能让这一格再多断开一次。 */
    @Test fun preformattedTextNestedInACellReadsLikeTheSameCellWithoutPre() {
        fun row(cell: String) = text("<table><tr><td>a</td><td>$cell</td><td>b</td></tr></table>")
        assertEquals(row("<div>c</div>"), row("<div><pre><code>c</code></pre></div>"))
    }

    @Test fun preformattedTextOutsideTablesStaysItsOwnBlock() {
        assertEquals("Before\n\nif x:\n    run()\n\nAfter", text("<p>Before</p><pre>if x:\n    run()</pre><p>After</p>"))
    }
}
