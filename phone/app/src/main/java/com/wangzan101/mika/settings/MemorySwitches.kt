package com.wangzan101.mika.settings

/**
 * 一次运行里记忆与学习开不开。用户那边没有开关:记忆一直用、一直记,一直学技能和 App 知识,一直记任务摘要,
 * Mika 自己归纳的不收;只有访客模式和评测按次关掉(见 `RunPrepStages`)。
 * 以前存下的 `memory_settings.json` 不再读,关掉过的也按开着。
 */
data class MemorySwitches(
    /** 关 = 不检索、不注入、不提取、不提供记忆工具。 */
    val useMemory: Boolean = true,
    /** 任务结束后从用户原话里自动整理记忆。 */
    val autoRemember: Boolean = true,
    /** 从办成的任务里学技能和 App 知识。 */
    val learnSkills: Boolean = true,
    /** 任务结束时记一条跨会话摘要,供下次同类任务检索;关掉就既不记、也不提供检索工具。 */
    val rememberTasks: Boolean = true,
) {
    val taskMemoryEnabled: Boolean get() = useMemory && rememberTasks
}
