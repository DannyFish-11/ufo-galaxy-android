package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ToolContext

/** 把手机屏上的一段操作整段交给 ChatGPT Skydive 做(用户登录了 Skydive 才装)。 */
const val SKYDIVE = "skydive"

internal class SkydiveCapability(val port: SkydivePort, val screen: ScreenPort) : Capability {
    override val id = SKYDIVE

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = SkydiveGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(SKYDIVE))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    companion object {
        val KEY = CapabilityKey<SkydiveCapability>(SKYDIVE)
    }
}

internal object SkydiveGroup {
    val tools: List<AgentTool> = listOf(SkydiveOperate)
}
