package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.model.ModelName
import com.wangzan101.mika.core.net.scalar
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.TaskState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** 同一句原话(核对后的整句)在这么久内再派一次,当成重复,回第一次的任务。 */
const val DISPATCH_DEDUPE_MS = 30_000L

/**
 * 执行前台的工具调用。四个工具都带用户原话(words),先过 [words](代码核对这段确实是用户说过的),对不上就拒绝;
 * 交给后台、记进账本的是这段所在的整句,不是前台摘的片段。所以一句话只派一件:后台拿到整句,会把里面的事都办了,
 * 同一句再派一件(哪怕前台摘的是另一段、标题不同)也只会把整句重做一遍,回第一件。取消只认用户这一轮的原话。
 * 任务编号只认 [ledger] 里这次对话派过的。派出的任务挂在 [conversationId] 下,开始或排上队后交给 [onDispatched]。[DeskTools.ASK_OWNER] 由电话适配层自己处理,这里不接;
 * 其他不认识的工具名(包括已去掉的查询类工具)一律回 unsupported。
 *
 * 任务结果不截断:前台看到的是任务写给用户的回答(结论和要点),长材料在它交给用户的文档里;[DeskTools.READ_RESULT]
 * 整篇给出结果和文档。派单、补话带上 [DeskTools.RESULT_OF] 时,那件任务的结果作为引用的「你之前的回答」放在原话前面
 * 交过去,不经前台转抄;派单时它交给用户的文件也放进新任务的工作区。
 */
