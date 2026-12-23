package com.wangzan101.mika.mcp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** MCP 服务器页内部的返回:每次只回上一层,首页才离开这一页;自定义服务器回到进来的那一级。 */
class McpRouteTest {
    @Test
    fun backGoesUpOneLevelAtATime() {
        assertNull(McpRoute.List.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Connect.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Manage.up(McpRoute.List))
    }

    @Test
    fun customServerReturnsToWhereItWasOpened() {
        assertEquals(McpRoute.List, McpRoute.Custom.up(McpRoute.List))
        // 从服务管理页编辑时,editing 不为空,调用方传 Manage
        assertEquals(McpRoute.Manage, McpRoute.Custom.up(McpRoute.Manage))
    }

    @Test
    fun depthReflectsHierarchy() {
        assertEquals(0, McpRoute.List.depth(McpRoute.List))
        assertEquals(1, McpRoute.Connect.depth(McpRoute.List))
        assertEquals(1, McpRoute.Manage.depth(McpRoute.List))
        assertEquals(1, McpRoute.Custom.depth(McpRoute.List))
        assertEquals(2, McpRoute.Custom.depth(McpRoute.Manage))
    }
}
