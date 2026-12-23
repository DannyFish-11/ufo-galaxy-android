package com.wangzan101.mika.core.run

/** 运行状态的最小持久化记录。运行中断后只告知并允许重跑，不从屏幕中途续跑。 */
data class StoredRun(
    val id: RunId,
    val threadId: String,
    val goal: String,
    val phase: RunPhase,
    val reply: String? = null,
    val deliveryId: String? = null,
    val roundInProgress: Boolean = false,
    val triggerWindowKey: String? = null,
    val runSucceeded: Boolean? = null,
    /** 非本机任务的回复地址与入站编号；旧记录缺省时仍按本机任务恢复。 */
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
    /** 给人看、记进对话的原话;条件检查运行的 [goal] 是生成的检查目标,这里存用户写的条件原文。 */
    val userText: String? = null,
    /** 持久排队项的编号;恢复时据此防止已登记的运行被再次入队执行。 */
    val followUpId: String? = null,
    /** 详细运行记录的编号;进程中断后只读它生成交代,不据此重放工具调用。 */
    val recordId: String? = null,
    /**
     * 运行创建(入队)时这个对话的持久代次(见 app 模块 ConversationStore 的 epoch)。
     * 对话被删一次代次加一,收尾和恢复写回时核对:过期运行写的那一轮不再把已删的对话写回来。
     * 旧记录没有这一项,当作 0(从没删过的对话也是 0)。
     */
    val epoch: Long = 0,
)

interface RunStore {
    /**
     * 存一条记录。所有实现都守「接手」约定(写法统一用 [putTakingOver]):新登记的定时运行(账本里还没有这个编号、带 triggerWindowKey)
     * 在同一次写入里替下同一时段还没开始过的记录([neverStartedScheduled]),即派发前留下的交接记录、重启前排着队的旧运行。
     * 两件事一起落盘:中途被杀,账本里要么还是旧的那条(恢复时按排队重派),要么已是新运行,不会一条都没有。
     */
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    /**
     * 进程重启或任务服务销毁时逐个标记中断，不能静默把工具调用再跑一遍。[live] 里是此刻还在跑的运行,不动它们。
     * 还没开始执行的定时运行([neverStartedScheduled])也不动:它什么都没做过,交给定时一侧按原时段重新派发或交代「未能启动」。
     * 两个时机(重启善后、任务服务销毁)都经这里,规则只写这一处。
     */
    fun interruptUnfinished(live: Set<RunId> = emptySet()): List<StoredRun> {
        val interrupted = all().filter {
            it.phase != RunPhase.Ended && it.phase != RunPhase.Interrupted && it.id !in live && !it.neverStartedScheduled
        }
        interrupted.forEach { save(it.copy(phase = RunPhase.Interrupted)) }
        return interrupted
    }
}

/**
 * 定时任务这一次只是排上了队、还一次都没开始执行,进程就在它开始之前被回收或重启了。
 * 它什么都没做过:重启时不算「中断」,不提示结果待确认,由定时一侧按原来的时段重新派发。
 */
val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

/**
 * [RunStore.save] 的接手约定:[record] 是新登记的定时运行时,先去掉同一时段还没开始过的记录,再放进 [record]。
 * 被替下的记录什么都没做过、也没有回复,留着只占账本,所以直接去掉。各实现在自己的一次写入里调用它。
 */
fun MutableMap<RunId, StoredRun>.putTakingOver(record: StoredRun) {
    val key = record.triggerWindowKey
    if (key != null && record.id !in this) values.removeAll { it.triggerWindowKey == key && it.neverStartedScheduled }
    this[record.id] = record
}

class MemoryRunStore : RunStore {
    private val records = linkedMapOf<RunId, StoredRun>()
    @Synchronized override fun save(record: StoredRun) { records.putTakingOver(record) }
    @Synchronized override fun get(id: RunId): StoredRun? = records[id]
    @Synchronized override fun all(): List<StoredRun> = records.values.toList()
}
