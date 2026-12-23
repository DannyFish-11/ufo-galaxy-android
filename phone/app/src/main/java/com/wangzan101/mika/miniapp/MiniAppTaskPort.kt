package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.SaveRequest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * 给一次任务用的小应用端口：和 [base] 完全一样，另外在存好一个小应用（[SaveOutcome.Saved]）、往小应用里写了一批
 * （[ActionResult.Wrote]）之后回调 [onMark]，对话页在那一轮的回答下面画小应用卡片、「已记进<名字> · 撤销」那一行。
 * 工具结果里 run 不带小应用编号，名字由 [nameOf] 按编号现查（读登记，调用方已在后台线程）；查不到用编号。
 * 回调出错只记日志，不影响工具的结果。
 * 对话绑定的小应用按 [bound] 认（前台对话和它的子对话算同一个对话，见 [MiniApps.boundInDesk]），开局是否展开这一组看它。
 */
class MiniAppTaskPort(
    private val base: MiniAppPort,
    private val nameOf: (String) -> String?,
    private val onMark: (MiniAppMark) -> Unit,
    private val bound: (String) -> String? = base::boundTo,
) : MiniAppPort by base {
    override fun boundTo(conversationId: String): String? = bound(conversationId)

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult =
        base.run(id, action, params, source, allowAsk, page).also { r ->
            if (r is ActionResult.Wrote) mark { MiniAppMark(id, nameOf(id)?.takeIf { it.isNotBlank() } ?: id, r.batch) }
        }

    override suspend fun save(req: SaveRequest): SaveOutcome =
        base.save(req).also { r ->
            if (r is SaveOutcome.Saved) mark { MiniAppMark(r.entry.id, r.entry.name) }
        }

    private inline fun mark(make: () -> MiniAppMark) {
        try {
            onMark(make())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not note a mini app result for the chat", e)
        }
    }

    private companion object {
        const val TAG = "MiniAppTaskPort"
    }
}
