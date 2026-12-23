package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** 前台能对后台任务做的几件事;任务编号就是这件任务的子会话编号。 */
interface DeskTaskPort {
    /**
     * 派一件新任务:[words] 是用户原话,[note] 是前台补的说明(两者分开交给后台),挂在 [parentConversation] 下。
     * [resultOf] 是接着哪件任务的结果:那件交给用户的文件一并放进新任务的工作区。
     */
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    /**
     * 派一件要带文件的新任务(用户在输入框带着附件发来的一句):先开好子会话(挂在 [parentConversation] 下),
     * [prepare] 把文件放进子会话的工作区,给出交给后台的原话(用户的话后面接上文件行);它返回 null(文件没放进去)
     * 或出错时删掉子会话、不派。没有说明:这一句不经前台模型。不支持带文件的端口回 Failed。
     */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    /** 记下派单时给这件任务起的名字([DeskTaskEntry.title]),重开对话时按它接回;不记名字的端口什么也不做。 */
    fun named(taskId: String, title: String) {}

    /** 这件任务交给用户的文件:文字文档带全文,别的只有名字。没有、不支持时为空。要读盘,别在主线程调。 */
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    /** 这件任务的状态;不认识这个编号时为 null。 */
    fun state(taskId: String): StateFlow<TaskState>?

    /** 跟着同一次运行,每次给出到目前为止实际做过的事。刚派出还没登记时也可以订阅。 */
    fun actions(taskId: String): Flow<List<DeskStep>> = emptyFlow()

    /** 这一刻在做什么。宿主可以补上当前动作、连接器和批量进度在界面上的说法。 */
    fun runningLine(state: TaskState.Running): String? =
        deskLine(state.narration) ?: deskLine(state.reason)

    /** 在等用户同意什么。app 有时是能力编号,只有宿主知道它的显示名。 */
    fun confirmationPrompt(request: ConfirmationRequest): String = with(request) {
        listOfNotNull(action.name.takeUnless { action == IrrevAction.other }, target.takeUnless { it in content }, content, amount)
            .joinToString(" ")
    }

    /**
     * 运行 [runKey] 是不是这个端口正跟着的那件任务的运行,是的话给出任务编号。一件任务的子会话里之后再开的运行
     * 不算;端口不分运行时为 null。
     */
    fun followedTaskOf(runKey: String): String? = null

    /** 还在开始队列里时排第几(从 1 起);已经开始或不认识时为 null。 */
    fun queuePosition(taskId: String): Int?

    /** 给在做的任务补一句用户的话;没被接受时返回 false。 */
    fun steer(taskId: String, words: String): Boolean

    /** 回答任务正在问的问题;任务没在等回答时返回 false。 */
    fun answer(taskId: String, words: String): Boolean

    /** 取消任务;已经收尾或不认识时返回 false。 */
    fun cancel(taskId: String): Boolean

    /**
     * 这件任务以 [end] 收尾后,在它自己的会话里补写的交代:停下的是停下前做到了哪一步,没办成的是失败前已确认做完的进度。
     * 交代是收尾之后才写的,这里等它写好(或写不成)再返回;没有为 null。前台靠它把交代带回所属的聊天,子会话本身不给用户看。
     */
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}

/** 任务交给用户的一个文件:[text] 是文字文档的全文,不是文字的为 null。 */
data class DeskDocument(val name: String, val text: String?)

/** 派单的结果:开始了、排在后面([position] 从 1 起)、或者没派成。 */
sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
