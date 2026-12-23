package com.wangzan101.mika.mcp.ui

/** MCP 服务器页里的几层:[List] 是这一页的首页(服务目录也在这页),其余是引导连接、服务管理和自定义服务器。 */
internal enum class McpRoute { List, Connect, Manage, Custom }

/**
 * 返回上一层。顶栏返回按钮和系统返回键都按这张表走;[List] 返回 null,表示再返回就离开这一页。
 * [customFrom] 是「自定义服务器」从哪一级进来的(首页或服务管理):返回时回到那里,不跳过一层。
 */
internal fun McpRoute.up(customFrom: McpRoute): McpRoute? = when (this) {
    McpRoute.List -> null
    McpRoute.Connect -> McpRoute.List
    McpRoute.Manage -> McpRoute.List
    McpRoute.Custom -> customFrom
}

/** 供 [com.wangzan101.mika.ui.NavSlide] 判断进栈还是退栈的层级深度。 */
internal fun McpRoute.depth(customFrom: McpRoute): Int = when (this) {
    McpRoute.List -> 0
    McpRoute.Connect, McpRoute.Manage -> 1
    McpRoute.Custom -> if (customFrom == McpRoute.List) 1 else 2
}
