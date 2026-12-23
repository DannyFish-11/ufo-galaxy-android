package com.ufo.galaxy.loop

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.ufo.galaxy.local.LocalLoopOptions
import com.ufo.galaxy.local.LocalLoopResult
import com.ufo.galaxy.runtime.SourceRuntimePosture
import java.util.UUID

/**
 * 手机自己做到一半、进程被系统杀掉的事,回来接着做(中心那边对应 V2 `core/carry_on.py`)。
 *
 * 开始做时记一笔,每走一步再记一笔,做完(成、没成、被你停下)就划掉 —— 所以启动时还在上面的,就是真断在半路的。
 * 本地循环每一步都先看屏幕,接着做只要告诉它做过哪几步。
 *
 * 不闷头做的三种,只告诉你:断了超过一小时的;接着做时又断了的;是你自己把 Galaxy 关掉的。
 *
 * 纯 Kotlin,不碰 Android。
 */
class CarryOn(private val store: Store, private val clock: () -> Long = System::currentTimeMillis) {

    /** 存一段文本、读一段文本。[save] 要当场落盘:下一刻进程可能就没了。 */
    interface Store {
        fun load(): String?
        fun save(text: String)
    }

    /** [taskId] 非空 = 中心交来的,结果要交回中心。[tries] = 已经接着做过几次。 */
    data class Item(
        val id: String,
        val goal: String,
        val constraints: List<String>,
        val taskId: String,
        val startedAt: Long,
        val tries: Int,
        val steps: List<String>,
    )

    private val now = LinkedHashMap<String, Item>()

    /** 上一个进程留下的。 */
    val left: List<Item> = runCatching {
        store.load()?.takeIf { it.isNotBlank() }?.let { gson.fromJson<List<Item>>(it, LIST) }
    }.getOrNull().orEmpty()

    init {
        left.forEach { now[it.id] = it }
    }

    @Synchronized
    fun begin(o: LocalLoopOptions): Item {
        val item = o.resumed?.let { it.copy(tries = it.tries + 1) }
            ?: Item(UUID.randomUUID().toString(), o.instruction, o.constraints, o.taskId, clock(), 0, emptyList())
        now[item.id] = item
        persist()
        return item
    }

    @Synchronized
    fun step(id: String, action: String) {
        val item = now[id] ?: return
        now[id] = item.copy(steps = (item.steps + action.take(MAX_STEP_CHARS)).takeLast(MAX_STEPS))
        persist()
    }

    @Synchronized
    fun end(id: String) {
        if (now.remove(id) != null) persist()
    }

    private fun persist() = store.save(gson.toJson(now.values.toList(), LIST))

    /** 启动后把断在半路的一件件处理掉。[whyNot] 问此刻能不能动手,能就是 null。 */
    suspend fun pickUp(
        closedByPerson: Boolean,
        whyNot: suspend () -> String?,
        run: suspend (LocalLoopOptions) -> LocalLoopResult,
        tell: (String) -> Unit,
        toCenter: (taskId: String, result: LocalLoopResult?, why: String) -> Unit,
    ) {
        for (item in left) {
            val stop = when {
                item.tries > 0 -> "接着做的时候又断了一次"
                clock() - item.startedAt > STILL_FRESH_MS -> "已经隔了很久"
                closedByPerson -> "是你把 Galaxy 关掉的"
                else -> whyNot()
            }
            if (stop != null) {
                end(item.id)
                if (item.taskId.isNotEmpty()) toCenter(item.taskId, null, "手机上的 Galaxy 中途被关掉了,没做完($stop)")
                else tell("「${item.goal}」做到一半 Galaxy 被关掉了,没做完;$stop,没有自动接着做。还要做就再跟我说一声。")
                continue
            }
            if (item.taskId.isEmpty()) tell("「${item.goal}」刚才做到一半 Galaxy 被系统关掉了,我接着做。")
            val r = run(
                LocalLoopOptions(
                    item.goal,
                    sourceRuntimePosture = SourceRuntimePosture.JOIN_RUNTIME,
                    constraints = item.constraints,
                    taskId = item.taskId,
                    resumed = item,
                )
            )
            end(item.id) // 没开始就被拦下的(条件又不够了)也划掉,不留到下次
            if (item.taskId.isNotEmpty()) toCenter(item.taskId, r, "") else onDone(r, tell)
        }
    }

    private fun onDone(r: LocalLoopResult, tell: (String) -> Unit) = tell(
        if (r.isSuccess) "「${r.instruction}」做完了。" else "「${r.instruction}」没做成:${r.error ?: r.stopReason ?: "原因不明"}"
    )

    companion object {
        const val STILL_FRESH_MS = 3_600_000L
        private const val MAX_STEPS = 30
        private const val MAX_STEP_CHARS = 120
        private val gson = Gson()
        private val LIST = object : TypeToken<List<Item>>() {}.type

        /** 告诉本地循环这件事做到哪了;不是接着做的就是空的。 */
        fun note(o: LocalLoopOptions): List<String> {
            val steps = o.resumed?.steps ?: return emptyList()
            val done = if (steps.isEmpty()) "还没来得及动手" else
                "已经做过:" + steps.dropLast(1).joinToString("") { "$it;" } + "最后一步「${steps.last()}」不知道做没做完"
            return listOf("这件事刚才做到一半被打断了,现在接着做。$done。先看屏幕上实际到哪了,做过的不要再做一遍")
        }
    }
}
