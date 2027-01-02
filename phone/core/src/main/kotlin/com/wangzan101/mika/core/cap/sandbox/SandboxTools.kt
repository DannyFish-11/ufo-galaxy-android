package com.wangzan101.mika.core.cap.sandbox

import com.wangzan101.mika.core.tool.okObj
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.SubActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.PathMatcher
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.regex.PatternSyntaxException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.name
import kotlin.io.path.relativeTo
import com.wangzan101.mika.core.tool.ArgError
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.ToolIndex
import com.wangzan101.mika.core.tool.OutputClip
import com.wangzan101.mika.core.workspace.GatedFile
import com.wangzan101.mika.core.workspace.SandboxError
import com.wangzan101.mika.core.learn.knowledge.ScriptManifest
import com.wangzan101.mika.core.learn.skills.ImportedSkillNote
import com.wangzan101.mika.core.learn.skills.SkillDeps
import com.wangzan101.mika.core.workspace.WorkspaceFileGate
import com.wangzan101.mika.core.workspace.SandboxPaths

private const val MB = 1L shl 20
private const val GB = 1L shl 30
internal const val DEFAULT_TIMEOUT_SEC = 60
/** 导入技能头一次跑脚本前补装依赖的时限(大包如 LibreOffice 要下几百 MB)。 */
private const val INSTALL_TIMEOUT_MS = 900_000L
/** 本进程里已补齐的依赖组合:不再每次都查。 */
private val preparedNeeds: MutableSet<Set<String>> = java.util.Collections.synchronizedSet(HashSet())
internal const val MAX_READ_BYTES = 262_144
/** 运行环境没准备好时,工具最多等这么久(首次启动解包约一两分钟)。 */
internal const val PREPARE_WAIT_MS = 120_000L
private const val MIN_FREE = 500 * MB
/** 新建文件的权限位,与设备上 openWrite 新建时用的一致(0600)。 */
private const val NEW_FILE_MODE = 384
private val PERM_BITS = mapOf(
    PosixFilePermission.OWNER_READ to 0x100,
    PosixFilePermission.OWNER_WRITE to 0x80,
    PosixFilePermission.OWNER_EXECUTE to 0x40,
    PosixFilePermission.GROUP_READ to 0x20,
    PosixFilePermission.GROUP_WRITE to 0x10,
    PosixFilePermission.GROUP_EXECUTE to 0x8,
    PosixFilePermission.OTHERS_READ to 0x4,
    PosixFilePermission.OTHERS_WRITE to 0x2,
    PosixFilePermission.OTHERS_EXECUTE to 0x1,
)
private const val DEFAULT_READ = 65_536
private const val MAX_WRITE = MB
private const val MAX_IMAGE = 5 * MB
private const val MAX_SCRIPT_ARGS = 50
private const val MAX_MATCHES = 100
private const val MATCH_TEXT = 300
/** 搜索时跳过比这大的文件。 */
private const val SEARCH_FILE_MAX = 8 * MB
/** 比这大的文件 read_file 不算 sha256,按行读和 edit_file 也不做。 */
private const val HASH_MAX = 16 * MB
private const val DEFAULT_LINES = 200
internal const val MAX_LINES = 5000
private const val DEFAULT_LIST = 200
internal const val MAX_LIST = 1000
private const val DEFAULT_JOB_READ = 16_384
internal const val MAX_JOB_READ = 65_536

private val IMAGE_TYPES = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp")
private val KNOWN_TYPES = IMAGE_TYPES + mapOf(
    "gif" to "image/gif", "pdf" to "application/pdf", "zip" to "application/zip", "gz" to "application/gzip",
    "mp3" to "audio/mpeg", "mp4" to "video/mp4", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
)

private const val NOTE_NETWORK_ON = "Network access for the sandbox was turned on since your last sandbox call."
private const val NOTE_NETWORK_OFF = "Network access for the sandbox was turned off since your last sandbox call; commands can no longer reach the internet."
private const val OUTSIDE = "Paths must stay inside /workspace (or /opt/mika/skills for reading); links that lead outside are refused."
private const val HINT_TRUNCATED = "The output was clipped to its head and tail. The full output is in fullOutputPath; read it with read_file (offset/limit)."
private const val HINT_DROPPED = "Only the first 1 MB of output was kept. Write large output to a file instead of printing it."
private const val HINT_TIMED_OUT = "The command hit its time limit and was stopped. Use a larger timeoutSec (up to 600) or do less per command."
private const val HINT_KILLED = "Killed by the system (out of memory): the system killed the command, most likely for lack of memory. Use a lighter approach (smaller inputs, process in parts)."
private fun hintWorkspaceBig(warnBytes: Long, maxBytes: Long): String =
    "The workspace uses more than ${capacity(warnBytes)}; delete files you no longer need (over ${capacity(maxBytes)}, writing is refused)."

/** 上限的显示值:整 GB 写成「N GB」,其余向上取整到 MB(设置里的档位都是整 GB)。 */
private fun capacity(bytes: Long): String =
    if (bytes >= GB && bytes % GB == 0L) "${bytes / GB} GB" else "${(bytes + MB - 1) / MB} MB"

/** 六个沙箱工具的执行;文件类工具由 Kotlin 直接读写宿主目录,不起沙箱进程。 */
/** search_files 的上限:最多搜多少个文件、读多少字节、用多久。 */
internal data class SearchLimits(val maxFiles: Int = 5000, val maxBytes: Long = 64 * MB, val timeMs: Long = 10_000)

private class SearchTimeout : RuntimeException(null, null, false, false)

/** 正则每读一个字都看一眼时间:写坏的正则(灾难性回溯)到点就停。 */
private class Deadlined(private val s: CharSequence, private val deadline: Long) : CharSequence {
    override val length get() = s.length
    override fun get(index: Int): Char {
        if (System.nanoTime() > deadline) throw SearchTimeout()
        return s[index]
    }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = Deadlined(s.subSequence(startIndex, endIndex), deadline)
    override fun toString() = s.toString()
}