class DeskToolExecutor(
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val words: DeskWords,
    private val clock: () -> Long,
    private val conversationId: String,
    private val onDispatched: (DeskTaskEntry) -> Unit = {},
) {
    /** 查重和登记要连着做,否则同一句话并发派两次会都派出去。 */
    private val dispatching = Mutex()

    suspend fun execute(name: String, args: JsonObject): JsonObject = when (name) {
        DeskTools.DISPATCH -> dispatch(args)
        DeskTools.ADD -> withVerifiedTask(args) { id, words ->
            val passed = withResult(words, args)
            withResultStatus(accepted(tasks.steer(id, passed.first)), passed.second)
        }
        DeskTools.ANSWER -> withVerifiedTask(args) { id, words -> accepted(tasks.answer(id, words)) }
        DeskTools.CANCEL -> cancel(args)
        DeskTools.READ_RESULT -> readResult(args)
        else -> status("unsupported")
    }

    /** 一件已办完的任务的完整结果和它交给用户的文件(文字文档带全文),整篇给,不分段。 */
    private suspend fun readResult(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val full = result(id)
        val documents = withContext(Dispatchers.IO) { tasks.documents(id) }
        if (full == null && documents.isEmpty()) return status("no_result")
        return buildJsonObject {
            put("status", "ok")
            full?.let { put("text", it) }
            if (documents.isNotEmpty()) put("documents", buildJsonArray {
                documents.forEach { d -> add(buildJsonObject { put("name", d.name); d.text?.let { put("text", it) } }) }
            })
        }
    }

    /** 这次对话派过的任务 [id] 办完后的完整结果(去掉首尾空白,和写回会话的那一行一样);没办完、没有结果时为 null。 */
    private fun result(id: String): String? =
        (tasks.state(id)?.value as? TaskState.Succeeded)?.answer?.trim()?.ifEmpty { null }

    /**
     * 带了 [DeskTools.RESULT_OF] 时把那件任务的完整结果引在原话前面;第二项是这一项的处理结果(没带时为 null,
     * 带了但不认识、没有结果时为 not_found,这时照常只交原话)。
     */
    private fun withResult(words: String, args: JsonObject): Pair<String, String?> {
        val ref = args.scalar(DeskTools.RESULT_OF)?.trim()?.ifEmpty { null } ?: return words to null
        val full = ref.takeIf { ledger.get(it) != null }?.let(::result) ?: return words to "not_found"
        return QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, full), words, max = Int.MAX_VALUE) to "attached"
    }

    private fun withResultStatus(result: JsonObject, passed: String?): JsonObject =
        if (passed == null) result else JsonObject(result + (DeskTools.RESULT_OF to JsonPrimitive(passed)))

    private suspend fun dispatch(args: JsonObject): JsonObject {
        val fragment = args.scalar("words").orEmpty()
        val words = verifiedWords(args) ?: return wordsRejected()
        val note = args.scalar("note").orEmpty()
        // 名字按 [ModelName] 收:不像名字(超长,在回答或解释)就不收,退回用户的原话,不截一段模型的话凑数
        val title = ModelName.accept(args.scalar("title"), ModelName.Task) ?: fragment.trim()
        return dispatching.withLock {
            val now = clock()
            // 查重看交给后台的整句:同一句已有一件在办,它已经在办整句里的每件事。
            // 上一件已经结束(或端口已不认识它)时不算重复,当新任务派。
            ledger.find(words, since = now - DISPATCH_DEDUPE_MS)?.takeIf { isUnfinished(it.taskId) }?.let {
                return@withLock buildJsonObject { put("status", "already_dispatched"); put("task_id", it.taskId) }
            }
            val passed = withResult(words, args)
            val outcome = try {
                tasks.dispatch(passed.first, note, conversationId, resultOf = args.scalar(DeskTools.RESULT_OF)?.trim()?.takeIf { passed.second == "attached" })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
            }
            when (outcome) {
                is DispatchOutcome.Started -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now))
                    withResultStatus(buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }, passed.second)
                }
                is DispatchOutcome.Queued -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now))
                    withResultStatus(buildJsonObject { put("status", "queued"); put("task_id", outcome.taskId); put("position", outcome.position) }, passed.second)
                }
                is DispatchOutcome.Failed -> buildJsonObject { put("status", "failed"); put("reason", outcome.reason) }
            }
        }
    }

    /**
     * 用户在输入框带着文件发来的一句:不经前台模型,直接派成一件新任务(前台的工具不收文件)。[typed] 是用户打的整句,
     * 不空时照样要过核对(只有文件、没写话时交给后台的只有代码写的文件行);[prepare] 见 [DeskTaskPort.dispatchWithFiles]。
     * 结果和 dispatch_task 同形。不查重:每次带的文件不同。放文件期间不占派单的锁,前台照样能派别的。
     */
    suspend fun dispatchWithFiles(typed: String, title: String, prepare: suspend (child: String) -> String?): JsonObject {
        val words = if (typed.isBlank()) typed else this.words.said(typed) ?: return wordsRejected()
        val outcome = try {
            tasks.dispatchWithFiles(conversationId, prepare)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
        }
        val name = title.trim().ifBlank { words }
        return when (outcome) {
            is DispatchOutcome.Started -> {
                record(DeskTaskEntry(outcome.taskId, name, words, clock()))
                buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }
            }
            is DispatchOutcome.Queued -> {
                record(DeskTaskEntry(outcome.taskId, name, words, clock()))
                buildJsonObject { put("status", "queued"); put("task_id", outcome.taskId); put("position", outcome.position) }
            }
            is DispatchOutcome.Failed -> buildJsonObject { put("status", "failed"); put("reason", outcome.reason) }
        }
    }

    private fun record(entry: DeskTaskEntry) {
        ledger.add(entry)
        // 派单时的名字存下来:重开对话、重启之后这件事还叫这个名字,不再另起一个
        tasks.named(entry.taskId, entry.title)
        onDispatched(entry)
    }

    private fun isUnfinished(taskId: String): Boolean = tasks.state(taskId)?.value?.let { it !is TaskState.Terminal } ?: false

    private inline fun withVerifiedTask(args: JsonObject, action: (String, String) -> JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val words = verifiedWords(args) ?: return wordsRejected()
        return action(id, words)
    }

    /** 停一件任务:编号得是派过的,原话得是用户这一轮说的(汇报、任务板上的话都不能让它停)。 */
    private fun cancel(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::saidNow) ?: return wordsRejected()
        return accepted(tasks.cancel(id))
    }

    private fun knownTask(args: JsonObject): String? = args.scalar("task_id")?.takeIf { ledger.get(it) != null }

    /** 核对过的整句:前台给的那段落在用户说过的哪一句里,就交那一句。 */
    private fun verifiedWords(args: JsonObject): String? = args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::said)

    private fun accepted(ok: Boolean) = status(if (ok) "ok" else "not_accepted")

    private fun wordsRejected() = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }

    private fun status(value: String) = buildJsonObject { put("status", value) }
}
