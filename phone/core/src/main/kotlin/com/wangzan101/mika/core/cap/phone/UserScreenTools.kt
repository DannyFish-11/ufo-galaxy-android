package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Entry
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.screen.uistate.action
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 接手用户屏上正开着的 App:整个任务挪到 Agent 的屏,停在用户那一页接着做;挪不动时退回在 Agent 的屏上照常打开同一个 App。
 */
internal object TakeUserApp : PhoneTool {
    override val verb = Verb.TakeUserApp
    override val label = "接手你屏幕上的 App"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_take_user_app", Prompts.tool("phone_take_user_app"), emptyMap(), emptyList())

    /** 要接的 App 事先不知道,不先切换屏。 */
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        ctx.refusedPay = null
        val r = ctx.action(ctx.phone.screen.takeUserApp())
        if (r.content["ok"] == JsonPrimitive(true)) ctx.appOpened = true
        return r
    }
}

/** 把 Agent 屏上正在用的 App 挪到用户屏的最上面,交还给用户。 */
internal object PresentToUser : PhoneTool {
    override val verb = Verb.PresentToUser
    override val label = "把 App 放回你的屏幕"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("phone_present_to_user", Prompts.tool("phone_present_to_user"), emptyMap(), emptyList())

    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.action(ctx.phone.screen.presentToUser())
}
