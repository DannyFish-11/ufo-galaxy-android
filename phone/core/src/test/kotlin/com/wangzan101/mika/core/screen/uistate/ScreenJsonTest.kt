package com.wangzan101.mika.core.screen.uistate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenJsonTest {
    private val box = UiElement("@e1", "checkbox", "记住我", 100, 100, listOf(0, 0, 100, 100), null, true, false, false,
        focused = true, states = setOf(UiStates.DISABLED, UiStates.CHECKED))
    private val field = UiElement("@e2", "textbox", "", 100, 300, listOf(0, 200, 100, 400), null, false, true, false, secret = true)
    private val link = UiElement("@e3", "link", "详情", 100, 500, listOf(0, 450, 100, 550), null, true, false, false, href = "/item/9")
    private val list = UiElement("@e4", "list", "", 100, 800, listOf(0, 600, 999, 999), null, false, false, true)

    /** 只能长按的列表行:自己没字、不可点(#1242 起也建条目、拿编号)。 */
    private val row = UiElement("@e5", "View", "", 100, 650, listOf(0, 600, 999, 700), null, false, false, false, longClickable = true)

    private fun shot(windows: List<UiWindowTree>) =
        ScreenSnapshot("s1", null, listOf(box, field, link, list), 1000, 1000, windows = windows)

    private fun JsonObject.flag(k: String) = this[k]?.jsonPrimitive?.content

    private fun rowShot(windows: List<UiWindowTree>) = ScreenSnapshot("s2", null, listOf(row), 1000, 1000, windows = windows)

    @Test fun longClickableRowStaysInTheTableNextToTheTree() {
        // 树里的节点带着 @e5,元素表里就得有这一行(名字空着,位置在);标记写在树上,元素上不重复
        val node = UiTreeNode("View", listOf(0, 600, 999, 700), ref = "@e5", longClickable = true)
        val tree = listOf(UiWindowTree(1, "application", 0, null, "com.x", true, true, listOf(node)))
        val (els, hidden) = ScreenJson.elements(rowShot(tree), 10)
        assertEquals(0, hidden)
        val e = els.single().jsonObject
        assertEquals("@e5", e.flag("ref"))
        assertEquals("", e.flag("name"))
        assertNull(e["longClickable"])
    }

    @Test fun withoutTreeLongClickableIsWrittenOnTheElement() {
        val (els, _) = ScreenJson.elements(rowShot(emptyList()), 10)
        assertEquals("true", els.single().jsonObject.flag("longClickable"))
    }

    @Test fun longClickableAloneIsNotInformationForEffectJudgments() {
        // 效果判定、质量判定照旧不看它:带长按的列表里每一行的父节点都算进去,元素数会翻倍、门槛跟着变
        assertFalse(row.meaningful)
    }

    @Test fun withoutTreeElementsCarryTheirOwnState() {
        val (els, _) = ScreenJson.elements(shot(emptyList()), 10)
        val (b, f, l, s) = els.map { it as JsonObject }
        // 状态按固定先后,不按集合里的顺序
        assertEquals(JsonArray(listOf(JsonPrimitive("checked"), JsonPrimitive("disabled"))), b["states"])
        assertEquals("true", b.flag("focused"))
        assertEquals("true", f.flag("editable")); assertEquals("true", f.flag("secret"))
        assertNull(f["states"])
        assertEquals("/item/9", l.flag("href"))
        assertEquals("true", s.flag("scrollable"))
    }

    @Test fun withTreeStateStaysInTheTree() {
        val tree = listOf(UiWindowTree(1, "application", 0, null, "com.x", true, true, emptyList()))
        val (els, _) = ScreenJson.elements(shot(tree), 10)
        for (e in els.map { it as JsonObject }) {
            for (k in listOf("states", "editable", "scrollable", "focused", "secret")) assertNull("${e["ref"]} $k", e[k])
        }
        assertEquals("/item/9", (els[2] as JsonObject).flag("href"))
    }
}

class ScreenTextLinksTest {
    private fun el(ref: String, name: String, href: String? = null) =
        UiElement(ref, if (href != null) "link" else "text", name, 100, 100, listOf(0, 0, 100, 100), null, href != null, false, false, href = href)

    @Test fun webReadKeepsLinkTargetsAfterTheText() {
        val s = ScreenSnapshot(
            "s1", null,
            listOf(el("@e1", "狐主任唠幕后 40.7万", "https://www.bilibili.com/video/BV1bWst6oEsM/"), el("@e2", "下一页", "/p/2"), el("@e3", "热门", "/p/2")),
            1000, 1000, web = WebInfo("https://search.bilibili.com/all", "搜索", "t1", 200),
        )
        val lines = screenText(s).lines()
        // 元素文字在前,链接目标排在最后(放不下时先截它们),同一目标只记一次
        assertEquals(listOf("狐主任唠幕后 40.7万", "下一页", "热门"), lines.subList(2, 5))
        assertEquals(listOf("链接目标:https://www.bilibili.com/video/BV1bWst6oEsM/", "链接目标:/p/2"), lines.drop(5))
        // 回答里从链接目标读到的视频号有据可查
        assertTrue(com.wangzan101.mika.core.eval.Checks.grounded("视频号 BV1bWst6oEsM,播放 40.7万", listOf(screenText(s)), 2))
    }
}
