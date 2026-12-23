package com.wangzan101.mika.core.assembly

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.agent.CoreSections
import com.wangzan101.mika.core.general.GeneralGroup
import com.wangzan101.mika.core.run.GUEST_VERBS
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolConfig
import com.wangzan101.mika.core.tool.ToolDispatcher
import com.wangzan101.mika.core.tool.NoSurfaces
import com.wangzan101.mika.core.screen.uistate.Interfaces

/** 每个 Run 在开局由 Provider 打开能力；Provider 捕获自己的端口与资源，不进入核心循环。 */
internal interface CapabilityProvider {
    val id: String
    fun open(spec: RunSpec): Capability?
}

internal class RunAssembler(private val providers: List<CapabilityProvider>) {
    fun assemble(spec: RunSpec, config: ToolConfig, stableRefs: Boolean,
        formerPrefix: Map<String, String>, renamed: Map<String, String>,
        retired: Map<String, String>, moved: Map<String, List<String>>): ToolDispatcher {
        check(providers.map { it.id }.distinct().size == providers.size) { "duplicate capability provider ids" }
        val child = spec.provenance.origin == RunOrigin.Child
        val readOnly = spec.readOnly
        // 子任务有哪些能力由 SpawnAgent 写进 capabilities(和主任务一样能操作;并排派的不给手机屏)
        val capabilities = providers.filter { !spec.guest && (spec.capabilities == null || it.id in spec.capabilities) }
            .mapNotNull { it.open(spec) }
        val general = GeneralGroup.tools.filterNot { (spec.readOnly || child) && it.verb == Verb.MemoryEdit }
            .filterNot { spec.provenance.attendance == Attendance.Unattended &&
            it.verb in setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser, Verb.ScheduleTask, Verb.ProfileEdit, Verb.SkillSave, Verb.SkillImport, Verb.MemoryEdit) }
            .filterNot { spec.provenance.origin == RunOrigin.Child && it.verb in setOf(Verb.SpawnAgent, Verb.MemorySave, Verb.MemoryEdit, Verb.ProfileEdit, Verb.ScheduleTask, Verb.SkillSave, Verb.SkillImport,
                Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser) }
            .filter { !readOnly || it.risk == Risk.Read }
            // 不是主人在说话:只留不碰主人数据的那几样(白名单,新加的通用工具默认不给)
            .filter { !spec.guest || it.verb in GUEST_VERBS }
        val capabilityTools = capabilities.flatMap { it.tools() }.filter { !readOnly || it.risk == Risk.Read ||
            it.capability == "web" && it.verb == Verb.Navigate }
        return ToolDispatcher(capabilities, general + capabilityTools,
            listOf(CoreSections) + capabilities, config, { ctx -> capabilities.mapNotNull { it.surface }.takeIf { it.isNotEmpty() }?.let { Interfaces.attach(ctx, it, stableRefs) } ?: NoSurfaces },
            formerPrefix, renamed, retired, moved,
            dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet())
    }
}
