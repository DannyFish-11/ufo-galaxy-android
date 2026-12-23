package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/** 首轮回复落盘前没有对话文件。等待超时不会取消后台任务，跟踪到任务真正结束。 */
internal class PendingDeskReplies(private val store: ConversationStore) {
    private val counts = ConcurrentHashMap<Pair<String, Long>, Int>()

    fun track(id: String, epoch: Long, job: Job) {
        val key = id to epoch
        counts.compute(key) { _, n -> (n ?: 0) + 1 }
        job.invokeOnCompletion {
            counts.computeIfPresent(key) { _, n -> if (n == 1) null else n - 1 }
        }
    }

    fun replying(id: String): Boolean = counts.containsKey(id to store.epoch(id))

    // 先看进行中的任务，再查文件，避免恰好在两次检查间落盘并结束时漏掉。
    fun available(id: String): Boolean = replying(id) || store.exists(id)
}
