package com.wangzan101.mika.core.search

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 把一页 HTML 读成给模型看的文字:标题、正文(标题行前加 #、列表项前加 -)和页里的链接。
 * 去掉脚本、样式、导航、页脚、侧栏和表单;页里只有一篇 article 时只读它,否则有 main 读 main,都没有读整个 body。
 */
internal object HtmlReader {
    data class Read(val title: String, val text: String, val links: List<String>)

    private const val MAX_LINKS = 50
    private val DROP = "script, style, noscript, template, svg, canvas, iframe, nav, footer, aside, form, button, select, " +
        "[hidden], [aria-hidden=true], [role=navigation], [role=banner], [role=contentinfo]"
    private val BLOCKS = setOf(
        "p", "div", "section", "article", "main", "header", "blockquote", "figure", "figcaption", "table", "thead", "tbody",
        "tr", "ul", "ol", "dl", "dt", "dd", "hr", "address", "details", "summary",
    )

    fun read(doc: Document): Read {
        val title = doc.title().trim()
        doc.select(DROP).remove()
        val articles = doc.select("article")
        val root = articles.singleOrNull() ?: doc.selectFirst("main, [role=main]") ?: doc.body() ?: return Read(title, "", emptyList())
        val prose = StringBuilder()
        val blocks = mutableListOf<String>()
        render(root, prose, blocks)
        flushProse(prose, blocks)
        val links = root.select("a[href]").map { it.absUrl("href") }
            .filter { it.startsWith("http://") || it.startsWith("https://") }.distinct().take(MAX_LINKS)
        return Read(title, blocks.joinToString("\n\n"), links)
    }

    /** [cell] 为真表示正走在表格单元格里(见 pre 那一支)。 */
    private fun render(node: Node, out: StringBuilder, blocks: MutableList<String>, cell: Boolean = false) {
        when (node) {
            is TextNode -> out.append(node.text())
            is Element -> {
                val tag = node.normalName()
                when {
                    tag == "br" -> out.append('\n')
                    tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> {
                        out.append("\n\n").append("#".repeat(tag[1] - '0')).append(' ')
                        node.childNodes().forEach { render(it, out, blocks, cell) }
                        out.append("\n\n")
                    }
                    // 列表项之间不空行:每项只在前面换行,列表本身是块,结束时换行
                    tag == "li" -> {
                        out.append("\n- ")
                        node.childNodes().forEach { render(it, out, blocks, cell) }
                    }
                    tag == "pre" -> {
                        val pre = node.wholeText()
                        if (pre.isNotBlank()) {
                            // 单元格里的 pre 是这一格的文字:接进正文流,后面的「 | 」才接得上;单独成块会把这一行拆散
                            if (cell) out.append(pre)
                            else {
                                flushProse(out, blocks)
                                blocks += pre
                            }
                        }
                    }
                    tag == "td" || tag == "th" -> {
                        node.childNodes().forEach { render(it, out, blocks, cell = true) }
                        out.append(" | ")
                    }
                    tag in BLOCKS -> {
                        out.append('\n')
                        node.childNodes().forEach { render(it, out, blocks, cell) }
                        out.append('\n')
                    }
                    else -> node.childNodes().forEach { render(it, out, blocks, cell) }
                }
            }
        }
    }

    /** 正文照常整理空行和空格,预格式化块单独保留。 */
    private fun flushProse(prose: StringBuilder, blocks: MutableList<String>) {
        val text = tidy(prose)
        if (text.isNotEmpty()) blocks += text
        prose.clear()
    }

    /** 每行去掉首尾空白,连着的空行并成一个。 */
    private fun tidy(raw: CharSequence): String {
        val lines = raw.lines().map { it.replace(SPACES, " ").trim().removeSuffix(" |").trim() }
        val out = StringBuilder()
        var blank = false
        for (line in lines) {
            if (line.isEmpty()) {
                blank = out.isNotEmpty()
                continue
            }
            if (blank) out.append('\n')
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
            blank = false
        }
        return out.toString()
    }

    private val SPACES = Regex("[ \\t\\u00A0]+")
}
