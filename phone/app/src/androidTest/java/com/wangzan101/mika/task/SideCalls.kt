package com.wangzan101.mika.task

import com.wangzan101.mika.core.prompt.Prompts

/**
 * 测试用模型分辨「任务主流程的一步」和「后台另问的一次」(起标题、写停止交代、判意图、核查、结局判分、任务阶段……)。
 *
 * 不拿整段提示词逐字比:旁路的提示词会在前面或后面接上语言指令、把例子换成别的语言,逐字比一变就认不出,
 * 认不出的那一问会吃掉脚本里给主流程的一步,后面整串错位。这里按结构认:
 * - 主流程的系统提示词都从身份说明开头([com.wangzan101.mika.core.agent.SystemPrompt.identity]),
 *   称呼可以改,所以取称呼后面那段;
 * - 某个旁路请求按它角色提示词的第一句认(语言指令、例子都不在第一句)。
 * 新加一种旁路请求时不用在这里登记:它不是主流程,[reply] 给它一个拿不到结果的回答,调用方照常退回默认做法。
 */
object SideCalls {
    private val MAIN_MARK by lazy { Prompts.system("identity").substringAfter("{{assistant}}").lineSequence().first().trim() }

    /** 任务主流程的一步(脚本要喂的那种)。 */
    fun isMain(system: String): Boolean = MAIN_MARK in system

    /** 是不是角色 [role](prompts/roles/[role].md)的那一问。 */
    fun isRole(system: String, role: String): Boolean = head(role) in system

    /** 旁路请求的固定回答:各自能解析的最小回复;别的给空 JSON,调用方按「没拿到结果」处理。 */
    fun reply(system: String): String = when {
        isRole(system, "task_stages") -> "[]"
        isRole(system, "conversation_title") -> "测试对话"
        isRole(system, "intent_gate") -> "ACT"
        isRole(system, "verifier") -> ScriptedModel.PASS
        else -> "{}"
    }

    private fun head(role: String) = Prompts.role(role).lineSequence().first { it.isNotBlank() }.trim()
}
