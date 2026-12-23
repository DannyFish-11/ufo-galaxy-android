package com.wangzan101.mika.mcp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.wangzan101.mika.settings.McpServerConfig
import com.wangzan101.mika.settings.McpServerStore
import com.wangzan101.mika.ui.NavSlide
import com.wangzan101.mika.ui.rememberPageStates

private data class McpDest(
    val route: McpRoute,
    val serverId: String? = null,
    val customFrom: McpRoute = McpRoute.List,
)

/** 设置 › MCP 服务器:连接外部 MCP server(outbound),和「连接电脑」的 inbound 设置分开。首页([McpServerListScreen])里就是服务目录。 */
@Composable
fun McpServersScreen(store: McpServerStore, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val connector = remember { McpConnectorState(store, store.catalog, scope) }
    val servers by store.servers.collectAsState()
    val lastKnown = remember { mutableStateMapOf<String, McpServerConfig>() }
    SideEffect { servers.forEach { lastKnown[it.id] = it } }

    val health by store.health.collectAsState()
    // 打开这一页时把开着的服务器测一遍,状态写在各自那一行(代替「测试全部」按钮)
    var testing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (store.servers.value.any { it.enabled }) {
            testing = true
            try { store.testAll() } finally { testing = false }
        }
    }
    var dest by remember { mutableStateOf(McpDest(McpRoute.List)) }
    val pageStates = rememberPageStates()

    // 系统返回键和顶栏返回按钮走同一条路:逐级回到上一层,到了列表才离开这一页
    val back: () -> Unit = {
        if (dest.route == McpRoute.Connect) connector.cancel()
        val effectiveCustomFrom = if (dest.serverId != null) McpRoute.Manage else dest.customFrom
        val prev = dest.route.up(effectiveCustomFrom)
        if (prev != null) {
            dest = when (prev) {
                McpRoute.Manage -> McpDest(McpRoute.Manage, serverId = dest.serverId)
                McpRoute.Custom -> McpDest(McpRoute.Custom, serverId = dest.serverId, customFrom = dest.customFrom)
                else -> McpDest(prev)
            }
        } else {
            onBack()
        }
    }
    BackHandler(onBack = back)

    NavSlide(
        targetState = dest,
        depth = { it.route.depth(if (it.serverId != null) McpRoute.Manage else it.customFrom) },
        states = pageStates,
        pageKey = { "${it.route.name}:${it.serverId ?: ""}" },
    ) { currentDest ->
        when (currentDest.route) {
            McpRoute.List -> McpServerListScreen(
                catalog = store.catalog,
                onOpenPreset = { id -> connector.openPreset(id); dest = McpDest(McpRoute.Connect) },
                onCustomServer = { dest = McpDest(McpRoute.Custom, serverId = null, customFrom = McpRoute.List) },
                onBack = back,
                servers = servers,
                health = health,
                testing = testing,
                onToggle = { cfg, on -> store.setEnabled(cfg.id, on) },
                onEdit = { cfg -> dest = McpDest(McpRoute.Manage, serverId = cfg.id) },
            )
            McpRoute.Connect -> McpConnectScreen(
                connector = connector,
                onDone = { connector.close(); dest = McpDest(McpRoute.List) },
                onBack = back,
            )
            McpRoute.Manage -> {
                val cfg = servers.firstOrNull { it.id == currentDest.serverId } ?: lastKnown[currentDest.serverId]
                if (cfg != null) {
                    McpServerManageScreen(
                        store = store,
                        connector = connector,
                        config = cfg,
                        onEdit = { dest = McpDest(McpRoute.Custom, serverId = cfg.id, customFrom = McpRoute.Manage) },
                        onDeleted = { dest = McpDest(McpRoute.List) },
                        onBack = back,
                    )
                }
            }
            McpRoute.Custom -> {
                val initial = currentDest.serverId?.let { id ->
                    servers.firstOrNull { it.id == id } ?: lastKnown[id]
                }
                McpCustomServerScreen(
                    store = store,
                    initial = initial,
                    onSaved = {
                        dest = if (currentDest.serverId == null) {
                            McpDest(McpRoute.List)
                        } else {
                            McpDest(McpRoute.Manage, serverId = currentDest.serverId)
                        }
                    },
                    onDeleted = if (initial != null) {
                        { dest = McpDest(McpRoute.List) }
                    } else null,
                    onBack = back,
                )
            }
        }
    }
}
