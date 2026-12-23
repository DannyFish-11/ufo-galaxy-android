package com.wangzan101.mika.core.screen.uistate

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenMapTest {
    private fun screen(nodes: List<UiTreeNode>) = ScreenSnapshot(
        "p1", "com.example", listOf(
            UiElement("@e1", "Button", "", 200, 150, listOf(100, 100, 300, 200), null, true, false, false),
        ), 1080, 2400, windows = listOf(
            UiWindowTree(7, "application", 1, null, "com.example", true, true, nodes),
        ),
    )

    @Test fun observationAddsLinkWhileKeepingOriginalTreeAndOcr() = runTest {
        val tree = listOf(UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e1", clickable = true,
            children = listOf(UiTreeNode("TextView", listOf(140, 125, 260, 170), text = "提示"))))
        val source = screen(tree)
        val port = object : ScreenPort by FakeScreen() {
            override suspend fun snapshot() = source
            override suspend fun readVisibleText() = listOf(VisibleTextLine("搜索", listOf(150, 130, 250, 165)))
        }
        val result = toolDispatcher(port).executeRead(Part.ToolCall("o", "phone_observe", "{}"))
        val content = result.content
        val link = content["screenMap"]!!.jsonObject["ocrToControl"]!!.jsonArray.single().jsonObject
        assertEquals("w7/0", link["treePath"]!!.jsonPrimitive.content)
        assertEquals("@e1", link["ref"]!!.jsonPrimitive.content)
        assertEquals("0", link["ocrIndexes"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("搜索", content["visibleText"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        val button = content["tree"]!!.jsonArray.single().jsonObject["nodes"]!!.jsonArray.single().jsonObject
        assertEquals(link["ref"], button["ref"])
        assertEquals("TextView", button["children"]!!.jsonArray.single().jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test fun ocrPathFollowsFoldedTree() {
        val tree = listOf(UiTreeNode("FrameLayout", listOf(0, 0, 999, 999), resourceId = "android:id/content", children = listOf(
            UiTreeNode("View", listOf(0, 0, 100, 100)),
            UiTreeNode("TextView", listOf(0, 100, 90, 200), text = "标题"),
            UiTreeNode("LinearLayout", listOf(0, 0, 999, 300), children = listOf(
                UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e1", clickable = true),
            )),
        )))
        val source = screen(tree)
        val map = ScreenMap.json(source, listOf(VisibleTextLine("搜索", listOf(150, 130, 250, 165))))!!
        val link = map["ocrToControl"]!!.jsonArray.single().jsonObject
        val group = UiTreeJson.windows(source).single().jsonObject["nodes"]!!.jsonArray.single().jsonObject
        assertEquals("w7/0/1", link["treePath"]!!.jsonPrimitive.content)
        assertEquals("@e1", group["children"]!!.jsonArray[1].jsonObject["ref"]!!.jsonPrimitive.content)
        assertEquals(group["children"]!!.jsonArray[1].jsonObject["ref"], link["ref"])
    }

    @Test fun overlappingUnrelatedControlsRemainUnlinked() {
        val nodes = listOf(
            UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e1", clickable = true),
            UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e2", clickable = true),
        )
        assertNull(ScreenMap.json(screen(nodes), listOf(VisibleTextLine("搜索", listOf(150, 130, 250, 165)))))
    }

    @Test fun distantTextIsNotAssignedToAControl() {
        val nodes = listOf(UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e1", clickable = true))
        assertNull(ScreenMap.json(screen(nodes), listOf(VisibleTextLine("别的区域", listOf(700, 700, 900, 750)))))
    }

    @Test fun upperWindowPreventsLinkToCoveredAppControl() {
        val base = screen(listOf(UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e1", clickable = true)))
        val overlay = UiWindowTree(8, "system", 2, null, "android", true, true,
            listOf(UiTreeNode("TextView", listOf(100, 100, 300, 200))))
        assertNull(ScreenMap.json(base.copy(windows = base.windows + overlay),
            listOf(VisibleTextLine("弹窗文字", listOf(150, 130, 250, 165)))))
    }

    @Test fun foldedOverlayStillCoversMoreThanItsOnlyChild() {
        val base = screen(listOf(UiTreeNode("Button", listOf(100, 100, 300, 200), ref = "@e1", clickable = true)))
        val overlay = UiTreeNode("FrameLayout", listOf(0, 0, 999, 999), resourceId = "android:id/content",
            children = listOf(UiTreeNode("TextView", listOf(0, 0, 100, 50), text = "标题")))
        val window = UiWindowTree(8, "system", 2, null, "android", true, true, listOf(overlay))
        val source = base.copy(windows = base.windows + window)
        val shown = UiTreeJson.windows(source).last().jsonObject["nodes"]!!.jsonArray.single().jsonObject
        assertEquals("TextView", shown["role"]!!.jsonPrimitive.content)
        assertNull(ScreenMap.json(source, listOf(VisibleTextLine("弹窗文字", listOf(150, 130, 250, 165)))))
    }
}
