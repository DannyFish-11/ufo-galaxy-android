package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.uistate.action
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.bool
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.tool.int
import com.wangzan101.mika.core.tool.okObj
import com.wangzan101.mika.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * skydive_operate:把一段手机屏上的操作交给 ChatGPT Skydive。它看手机屏的实时画面,自己点、滑、打字,
 * 做完(或到时限)把做了什么交回来。之后照常读屏核对。
 */
internal object SkydiveOperate : AgentTool {
    override val capability: String get() = SKYDIVE
    override val verb = Verb.Skydive
    override val label = "交给 Skydive 操作"
    override val risk = Risk.Write
    // 里面是另一个模型连着做很多步:不套单步动作的总时限
    override val boundedInside = true
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("skydive_operate",
        Prompts.tool("skydive_operate"),
        mapOf(
            "goal" to str("What to do on the phone screen, written as an instruction to Skydive in the user's language. Include every detail it needs (names, text to type, which item)."),
            "max_minutes" to int("Time limit in minutes (default 5).", min = 1, max = 15),
            "fast" to bool("Use Skydive's fastest model (lower latency, uses much more of the user's ChatGPT quota). Default false."),
        ), listOf("goal"))

    /** 作用在手机屏上(分发器据此记下在操作哪块屏)。 */
    override fun aimAt(o: JsonObject): String = PHONE_SURFACE

    override fun available(ctx: ToolContext) = ctx[SkydiveCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[SkydiveCapability.KEY] ?: return fail("skydive_unavailable", "Skydive is not signed in.", recoverable = false)
        val goal = a.str("goal", max = 4000)!!.trim()
        val minutes = a.int("max_minutes", 1, MAX_MINUTES) ?: DEFAULT_MINUTES
        val model = if (a.bool("fast", false)) SkydiveProtocol.FAST_MODEL else SkydiveProtocol.DEFAULT_MODEL
        val out = SkydiveSession(cap.port, cap.screen, model).run(goal, minutes * 60_000L)
        out.screenFailure?.let { return ctx.action(it) }
        val hint = when (out.end) {
            SkydiveEnd.Done -> "Skydive says it finished. Read the phone screen and check the result before telling the user."
            SkydiveEnd.TimedOut -> "Time limit reached before Skydive finished. Read the screen; continue with phone tools or call again with what is left."
            SkydiveEnd.Closed -> "The Skydive session ended early. Read the screen; continue with phone tools."
            SkydiveEnd.Failed -> "Skydive failed (see error). If it looks temporary (network, http_5xx) you may call it once more; otherwise continue with phone tools."
            SkydiveEnd.NotEligible -> "ChatGPT refused the Skydive connection (this account may not have Skydive access, or this version of Galaxy may be too old for it; see error for what ChatGPT said). Calling again now gives the same answer: continue with phone tools."
            // Skydive 页在聊天页右上角的 ⋯ 菜单里,设置里没有入口
            SkydiveEnd.SignInNeeded -> "Skydive sign-in expired. Tell the user to sign in again: open Skydive live control from the chat page's ⋯ menu (top right) and tap Sign in with ChatGPT; meanwhile use phone tools."
        }
        val content = okObj {
            put("end", out.end.name.lowercase())
            put("executed", out.executed)
            put("failed", out.failed)
            put("elapsed_s", out.elapsedMs / 1000)
            putJsonArray("actions") { out.actions.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            if (out.said.isNotBlank()) put("skydive_said", out.said)
            out.error?.let { put("error", it) }
            if (out.otherEvents.isNotEmpty()) put("other_events", out.otherEvents.joinToString(","))
            put("next", hint)
        }
        return ToolExecution(content, changed = out.executed > 0)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["goal"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.take(80)

    private const val PHONE_SURFACE = "phone"
    private const val DEFAULT_MINUTES = 5
    private const val MAX_MINUTES = 15
}
