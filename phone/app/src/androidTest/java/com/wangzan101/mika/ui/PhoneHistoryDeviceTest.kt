package com.wangzan101.mika.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.mcp.McpServerState
import com.wangzan101.mika.ui.theme.MikaTheme
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.mika.mcp.ui.McpScreen
import com.wangzan101.mika.settings.ui.models.use

/** Uses the installed app's settings and computer server with locally created run data. */
@RunWith(AndroidJUnit4::class)
class PhoneHistoryDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    /** 历史一直开着:连上的电脑凭令牌就能读对话、运行记录和 Trace,页面上没有开关。 */
    @Test fun connectedComputerReadsSavedHistoryAndTraceThroughTheRunningServer() {
        val app = ApplicationProvider.getApplicationContext<MikaApp>()
        val runtime = app.mcp
        val oldUsb = runtime.usb.enabled.value
        val conversation = app.conversations.newConversation()
        val record = app.runRecords.open("history-device-fixture")
        record.event(RunEvent.TaskStarted(1, "history-device-fixture", "fixture"))
        record.close()
        app.conversations.append(conversation, Turn("history-device-fixture", "Saved answer", "unverified", runId = record.runId))
        val trace = app.detailedTraces.store.start(record.runId)!!
        trace.event(RunEvent.ToolResult(2, 1, "phone_list_apps", "{\"ok\":true}", null, null))
        val client = OkHttpClient()
        try {
            compose.setContent { MikaTheme { McpScreen(runtime, onBack = {}) } }
            compose.onNodeWithTag("computer-history").assertDoesNotExist()
            compose.runOnIdle { runtime.setUsbEnabled(true) }
            compose.waitUntil(15_000) { runtime.state.value is McpServerState.Listening }
            val port = (runtime.state.value as McpServerState.Listening).port
            val token = runtime.usb.token()!!
            fun get(path: String, authenticated: Boolean = true): Pair<Int, JSONObject> {
                val request = Request.Builder().url("http://127.0.0.1:$port/api/v1$path")
                if (authenticated) request.header("Authorization", "Bearer $token")
                return client.newCall(request.build()).execute().use { it.code to JSONObject(it.body!!.string()) }
            }
            assertEquals(401, get("/history/conversations", false).first)
            assertTrue(get("").second.getBoolean("history_enabled"))
            val turns = get("/history/conversations/$conversation")
            assertEquals(200, turns.first)
            assertEquals(record.runId, turns.second.getJSONArray("turns").getJSONObject(0).getString("run_id"))
            val path = "/history/conversations/$conversation/runs/${record.runId}"
            val live = get(path).second
            assertTrue(live.getBoolean("recording"))
            assertTrue(live.getBoolean("trace_available"))
            assertTrue(live.getJSONArray("rows").length() > 0)
            app.detailedTraces.store.finish(trace)
            assertFalse(get(path).second.getBoolean("recording"))
        } finally {
            app.detailedTraces.store.finish(trace)
            compose.runOnIdle {
                runtime.setUsbEnabled(oldUsb)
            }
            app.conversations.delete(conversation)
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }
}