internal class SandboxTools(
    private val sandbox: SandboxPort,
    private val workspace: () -> String,
    private val visionEnabled: Boolean,
    private val search: SearchLimits = SearchLimits(),
    private val onCommand: (String) -> Unit = {},
    private val onProgress: (String) -> Unit = {},
    /** 运行环境还没准备好、工具在等它时(任务卡片显示「正在准备」)。 */
    private val onPreparing: () -> Unit = {},
    /** 开始跑技能脚本时(参数:技能目录/脚本 与参数);不给就按命令报。 */
    private val onScript: ((String) -> Unit)? = null,
    private val prepareWaitMs: Long = PREPARE_WAIT_MS,
    private val folderAccess: Boolean = false,
) {
    /** 设备支持就提供工具:运行环境首次启动时在后台准备,工具调用时等它。 */
    fun available(): Boolean = sandbox.status() !is SandboxStatus.Unsupported

    /** 沙箱目录的树锁。 */
    val tree get() = sandbox.tree

    /** 等运行环境就绪后在本任务的工作区里做 [op];联网设置在任务中途变了时结果里另说一句。 */
    suspend fun run(op: suspend SandboxTools.(ws: String, ready: SandboxStatus.Ready) -> ToolExecution): ToolExecution {
        var status = sandbox.status()
        if (status !is SandboxStatus.Ready && status !is SandboxStatus.Unsupported) {
            onPreparing()
            status = sandbox.awaitReady(prepareWaitMs)
        }
        val ready = status as? SandboxStatus.Ready ?: return fail("sandbox_unavailable",
            if (status is SandboxStatus.Unsupported) "These tools are not supported on this device. Do the task without them."
            else "The Linux environment is not ready yet (${describe(status)}). Try again in a minute, or do the task without these tools.",
            recoverable = status !is SandboxStatus.Unsupported)
        val ws = workspace()
        val result = try { op(ws, ready) } catch (e: SandboxError) {
            fail(e.code, e.message ?: e.code, e.recoverable)
        }
        // 任务中途用户在设置里开关了联网:下一个沙箱工具的结果里说一句,模型别按旧的状态做
        val before = lastNetwork
        lastNetwork = ready.network
        if (before == null || before == ready.network) return result
        val note = if (ready.network) NOTE_NETWORK_ON else NOTE_NETWORK_OFF
        return ToolExecution(JsonObject(result.content + ("networkNote" to JsonPrimitive(note))), changed = result.changed,
            outcome = result.outcome, frame = result.frame, images = result.images, record = result.record, screenElements = result.screenElements)
    }

    private fun folders(path: String): FolderFiles {
        val files = sandbox.folderFiles?.takeIf { folderAccess && available() }
            ?: throw SandboxError("folder_access_denied", "Folder access is unavailable for this task.", true)
        if (path == FolderFiles.DOWNLOAD || path.startsWith("${FolderFiles.DOWNLOAD}/"))
            throw SandboxError("import_required", "Download is read-only. Use copy_device_file and work on the workspace copy.", true)
        return files
    }

    private fun readFolder(a: Args, path: String): ToolExecution {
        val bytes = folders(path).read(path)
        val offset = a.int("offset", 0, Int.MAX_VALUE) ?: 0
        val limit = a.int("limit", 1, MAX_READ_BYTES) ?: DEFAULT_READ
        val chunk = bytes.copyOfRange(offset.coerceAtMost(bytes.size), (offset.toLong() + limit).coerceAtMost(bytes.size.toLong()).toInt())
        var skip = 0
        if (offset > 0) while (skip < 3 && skip < chunk.size && (chunk[skip].toInt() and 0xC0) == 0x80) skip++
        val (content, used) = decodeUtf8(chunk, skip, offset.toLong() + chunk.size >= bytes.size)
            ?: return notText(path, bytes.size.toLong(), "application/octet-stream", "Only UTF-8 text is supported in granted folders.")
        val next = offset.toLong() + skip + used
        return ToolExecution(okObj {
            put("path", path); put("size", bytes.size); put("offset", offset); put("content", content)
            put("sha256", FolderFiles.hash(bytes)); put("eof", next >= bytes.size)
            if (next < bytes.size) put("nextOffset", next)
        })
    }

    private fun writeFolder(a: Args, path: String, bytes: ByteArray, append: Boolean, expected: String? = a.str("expectedSha256", max = 64)): ToolExecution {
        if (bytes.size > FolderFiles.MAX_BYTES) return fail("file_too_large", "Granted-folder text files are limited to 1 MiB.")
        if (decodeUtf8(bytes, 0, true) == null) return fail("not_text", "Only UTF-8 text is supported in granted folders.")
        val saved = folders(path).write(path, bytes, expected, append)
        return ToolExecution(okObj {
            put("path", path); put("bytesWritten", bytes.size); put("size", saved.size); put("sha256", FolderFiles.hash(saved))
        })
    }

    private var lastNetwork: Boolean? = null

    /** 本任务的后台命令;任务结束时由能力全部停掉。 */
    internal val jobs = SandboxJobs()

    private fun describe(s: SandboxStatus) = when (s) {
        is SandboxStatus.Unsupported -> "not supported on this device: ${s.reason}"
        SandboxStatus.NotInstalled -> "not installed"
        is SandboxStatus.Installing -> "installing, ${s.percent}%"
        is SandboxStatus.Broken -> "broken: ${s.reason}"
        is SandboxStatus.Ready -> "ready"
    }

    internal suspend fun runCommand(a: Args, ws: String, callId: String = "sandbox", sub: SubActions? = null, tools: ToolIndex? = null): ToolExecution {
        val command = a.str("command", max = 20_000)!!
        val timeout = a.int("timeoutSec", 1, 600) ?: DEFAULT_TIMEOUT_SEC
        val cwd = a.str("cwd", max = 1000)?.let { raw ->
            val n = SandboxPaths.normalize(raw)?.takeIf(SandboxPaths::isWritable) ?: return outside()
            n.removePrefix(SandboxPaths.WORKSPACE).trimStart('/').ifEmpty { null }
        }
        storageLow()?.let { return it }
        if (a.bool("background", false)) return startJob(command, ws, cwd)
        onCommand(command)
        return commandResult(sandbox.runWithPhone(ws, listOf("/bin/sh", "-lc", command), cwd, timeout * 1000L, onProgress,
            phoneHandler(callId, sub, tools)), ws)
    }

    /** 后台起命令:立刻交回 jobId,输出由 [SandboxJobs] 收着;不接手机桥,也不算进前台命令的累计时长。 */
    private suspend fun startJob(command: String, ws: String, cwd: String?): ToolExecution {
        if (jobs.full()) return fail("too_many_jobs", "At most $MAX_JOBS background commands can run at once in a task. Stop one with job_stop or wait for one to finish.")
        onCommand(command)
        val process = try {
            sandbox.openProcess(ws, listOf("/bin/sh", "-lc", command), cwd)
        } catch (e: SandboxError) {
            if (e.code == "sandbox_stdio_unsupported") return fail("background_unsupported", "This device cannot run background commands; run it in the foreground instead.")
            throw e
        }
        val job = jobs.add(command, process)
        return ToolExecution(okObj {
            put("jobId", job.id); put("status", job.status); put("background", true)
            put("hint", "Check it with job_status or job_output (pass the previous nextOffset as offset); stop it with job_stop. It is stopped when the task ends.")
        })
    }

    private fun jobArg(a: Args) = a.str("jobId", max = 100)

    private fun noJob(id: String?) = fail("job_not_found", "There is no background command $id in this task; job_status without jobId lists them.")

    private fun JsonObjectBuilder.jobFields(j: SandboxJobs.Job) {
        put("jobId", j.id); put("status", j.status); put("runtimeMs", j.runtimeMs)
        j.exitCode?.let { put("exitCode", it) }
        put("outputBytes", j.totalBytes)
    }

    internal fun jobStatus(a: Args): ToolExecution {
        val id = jobArg(a) ?: return ToolExecution(okObj {
            put("jobs", JsonArray(jobs.all().map { j -> buildJsonObject { jobFields(j); put("command", j.command.take(200)) } }))
        })
        val j = jobs.get(id) ?: return noJob(id)
        return ToolExecution(okObj { jobFields(j); put("command", j.command.take(200)) })
    }

    internal fun jobOutput(a: Args): ToolExecution {
        val id = jobArg(a)!!
        val j = jobs.get(id) ?: return noJob(id)
        val offset = (a.int("offset", 0, Int.MAX_VALUE) ?: 0).toLong()
        val limit = a.int("limit", 1, MAX_JOB_READ) ?: DEFAULT_JOB_READ
        a.int("waitSec", 0, 30)?.takeIf { it > 0 }?.let { j.await(offset, it * 1000L) }
        val running = j.running
        val (bytes, from) = j.read(offset, limit)
        val total = j.totalBytes
        // 从字的中间开始(前面的丢掉了)时跳过残字节;没读到末尾时,末尾不完整的字留给下一次
        var skip = 0
        if (from > offset) while (skip < 3 && skip < bytes.size && (bytes[skip].toInt() and 0xC0) == 0x80) skip++
        val end = maxOf(if (!running && from + bytes.size >= total) bytes.size else utf8Complete(bytes), skip)
        val text = String(bytes, skip, end - skip, Charsets.UTF_8)
        val next = from + end
        return ToolExecution(okObj {
            jobFields(j)
            put("offset", from); put("output", text); put("nextOffset", next)
            if (from > offset) put("skippedBytes", from - offset)
            put("eof", !running && next >= total)
        })
    }

    internal fun jobStop(a: Args): ToolExecution {
        val id = jobArg(a)!!
        val j = jobs.get(id) ?: return noJob(id)
        j.stop()
        return ToolExecution(okObj { jobFields(j) })
    }

    internal suspend fun runScript(a: Args, ws: String, network: Boolean, callId: String = "script", sub: SubActions? = null, tools: ToolIndex? = null): ToolExecution {
        val source = a.str("source", max = 300)!!
        val script = a.str("script", max = 500)!!
        val args = scriptArgs(a.o["args"])
        val timeout = a.int("timeoutSec", 1, 600) ?: DEFAULT_TIMEOUT_SEC
        val skillDir = SandboxPaths.normalize(source, SandboxPaths.SKILLS)?.takeIf { it.startsWith("${SandboxPaths.SKILLS}/") }
            ?: return unavailable("source must be a directory under ${SandboxPaths.SKILLS}, e.g. skills/documents.")
        val path = SandboxPaths.normalize(script, skillDir)?.takeIf { it.startsWith("$skillDir/") }
            ?: return unavailable("script must be a path inside the source directory, e.g. scripts/tool.py.")
        val skillRel = skillDir.removePrefix("${SandboxPaths.SKILLS}/")
        val rel = path.removePrefix("$skillDir/")
        // 清单的 file 写技能目录下的路径;只写了文件名(相对 scripts/)的也认
        // 先把技能目录核对成打包的那份:App 更新带来的新脚本立刻可用,被改过的换回原样
        sandbox.prepare()
        val entry = sandbox.scriptManifest(skillRel).firstOrNull { it.file == rel || "scripts/${it.file}" == rel }
            ?: return unavailable("$rel is not listed as a runnable script of $skillRel (knowledge_read or skill_read lists its scripts).")
        val interpreter = entry.interpreter ?: ScriptManifest.interpreterFor(rel)
            ?: return unavailable("only .py, .mjs, .js, .sh and .bash scripts can be run.")
        val (runnable, why) = ScriptManifest.effectiveRunnable(entry, network)
        if (!runnable) return unavailable("$rel is not runnable now: $why.")
        if (sandbox.hostPath(ws, path, forWrite = false)?.isFile != true) return unavailable("$rel is missing from the source directory.")
        storageLow()?.let { return it }
        // 导入的技能:头一次跑时补装它要的程序和库(本进程装好过的不再查)
        val installs = entry.needs.filter { n -> listOf("apk:", "py:", "npm:").any(n::startsWith) }
        if (skillRel.startsWith("${ImportedSkillNote.DIR}/") && installs.isNotEmpty() && installs.toSet() !in preparedNeeds) {
            onProgress("preparing what $skillRel needs")
            val r = sandbox.run(ws, listOf("/bin/sh", "-c", SkillDeps.installScript(installs)), null, INSTALL_TIMEOUT_MS, onProgress)
            if (r.exitCode == 0) preparedNeeds += installs.toSet()
            else {
                val missing = r.output.lineSequence().firstOrNull { it.startsWith("MISSING:") }?.removePrefix("MISSING:")?.trim()
                return unavailable("could not install what $rel needs" + (missing?.let { " ($it)" } ?: "") + ". " +
                    (if (!network) ScriptManifest.NEEDS_NETWORK + ", then try again." else "Tell the user; the script was not run."))
            }
        }
        // /opt/mika/skills 在沙箱里写得动(PRoot 的绑定可写),所以跑之前逐字节核对打包的那份
        if (!sandbox.verifyScript(skillRel, rel)) return unavailable("$rel differs from the copy that comes with Galaxy and could not be restored, so it was not run.")
        (onScript ?: onCommand)((listOf("$skillRel/$rel") + args).joinToString(" "))
        return commandResult(sandbox.runWithPhone(ws, listOf(interpreter, path) + args, null, timeout * 1000L, onProgress,
            phoneHandler(callId, sub, tools)), ws)
    }

    /** 能调哪些由工具自己声明([com.wangzan101.mika.core.tool.ToolInfo.sandboxCallable]);没给工具表时一个都不开放。 */
    private fun phoneHandler(callId: String, sub: SubActions?, tools: ToolIndex?): PhoneCommandHandler? = sub?.let { runner ->
        val sequence = AtomicInteger()
        PhoneCommandHandler { requested, args ->
            val tool = when (requested.removePrefix("phone_")) {
                "type" -> "phone_type_text"
                "clear" -> "phone_clear_text"
                "key" -> "phone_press_key"
                "launch" -> "phone_launch_app"
                "dump" -> "phone_list_elements"
                else -> "phone_${requested.removePrefix("phone_")}"
            }
            if (tools?.get(tool)?.sandboxCallable != true) buildJsonObject { put("ok", false); put("error", "unknown_phone_command") }
            else runner.run(Part.ToolCall("$callId.phone${sequence.incrementAndGet()}", tool, args.toString())).content
        }
    }

    private fun scriptArgs(v: kotlinx.serialization.json.JsonElement?): List<String> {
        if (v == null || v is JsonNull) return emptyList()
        if (v !is JsonArray) throw ArgError("args", "must be an array of strings")
        if (v.size > MAX_SCRIPT_ARGS) throw ArgError("args", "must have at most $MAX_SCRIPT_ARGS items")
        return v.map { e ->
            val p = e as? JsonPrimitive
            if (p == null || !p.isString || p.content.length > 10_000) throw ArgError("args", "items must be strings up to 10000 characters")
            p.content
        }
    }

    private fun storageLow(): ToolExecution? =
        if (sandbox.freeBytes() < MIN_FREE) fail("storage_low", "The phone has less than 500 MB free, so sandbox commands are refused. Tell the user to free up space.", recoverable = false)
        else null

    private suspend fun commandResult(r: CommandResult, ws: String): ToolExecution {
        val (shown, clipped) = OutputClip.clip(r.output)
        val truncated = clipped || r.droppedBytes > 0
        // 存不下完整输出也照样交出结果
        val full = if (clipped) runCatching { sandbox.tree.shared { sandbox.saveOutput(ws, r.output) } }.getOrNull() else null
        val hints = listOfNotNull(
            HINT_TIMED_OUT.takeIf { r.timedOut },
            HINT_KILLED.takeIf { r.killedBySystem },
            HINT_TRUNCATED.takeIf { full != null },
            HINT_DROPPED.takeIf { r.droppedBytes > 0 },
            workspaceHint(ws),
        )
        return ToolExecution(buildJsonObject {
            put("ok", r.exitCode == 0 && !r.timedOut)
            put("exitCode", r.exitCode); put("timedOut", r.timedOut); put("killedBySystem", r.killedBySystem)
            put("durationMs", r.durationMs); put("output", shown); put("outputTruncated", truncated)
            full?.let { put("fullOutputPath", it) }
            if (r.droppedBytes > 0) put("droppedBytes", r.droppedBytes)
            put("network", if (r.network) "on" else "off")
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
        })
    }

    /** 工作区用到设置上限的一半时提醒清理;上限本身由设置 › 任务运行 › 单个工作区上限决定。 */
    private fun workspaceHint(ws: String): String? {
        val max = sandbox.workspaceMaxBytes()
        val warn = max / 2
        return hintWorkspaceBig(warn, max).takeIf { sandbox.workspaceBytes(ws) > warn }
    }

    /** 工作区超过设置的上限时拒绝写(write_file/edit_file 共用);没超为 null。 */
    private fun workspaceFull(ws: String): ToolExecution? {
        val max = sandbox.workspaceMaxBytes()
        if (sandbox.workspaceBytes(ws) <= max) return null
        return fail("storage_low", "The workspace uses more than ${capacity(max)}, so writing is refused. Delete files you no longer need.", recoverable = false)
    }

    /** 规范化后的沙箱路径与它在关口里的 (根目录, 相对路径);越界(含链接指到外面)为 null。 */
    private class Target(val path: String, val root: File, val rel: String) {
        val host: File get() = if (rel.isEmpty()) root else File(root, rel)
    }

    private fun resolve(ws: String, raw: String, write: Boolean): Target? {
        val n = SandboxPaths.normalize(raw) ?: return null
        if (write && !SandboxPaths.isWritable(n)) return null
        // 先按路径判断越界,给出清楚的错误;真正读写时关口在句柄上再核一次
        sandbox.hostPath(ws, n, write) ?: return null
        val (root, rel) = sandbox.hostRoot(ws, n, write) ?: return null
        return Target(n, root, rel)
    }

    /** 关口拒绝时的工具结果:错误码原样,消息带上沙箱路径。 */
    private fun refused(path: String, e: SandboxError): ToolExecution = when (e.code) {
        WorkspaceFileGate.FILE_NOT_FOUND -> fail(e.code, "$path does not exist.")
        WorkspaceFileGate.NOT_A_FILE -> fail(e.code, "$path is not a regular file (a directory, link or special file); list directories with run_command (ls). ${e.message}")
        WorkspaceFileGate.OUTSIDE -> outside()
        else -> fail(e.code, "$path: ${e.message}", e.recoverable)
    }

    internal fun readFile(a: Args, ws: String): ToolExecution {
        val path = a.str("path", max = 4096)!!
        if (FolderFiles.owns(path)) return readFolder(a, path)
        val t = resolve(ws, path, write = false) ?: return outside()
        val offset = a.int("offset", 0, Int.MAX_VALUE) ?: 0
        val limit = a.int("limit", 1, MAX_READ_BYTES) ?: DEFAULT_READ
        val startLine = a.int("startLine", 1, Int.MAX_VALUE)
        val lineCount = a.int("lineCount", 1, MAX_LINES)
        val g = try { sandbox.files.openRead(t.root, t.rel) } catch (e: SandboxError) { return refused(t.path, e) }
        return g.use {
            if ((startLine != null || lineCount != null) && IMAGE_TYPES[g.name.substringAfterLast('.', "").lowercase()] == null)
                readLines(t.path, g, startLine ?: 1, lineCount ?: DEFAULT_LINES, limit)
            else withSha(readOpened(t.path, g, offset, limit), g)
        }
    }

    /** 文本读取的结果补上整个文件的 sha256(不超过 [HASH_MAX] 时),给 write_file / edit_file 的 expectedSha256 用。 */
    private fun withSha(r: ToolExecution, g: GatedFile): ToolExecution {
        if (r.content["ok"] != JsonPrimitive(true) || r.image != null || g.size > HASH_MAX) return r
        return ToolExecution(JsonObject(r.content + ("sha256" to JsonPrimitive(hashOf(g)))))
    }

    private fun hashOf(g: GatedFile): String {
        val md = MessageDigest.getInstance("SHA-256")
        var pos = 0L
        while (true) {
            val chunk = g.read(pos, 65_536)
            if (chunk.isEmpty()) break
            md.update(chunk)
            pos += chunk.size
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 按行读:第 [start] 行起至多 [count] 行,内容不超过 [limit] 字符(至少给一行)。 */
    private fun readLines(path: String, g: GatedFile, start: Int, count: Int, limit: Int): ToolExecution {
        val size = g.size
        val ext = g.name.substringAfterLast('.', "").lowercase()
        if (size > HASH_MAX) return fail("file_too_large", "$path is ${size / MB} MB; read files over 16 MB by offset and limit instead of lines.")
        val bytes = g.read(0, size.toInt())
        val (text, _) = decodeUtf8(bytes, 0, true) ?: return notText(path, size, KNOWN_TYPES[ext] ?: "application/octet-stream", "This file is not UTF-8 text.")
        val lines = text.split('\n').toMutableList()
        val trailing = lines.size > 1 && lines.last().isEmpty()
        if (trailing || text.isEmpty()) lines.removeAt(lines.size - 1)
        val total = lines.size
        val from = minOf(start - 1, total)
        val out = StringBuilder()
        var end = from
        while (end < total && end - from < count) {
            val piece = if (end + 1 < total || trailing) lines[end] + "\n" else lines[end]
            if (end > from && out.length + piece.length > limit) break
            out.append(piece)
            end++
        }
        return ToolExecution(okObj {
            put("path", path); put("size", size); put("startLine", from + 1); put("lineCount", end - from); put("totalLines", total)
            put("content", out.toString()); put("sha256", FolderFiles.hash(bytes)); put("eof", end >= total)
            if (end < total) put("nextLine", end + 1)
        })
    }

    /** 读一张图给看图模型看:不检查主模型能不能看图,越界/非图/过大照 read_file 拒绝。 */
    internal fun readImage(a: Args, ws: String): ToolExecution {
        val t = resolve(ws, a.str("path", max = 4096)!!, write = false) ?: return outside()
        val g = try { sandbox.files.openRead(t.root, t.rel) } catch (e: SandboxError) { return refused(t.path, e) }
        return g.use { readImageOpened(t.path, it) }
    }

    private fun readImageOpened(path: String, g: GatedFile): ToolExecution {
        val size = g.size
        val ext = g.name.substringAfterLast('.', "").lowercase()
        val type = IMAGE_TYPES[ext] ?: return notText(path, size, KNOWN_TYPES[ext] ?: "application/octet-stream", "This file is not an image (png/jpg/webp).")
        if (size > MAX_IMAGE) return fail("file_too_large", "$path is ${size / MB} MB; images over 5 MB are not viewed. Make a smaller copy first.")
        return ToolExecution(okObj { put("path", path); put("size", size); put("type", type) }, image = g.read(0, size.toInt()))
    }

    private fun readOpened(path: String, g: GatedFile, offset: Int, limit: Int): ToolExecution {
        val size = g.size
        val ext = g.name.substringAfterLast('.', "").lowercase()
        IMAGE_TYPES[ext]?.let { type ->
            if (!visionEnabled) return notText(path, size, type, "This is an image, and the current model cannot view images.")
            if (size > MAX_IMAGE) return fail("file_too_large", "$path is ${size / MB} MB; images over 5 MB are not returned. Make a smaller copy first.")
            return ToolExecution(okObj { put("path", path); put("size", size); put("type", type) }, image = g.read(0, size.toInt()))
        }
        val bytes = if (offset >= size) ByteArray(0) else g.read(offset.toLong(), minOf(limit.toLong(), size - offset).toInt())
        // 从字的中间开始读:跳过开头的残字节
        var skip = 0
        if (offset > 0) while (skip < 3 && skip < bytes.size && (bytes[skip].toInt() and 0xC0) == 0x80) skip++
        val eof = offset + bytes.size >= size
        val (text, used) = decodeUtf8(bytes, skip, eof) ?: return notText(path, size, KNOWN_TYPES[ext] ?: "application/octet-stream", "This file is not UTF-8 text.")
        val next = offset + skip + used
        return ToolExecution(okObj {
            put("path", path); put("size", size); put("offset", offset); put("content", text)
            put("eof", next >= size)
            if (next < size) put("nextOffset", next)
        })
    }

    /** [b] 里到最后一个完整的字为止的长度(末尾半个字不算)。 */
    private fun utf8Complete(b: ByteArray): Int {
        var i = b.size - 1
        var back = 0
        while (i >= 0 && back < 3 && (b[i].toInt() and 0xC0) == 0x80) { i--; back++ }
        if (i < 0) return b.size
        val lead = b[i].toInt() and 0xFF
        val need = when { lead < 0x80 -> 1; lead >= 0xF0 -> 4; lead >= 0xE0 -> 3; lead >= 0xC0 -> 2; else -> 1 }
        return if (b.size - i < need) i else b.size
    }

    /** 严格按 UTF-8 解码;不是文本(解不开或含 NUL)为 null。没读到文件末尾时,末尾不完整的字留给下一次。 */
    private fun decodeUtf8(bytes: ByteArray, from: Int, eof: Boolean): Pair<String, Int>? {
        val dec = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val input = ByteBuffer.wrap(bytes, from, bytes.size - from)
        val out = CharBuffer.allocate(bytes.size)
        if (dec.decode(input, out, eof).isError) return null
        if (eof && (dec.flush(out).isError || input.hasRemaining())) return null
        out.flip()
        val s = out.toString()
        if ('\u0000' in s) return null
        return s to (input.position() - from)
    }

    internal fun writeFile(a: Args, ws: String): ToolExecution {
        val raw = a.str("path", max = 4096)!!
        val content = a.str("content", min = 0)!!.toByteArray(Charsets.UTF_8)
        val append = a.bool("append", false)
        if (FolderFiles.owns(raw)) return writeFolder(a, raw, content, append)
        val t = resolve(ws, raw, write = true) ?: return outside()
        val path = t.path
        if (content.size > MAX_WRITE) return fail("file_too_large", "content is ${content.size} bytes; at most 1 MB per write. Write in parts with append.")
        workspaceFull(ws)?.let { return it }
        a.str("expectedSha256", max = 64)?.let { expected -> changedSince(t, expected)?.let { return it } }
        // 非 append:同一目录写临时文件再改名,写到一半失败(磁盘满、进程被杀)原文件还在;
        // append:已有的文件在句柄上核实(普通文件、一个硬链接、在工作区里)之后接着写
        val size = try {
            if (append) sandbox.files.openWrite(t.root, t.rel, true).use { g -> g.write(content); g.currentSize() }
            else overwrite(t, content)
        } catch (e: SandboxError) {
            return if (e.code == WorkspaceFileGate.NOT_A_FILE) fail(e.code, "$path exists and is not a regular file (a directory, link or special file). ${e.message}")
            else refused(path, e)
        }
        val hint = workspaceHint(ws)
        val sha = if (!append) FolderFiles.hash(content)
        else if (size <= HASH_MAX) runCatching { sandbox.files.openRead(t.root, t.rel).use(::hashOf) }.getOrNull() else null
        return ToolExecution(okObj {
            put("path", path); put("bytesWritten", content.size); put("size", size)
            sha?.let { put("sha256", it) }
            hint?.let { put("hint", it) }
        })
    }

    /**
     * 整个换掉 [t] 的内容:先按原来的方式核实已有文件(普通文件、一个硬链接、在根目录里),再在同一目录写临时文件改名。
     * 改名成功前原文件一直是旧内容,磁盘满或进程被杀只损失临时文件。文件不存在就按新建处理。
     * 已有文件的权限位跟着保留(openWrite 对已有文件不改权限);读不到时按 [NEW_FILE_MODE]。
     */
    private fun overwrite(t: Target, bytes: ByteArray): Long {
        val mode = try {
            sandbox.files.openRead(t.root, t.rel).use { fileMode(t.host) ?: NEW_FILE_MODE }
        } catch (e: SandboxError) {
            if (e.code != WorkspaceFileGate.FILE_NOT_FOUND) throw e
            NEW_FILE_MODE
        }
        sandbox.files.replace(t.root, t.rel, bytes, mode)
        return bytes.size.toLong()
    }

    /** [file] 的权限位;读不到(文件刚被删、系统不支持)时为 null。 */
    private fun fileMode(file: File): Int? = runCatching {
        Files.getPosixFilePermissions(file.toPath(), LinkOption.NOFOLLOW_LINKS)
            .fold(0) { m, p -> m or (PERM_BITS[p] ?: 0) }
    }.getOrNull()

    private fun changed(path: String) =
        fail("file_changed", "$path changed since it was read (sha256 differs). Nothing was written; read it again and reconcile the changes.")

    /** 文件从上次读到现在变了(sha256 对不上、或已经没了)时的拒绝;没变为 null。 */
    private fun changedSince(t: Target, expected: String): ToolExecution? {
        val now = try { sandbox.files.openRead(t.root, t.rel).use(::hashOf) } catch (e: SandboxError) {
            if (e.code == WorkspaceFileGate.FILE_NOT_FOUND) return fail("file_changed", "${t.path} no longer exists. Nothing was written.")
            return refused(t.path, e)
        }
        return if (now.equals(expected, ignoreCase = true)) null else changed(t.path)
    }

    internal fun editFile(a: Args, ws: String): ToolExecution {
        val raw = a.str("path", max = 4096)!!
        val old = a.str("old", min = 0, max = MAX_WRITE.toInt())!!
        if (old.isEmpty()) throw ArgError("old", "must not be empty")
        val new = a.str("new", min = 0, max = MAX_WRITE.toInt())!!
        val count = a.int("count", 1, 10_000) ?: 1
        val expected = a.str("expectedSha256", max = 64)
        if (FolderFiles.owns(raw)) {
            val before = folders(raw).read(raw)
            if (expected != null && !FolderFiles.hash(before).equals(expected, ignoreCase = true)) return changed(raw)
            val text = decodeUtf8(before, 0, true)?.first ?: return fail("not_text", "Only UTF-8 text is supported in granted folders.")
            val edited = replaceExact(raw, text, old, new, count).let { (refusal, out) -> out ?: return refusal!! }
            val r = writeFolder(a, raw, edited.toByteArray(Charsets.UTF_8), false, FolderFiles.hash(before))
            return if (r.content["ok"] == JsonPrimitive(true)) ToolExecution(JsonObject(r.content + ("replacements" to JsonPrimitive(count)))) else r
        }
        val t = resolve(ws, raw, write = true) ?: return outside()
        workspaceFull(ws)?.let { return it }
        var mode = NEW_FILE_MODE
        val before = try {
            sandbox.files.openRead(t.root, t.rel).use { g ->
                if (g.size > HASH_MAX) return fail("file_too_large", "${t.path} is ${g.size / MB} MB; edit_file handles files up to 16 MB. Use run_command instead.")
                mode = fileMode(t.host) ?: NEW_FILE_MODE
                g.read(0, g.size.toInt())
            }
        } catch (e: SandboxError) { return refused(t.path, e) }
        if (expected != null && !FolderFiles.hash(before).equals(expected, ignoreCase = true)) return changed(t.path)
        val text = decodeUtf8(before, 0, true)?.first ?: return notText(t.path, before.size.toLong(), "application/octet-stream", "This file is not UTF-8 text.")
        val edited = replaceExact(t.path, text, old, new, count).let { (refusal, out) -> out ?: return refusal!! }
        val bytes = edited.toByteArray(Charsets.UTF_8)
        // 同一目录写临时文件再改名:写到一半失败时原文件仍是旧内容;权限位沿用原来的
        val size = try {
            sandbox.files.replace(t.root, t.rel, bytes, mode)
            bytes.size.toLong()
        } catch (e: SandboxError) { return refused(t.path, e) }
        val hint = workspaceHint(ws)
        return ToolExecution(okObj {
            put("path", t.path); put("replacements", count); put("size", size); put("sha256", FolderFiles.hash(bytes))
            hint?.let { put("hint", it) }
        })
    }

    /** [old] 在 [text] 里不重叠地出现恰好 [count] 次时全部换成 [new];次数不对时给出拒绝(什么也不写)。 */
    private fun replaceExact(path: String, text: String, old: String, new: String, count: Int): Pair<ToolExecution?, String?> {
        var found = 0
        var i = text.indexOf(old)
        while (i >= 0) { found++; i = text.indexOf(old, i + old.length) }
        if (found == count) return null to text.replace(old, new)
        val why = if (found == 0) "old was not found in $path (it must match exactly, including whitespace and line breaks)."
        else "old matches $found times in $path, but count is $count. Include more surrounding text to pick one place, or set count to $found to replace them all."
        val r = fail("match_count_mismatch", "$why Nothing was written.")
        return ToolExecution(JsonObject(r.content + ("matches" to JsonPrimitive(found)))) to null
    }

    // 路径段开头的「**/」也匹配零层目录(Java 的 glob 要求至少一层):「**/x.csv」能匹配 x.csv
    private fun globMatcher(g: String): PathMatcher {
        val fs = FileSystems.getDefault()
        // 「**/」本来就写在 {} 里时不能再套一层 {},照原样用
        return try { fs.getPathMatcher("glob:" + g.replace(Regex("(?<![^/])\\*\\*/"), "{**/,}")) } catch (e: PatternSyntaxException) { fs.getPathMatcher("glob:$g") }
    }

    internal fun listFiles(a: Args, ws: String): ToolExecution {
        val t = resolve(ws, a.str("path", max = 4096) ?: SandboxPaths.WORKSPACE, write = false) ?: return outside()
        val base = t.path
        val glob = a.str("glob", max = 300)?.let { g -> globMatcher(g) to ('/' in g) }
        val recursive = a.bool("recursive", false)
        val max = a.int("maxEntries", 1, MAX_LIST) ?: DEFAULT_LIST
        val rootPath = t.host.toPath()
        if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS)) {
            if (t.rel.isEmpty() && SandboxPaths.isWritable(base)) return ToolExecution(okObj { put("entries", JsonArray(emptyList())); put("truncated", false) })
            return fail("file_not_found", "$base does not exist.")
        }
        val entries = mutableListOf<JsonObject>()
        var truncated = false
        // 不跟随符号链接:链接只列出来,不进去
        Files.walk(rootPath, if (recursive) Int.MAX_VALUE else 1).use { stream ->
            val it = stream.iterator()
            while (it.hasNext()) {
                val p = it.next()
                if (p == rootPath && Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)) continue
                if (glob != null && !glob.first.matches(if (glob.second) p.relativeTo(rootPath) else p.fileName)) continue
                if (entries.size >= max) { truncated = true; break }
                val at = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                entries += buildJsonObject {
                    put("path", sandboxPathOf(base, rootPath, p))
                    put("type", when { at.isRegularFile -> "file"; at.isDirectory -> "dir"; at.isSymbolicLink -> "link"; else -> "other" })
                    if (at.isRegularFile) put("size", at.size())
                    put("mtime", at.lastModifiedTime().toInstant().toString())
                }
            }
        }
        return ToolExecution(okObj {
            put("entries", JsonArray(entries.sortedBy { (it["path"] as JsonPrimitive).content })); put("truncated", truncated)
            if (truncated) put("hint", "Only the first $max entries are listed. Narrow it with path or glob, or raise maxEntries (at most $MAX_LIST).")
        })
    }

    internal suspend fun searchFiles(a: Args, ws: String): ToolExecution {
        val raw = a.str("pattern", max = 1000)!!
        val regex = try { Regex(raw) } catch (e: PatternSyntaxException) { throw ArgError("pattern", "not a valid regular expression: ${e.description}") }
        val t = resolve(ws, a.str("path", max = 4096) ?: SandboxPaths.WORKSPACE, write = false) ?: return outside()
        val base = t.path
        val glob = a.str("glob", max = 300)?.let { g -> globMatcher(g) to ('/' in g) }
        val rootPath = t.host.toPath()
        if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS)) {
            // 工作区本身还没建(读不建目录):就是空的,不算找不到
            if (t.rel.isEmpty() && SandboxPaths.isWritable(base)) return ToolExecution(okObj { put("matches", JsonArray(emptyList())); put("truncated", false) })
            return fail("file_not_found", "$base does not exist.")
        }
        val matches = mutableListOf<JsonObject>()
        var stoppedBy: String? = null
        var files = 0
        var bytesRead = 0L
        val deadline = System.nanoTime() + search.timeMs * 1_000_000
        // 不跟随符号链接:链接可能指到工作区外面;边走边搜,不先把整棵树列出来
        Files.walk(rootPath).use { stream ->
            val it = stream.iterator()
            while (it.hasNext()) {
                currentCoroutineContext().ensureActive()
                val p = it.next()
                if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue
                if (glob != null && !glob.first.matches(if (glob.second) p.relativeTo(rootPath) else p.fileName)) continue
                // 列目录只用来找文件;读内容走关口,中途被换成链接的读不到
                val rel = listOf(t.rel, rootPath.relativize(p).joinToString("/") { it.name }).filter { it.isNotEmpty() }.joinToString("/")
                val g = try { sandbox.files.openRead(t.root, rel) } catch (e: SandboxError) { continue }
                val bytes = g.use {
                    val size = it.size
                    if (size > SEARCH_FILE_MAX) return@use null
                    if (++files > search.maxFiles || bytesRead + size > search.maxBytes) { stoppedBy = "size"; return@use null }
                    bytesRead += size
                    it.read(0, size.toInt())
                }
                if (stoppedBy != null) break
                val text = bytes?.let { decodeUtf8(it, 0, eof = true)?.first } ?: continue
                try {
                    for ((i, line) in text.lineSequence().withIndex()) {
                        if (!regex.containsMatchIn(Deadlined(line, deadline))) continue
                        if (matches.size >= MAX_MATCHES) { stoppedBy = "matches"; break }
                        matches += buildJsonObject {
                            put("file", sandboxPathOf(base, rootPath, p)); put("line", i + 1); put("text", line.take(MATCH_TEXT))
                        }
                    }
                } catch (e: SearchTimeout) {
                    stoppedBy = "time"
                }
                if (stoppedBy != null) break
                if (System.nanoTime() > deadline) { stoppedBy = "time"; break }
            }
        }
        return ToolExecution(okObj {
            put("matches", JsonArray(matches)); put("truncated", stoppedBy != null)
            when (stoppedBy) {
                "size" -> put("hint", "Stopped after searching ${search.maxFiles} files or ${search.maxBytes / MB} MB. Narrow it with path or glob.")
                "time" -> put("hint", "Stopped after ${search.timeMs / 1000} seconds; the pattern may be too slow. Simplify it or narrow it with path or glob.")
            }
        })
    }

    private fun sandboxPathOf(base: String, root: Path, p: Path): String {
        if (p == root) return base
        return "$base/" + p.relativeTo(root).joinToString("/") { it.name }
    }

    internal suspend fun shareFile(a: Args, ws: String): ToolExecution {
        val (f, name) = withContext(Dispatchers.IO) { ShareRules.check(sandbox, ws, a.str("path", max = 4096)!!, a.str("name", min = 0, max = 200)) }
        a.str("folderPath", max = 4096)?.let { target ->
            if (!FolderFiles.owns(target)) return fail("invalid_folder_path", "folderPath must be under a granted /folders path.")
            return sandbox.tree.shared { withContext(Dispatchers.IO) {
                val source = resolve(ws, a.str("path", max = 4096)!!, write = false) ?: return@withContext outside()
                sandbox.files.openRead(source.root, source.rel).use { g ->
                    if (g.size > FolderFiles.MAX_BYTES) return@withContext fail("file_too_large", "Granted-folder text files are limited to 1 MiB.")
                    val result = writeFolder(a, target, g.read(0, g.size.toInt()), false)
                    if (result.content["ok"] == JsonPrimitive(true))
                        ToolExecution(JsonObject(result.content + ("savedAs" to JsonPrimitive(target))))
                    else result
                }
            } }
        }
        val download = a.bool("download", false)
        val saved = sandbox.share(f, name, download)
        // 存到「下载」时回存到哪;放进对话时回对话里显示的名字。没有对话可放时 share 自己存到「下载」,路径照样回
        return ToolExecution(okObj { if (download || saved.startsWith("Download/")) put("savedAs", saved) else put("shown", saved) })
    }

    private fun notText(path: String, size: Long, type: String, why: String) = ToolExecution(buildJsonObject {
        put("ok", false); put("error", "not_text"); put("message", "$why $path is $size bytes ($type); its content is not returned.")
        put("recoverable", true); put("size", size); put("type", type)
    })

    private fun unavailable(why: String) = fail("script_unavailable", why, recoverable = false)
    private fun outside() = fail("path_outside_workspace", OUTSIDE)
}
