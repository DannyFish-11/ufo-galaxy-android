package com.wangzan101.mika.task

import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.effectiveRoles
import com.wangzan101.mika.settings.lightFallbackChain
import com.wangzan101.mika.settings.mainFallbackChain
import com.wangzan101.mika.settings.mainProviderId
import com.wangzan101.mika.settings.primaryModelFor
import com.wangzan101.mika.settings.untestedMainProvider
import com.wangzan101.mika.settings.usableMainChoice
import com.wangzan101.mika.settings.visionFallbackChain

/** 一次任务不可变的模型路由；任务开始后设置或对话覆盖再变也不会改这份实例。 */
data class TaskModelSnapshot(
    val main: ChatModel?,
    val light: ChatModel?,
    val vision: ChatModel?,
    val mainFallbacks: List<ChatModel> = emptyList(),
    val lightFallbacks: List<ChatModel> = emptyList(),
    val visionFallbacks: List<ChatModel> = emptyList(),
    val retestProvider: Provider? = null,
    val routeLightSeparately: Boolean = true,
    val conversationChoice: ModelChoice? = null,
) {
    /**
     * 任务主循环之外的一次性调用(起标题、收尾交代、结局判定、记忆提取……)用的模型:自带这个用途的备援链和重试,
     * 和 [com.wangzan101.mika.settings.modelFor] 同一套。主循环自己管备援,用 [main] / [light] 本身。
     * 手机自己的模型只操作手机、不做这些,不算在内。
     */
    val oneShotMain: ChatModel?
        get() = (listOfNotNull(main) + mainFallbacks).filterNot { it.onDevice }.takeIf { it.isNotEmpty() }?.let { RetryingChatModel(it) }
    val oneShotLight: ChatModel? get() = light?.let { RetryingChatModel(listOf(it) + lightFallbacks) }

    companion object {
        /** 在同一个 ProviderStore 锁内解析一次完整路由，避免设置写入拼出半新半旧的快照。 */
        fun capture(
            store: ProviderStore,
            session: ModelSession,
            mainOverride: ModelChoice? = null,
            mainEffort: String? = null,
        ): TaskModelSnapshot =
            synchronized(store) {
                val choices = store.effectiveRoles(mainOverride, mainEffort)
                val main = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort)
                // 手机自己的模型:没有别的主模型时就是它,有时垫在备援链最后
                val onDevice = store.onDevice.model()
                val mainFallbacks = store.mainFallbackChain(session, mainOverride, mainEffort) + listOfNotNull(onDevice.takeIf { main != null })
                TaskModelSnapshot(
                    main = main ?: onDevice,
                    light = store.primaryModelFor(ModelRole.Light, session, mainOverride, mainEffort),
                    vision = store.primaryModelFor(ModelRole.Vision, session, mainOverride, mainEffort),
                    mainFallbacks = mainFallbacks.toList(),
                    lightFallbacks = store.lightFallbackChain(session, mainOverride, mainEffort).toList(),
                    visionFallbacks = store.visionFallbackChain(session, mainOverride, mainEffort).toList(),
                    retestProvider = store.untestedMainProvider(mainOverride),
                    routeLightSeparately = !choices.sameModel(ModelRole.Main, ModelRole.Light),
                    conversationChoice = store.usableMainChoice(mainOverride),
                )
            }
    }
}
