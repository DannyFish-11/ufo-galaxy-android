package com.wangzan101.mika.core.screen.uistate

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreeJsonTest {
    private fun leaf(ref: String, text: String) = UiTreeNode(
        role = "Button", bounds = listOf(0, 0, 500, 100), ref = ref, text = text,
        clickable = true, checkable = true, checked = false,
    )

    private fun screen(second: String = "查看", extra: Boolean = false): ScreenSnapshot {
        val children = listOf(leaf("@e1", "午餐"), leaf("@e2", second)) +
            if (extra) listOf(leaf("@e3", "新增")) else emptyList()
        val root = UiTreeNode("RecyclerView", listOf(0, 0, 999, 999), scrollable = true, children = children)
        val window = UiWindowTree(7, "application", 2, "订单", "com.example", true, true, listOf(root))
        val elements = children.mapIndexed { i, n ->
            UiElement(n.ref!!, "Button", n.text!!, 100, 100 + i * 100, n.bounds, null, true, false, false)
        }
        return ScreenSnapshot("port", "com.example", elements, 1080, 2400, windows = listOf(window))
    }

    @Test fun completeHierarchyAndStatesAreVisible() {
        val out = UiTreeJson.windows(screen()).single().jsonObject
        assertEquals("订单", out["title"]!!.jsonPrimitive.content)
        val root = out["nodes"]!!.jsonArray.single().jsonObject
        assertEquals("true", root["scrollable"]!!.jsonPrimitive.content)
        val children = root["children"]!!.jsonArray
        assertEquals(2, children.size)
        assertEquals("@e2", children[1].jsonObject["ref"]!!.jsonPrimitive.content)
        assertEquals("false", children[1].jsonObject["checked"]!!.jsonPrimitive.content)
    }

    @Test fun longClickableIsMarkedOnTreeNode() {
        // 只能长按的行(自己没字)带着编号,节点上标出来;不能长按的节点不带这个字段
        val row = UiTreeNode("View", listOf(0, 0, 999, 200), ref = "@e9", longClickable = true, children = listOf(leaf("@e10", "第一行")))
        val window = UiWindowTree(2, "application", 0, null, "com.example", true, true, listOf(row))
        val snap = ScreenSnapshot("p", "com.example", emptyList(), 1080, 2400, windows = listOf(window))
        val node = UiTreeJson.windows(snap).single().jsonObject["nodes"]!!.jsonArray.single().jsonObject
        assertEquals("true", node["longClickable"]!!.jsonPrimitive.content)
        assertNull(node["children"]!!.jsonArray.single().jsonObject["longClickable"])
    }

    @Test fun pureLayoutShellsAreFoldedWithoutChangingElements() {
        val child = leaf("@e1", "Lunch")
        val shell = UiTreeNode("FrameLayout", listOf(0, 0, 999, 999), resourceId = "android:id/content", children = listOf(
            UiTreeNode("View", listOf(0, 0, 999, 20), resourceId = "com.example:id/spacer"),
            UiTreeNode("LinearLayout", listOf(0, 0, 999, 500), resourceId = "com.example:id/container", children = listOf(child)),
        ))
        val snapshot = screen().copy(
            elements = listOf(UiElement("@e1", "Button", "Lunch", 100, 100, child.bounds, null, true, false, false)),
            windows = listOf(UiWindowTree(7, "application", 2, null, "com.example", true, true, listOf(shell))),
        )

        val bare = snapshot.copy(windows = listOf(snapshot.windows.single().copy(nodes = listOf(child))))
        assertEquals(UiTreeJson.windows(bare), UiTreeJson.windows(snapshot))
        assertEquals(ScreenJson.elements(bare, Int.MAX_VALUE), ScreenJson.elements(snapshot, Int.MAX_VALUE))
        val changes = UiTreeJson.changes(bare, snapshot)
        assertTrue(changes["updated"]!!.jsonArray.isEmpty())
        assertTrue(changes["removed"]!!.jsonArray.isEmpty())
        assertEquals(2, snapshot.windows.single().nodes.single().children.size)
    }

    @Test fun rowsKeepTheirOwnControlsAfterFolding() {
        val source = screen()
        val window = source.windows.single()
        val recycler = window.nodes.single()
        fun row(first: String, second: String) = UiTreeNode("LinearLayout", recycler.bounds, children = listOf(
            UiTreeNode("FrameLayout", recycler.bounds, children = listOf(leaf(first, "详情"))),
            leaf(second, "删除"),
        ))
        val rows = listOf(row("@e1", "@e2"), row("@e3", "@e4"))
        val snapshot = source.copy(windows = listOf(window.copy(nodes = listOf(recycler.copy(children = rows)))))
        val root = UiTreeJson.windows(snapshot).single().jsonObject["nodes"]!!.jsonArray.single().jsonObject
        val groups = root["children"]!!.jsonArray.map { group ->
            group.jsonObject["children"]!!.jsonArray.map { it.jsonObject["ref"]!!.jsonPrimitive.content }
        }
        assertEquals(listOf(listOf("@e1", "@e2"), listOf("@e3", "@e4")), groups)
    }

    @Test fun aSingleRefLabelOrStateKeepsTheNode() {
        val source = screen()
        val window = source.windows.single()
        val node = UiTreeNode("View", listOf(0, 0, 100, 100))
        val nodes = listOf(
            node.copy(ref = "@e1"), node.copy(text = "标题"), node.copy(description = "说明"), node.copy(hintText = "提示"),
            node.copy(clickable = true), node.copy(longClickable = true), node.copy(editable = true), node.copy(scrollable = true),
            node.copy(checkable = true), node.copy(selected = true), node.copy(enabled = false), node.copy(focused = true),
            node.copy(secret = true), node.copy(wheel = true),
        )
        val snapshot = source.copy(windows = listOf(window.copy(nodes = nodes)))
        val shown = UiTreeJson.windows(snapshot).single().jsonObject["nodes"]!!.jsonArray
        assertEquals(nodes.size, shown.size)
        assertEquals("true", shown.last().jsonObject["wheel"]!!.jsonPrimitive.content)
    }

    @Test fun treeDiffUsesPathsAfterFoldingLayoutShells() {
        fun snapshot(checked: Boolean) = screen().copy(
            windows = listOf(UiWindowTree(7, "application", 2, null, "com.example", true, true, listOf(
                UiTreeNode("FrameLayout", listOf(0, 0, 999, 999), children = listOf(
                    UiTreeNode("LinearLayout", listOf(0, 0, 999, 500), children = listOf(
                        leaf("@e1", "Lunch").copy(checked = checked),
                    )),
                )),
            ))),
        )

        val updated = UiTreeJson.changes(snapshot(false), snapshot(true))["updated"]!!.jsonArray.single().jsonObject
        assertEquals("w7/0", updated["path"]!!.jsonPrimitive.content)
    }

    @Test fun changedChildDoesNotRepeatUnchangedSibling() {
        val before = screen()
        val after = screen(second = "已查看", extra = true)
        val change = UiTreeJson.changes(before, after)
        val updated = change["updated"]!!.jsonArray
        // 树只报结构变化:新增节点 @e3 在;@e2 只改了文字(结构没变),由 elements 差异报,这里不再重复
        assertEquals(listOf("w7/0/2"), updated.map { it.jsonObject["path"]!!.jsonPrimitive.content })
        assertEquals("@e3", updated[0].jsonObject["node"]!!.jsonObject["ref"]!!.jsonPrimitive.content)
        assertTrue(change["removed"]!!.jsonArray.isEmpty())
    }

    @Test fun actionResultCarriesTreeChangeWithStablePath() {
        val stabilizer = RefStabilizer("p")
        val before = stabilizer.next(screen())
        val next = screen()
        val changedWindows = next.windows.map { window ->
            window.copy(nodes = window.nodes.map { root ->
                root.copy(children = root.children.mapIndexed { i, child ->
                    if (i == 1) child.copy(checked = true) else child
                })
            })
        }
        val after = stabilizer.next(next.copy(windows = changedWindows))
        val result = InterfaceUpdate.between(before, after, baseVisible = true, maxElements = Int.MAX_VALUE)
        assertEquals("false", result["full"]!!.jsonPrimitive.content)
        val updated = result["treeChanges"]!!.jsonObject["updated"]!!.jsonArray.single().jsonObject
        assertEquals("w7/0/1", updated["path"]!!.jsonPrimitive.content)
        assertEquals("true", updated["node"]!!.jsonObject["checked"]!!.jsonPrimitive.content)
    }

    @Test fun stableRefsAlsoMapIntoTree() {
        val port = screen().copy(elements = screen().elements.mapIndexed { i, e -> e.copy(ref = "@e${i + 8}") },
            windows = screen().windows.map { w -> w.copy(nodes = w.nodes.map { root ->
                root.copy(children = root.children.mapIndexed { i, n -> n.copy(ref = "@e${i + 8}") })
            }) })
        val model = RefStabilizer("p").next(port)
        val output = UiTreeJson.windows(model.screen).single().jsonObject["nodes"]!!.jsonArray.single().jsonObject["children"]!!.jsonArray
        assertEquals(model.elements.map { it.ref }, output.map { it.jsonObject["ref"]!!.jsonPrimitive.content })
        assertFalse(output[0].jsonObject.containsKey("children"))
    }
}
