package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ChatModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 手机自己的聊天模型。装好之后前台和任务都会用到它:没配别的模型时由它来,配了的只在连不上时才换到它
 * (见 [com.wangzan101.mika.core.agent.Failover.mayTake])。一次性的旁支调用(起标题、提取记忆……)不用它。
 */
interface OnDeviceChat {
    /** 模型文件装好了、这台机器也跑得了。 */
    val installed: StateFlow<Boolean>

    /** 可调用的模型;[installed] 为假时为 null。 */
    fun model(): ChatModel?

    /** 没有手机自己的模型(测试,或还没接上)。 */
    object None : OnDeviceChat {
        override val installed: StateFlow<Boolean> = MutableStateFlow(false)
        override fun model(): ChatModel? = null
    }
}
