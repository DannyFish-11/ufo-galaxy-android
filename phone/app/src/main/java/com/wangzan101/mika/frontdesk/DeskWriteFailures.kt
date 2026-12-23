package com.wangzan101.mika.frontdesk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 外部入口的写入失败记录。失败按 (调用方, 对话, runId) 记；只保留最近 64 条编号，不记正文和异常详情。
 *
 * 语义：
 * - send 等到了自己的任务结束：失败的 run 由 [Write.failed] 直接报告，并从共享表里清掉同 runId 的记录。
 * - send 等待超时后任务才失败：失败留在共享表里。下一次 read 领取该对话任一条，或下一次 send 在开始新
 *   run 前领取旧 run，谁先拿到谁报告；读取方发现失败就拒绝，不再把一轮没存下的对话当成保存成功。
 * - 同一对话的新 send 开始前先领取旧失败并拒绝，避免旧失败留到新对话成功之后才在 read 里冒出。
 */
internal class DeskWriteFailures {
    private data class Failure(val caller: String, val conversation: String, val run: String)
    private val failures = MutableStateFlow<List<Failure>>(emptyList())

    /** 一次写入任务：[job] 等它结束，[failed] 是它自己的失败标记（不受共享表被其他调用先领取影响）。 */
    class Write internal constructor(val job: Job, private val failedFlag: AtomicBoolean) {
        val failed: Boolean get() = failedFlag.get()
    }

    fun launch(scope: CoroutineScope, caller: String, conversation: String, run: String, block: suspend () -> Unit): Write {
        val failed = AtomicBoolean(false)
        val job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.set(true)
                failures.update { (it + Failure(caller, conversation, run)).takeLast(64) }
            }
        }
        return Write(job, failed)
    }

    /** 领取一条失败记录；[run] 为 null 时领取该调用方在该对话里的任意一条（按记录先后）。 */
    fun take(caller: String, conversation: String, run: String? = null): Boolean {
        var taken = false
        failures.update { current ->
            val index = current.indexOfFirst {
                it.caller == caller && it.conversation == conversation && (run == null || it.run == run)
            }
            if (index < 0) {
                taken = false
                current
            } else {
                taken = true
                current - current[index]
            }
        }
        return taken
    }

    fun changes(caller: String, conversation: String) =
        failures.filter { list -> list.any { it.caller == caller && it.conversation == conversation } }.map { }
}
