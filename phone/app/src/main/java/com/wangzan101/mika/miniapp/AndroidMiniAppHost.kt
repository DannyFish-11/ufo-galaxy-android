package com.wangzan101.mika.miniapp

import android.content.Context
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.workspace.SandboxPaths
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.modelFor
import com.wangzan101.mika.settings.readTimeoutMsFor
import com.wangzan101.mika.task.TaskService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 小应用端口要 App 办的事（设计稿 §7.5）：ask_mika 派进小应用绑定的对话
 * （没绑过就新开一个并绑上）；ai 调轻量模型（没配用主模型）；script 在小应用专用的沙箱工作区 `miniapp-<id>` 里跑，限 60 秒。
 */
class AndroidMiniAppHost(context: Context) : MiniAppHost {
    private val app = context.applicationContext

    override fun scriptsAvailable(): Boolean = SandboxState.get(app).status.value !is SandboxStatus.Unsupported

    override suspend fun askMika(appId: String, goal: String): String {
        val conversation = MiniApps.get(app).conversationFor(appId) ?: error("no mini app $appId")
        TaskService.startFromPage(app, goal, conversation)
        return "started"
    }

    override suspend fun ai(appId: String, prompt: String): String {
        val reply = model().complete(
            Prompts.role("miniapp_ai"),
            listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Mika)),
            emptyList(),
        )
        return reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
    }

    /** 和 [model] 同一个解析(轻量模型,没配用主模型):它一次请求的读超时加余量。 */
    override fun aiQuietMs(appId: String): Long {
        val providers = ProviderStore.get(app)
        val read = if (providers.modelFor(ModelRole.Light) != null) providers.readTimeoutMsFor(ModelRole.Light)
            else providers.readTimeoutMsFor(ModelRole.Main)
        return (read ?: return MiniAppHost.DEFAULT_AI_QUIET_MS) + MiniAppHost.AI_QUIET_MARGIN_MS
    }

    /**
     * 把版本目录里的 scripts/ 整个换进工作区（连同 [file] 本身，万一它不在 scripts/ 下），输入写到
     * `/workspace/.mika/miniapp-input.json`，`python3 <脚本> <输入>`；超时、非零退出都抛出，由端口变成 script_failed。
     */
    override suspend fun script(appId: String, file: File, input: String): String {
        val sandbox = AndroidSandbox(app, SandboxState.get(app))
        val status = sandbox.awaitReady(READY_WAIT_MS)
        if (status !is SandboxStatus.Ready) error("the sandbox is not ready ($status)")
        val pkg = generateSequence(file.parentFile) { it.parentFile }.firstOrNull { File(it, APP_JSON).isFile }
            ?: error("${file.name} is not inside a mini app version")
        val script = file.relativeTo(pkg).invariantSeparatorsPath
        val workspace = WORKSPACE_PREFIX + appId
        val dirs = SandboxDirs(app)
        sandbox.tree.shared {
            withContext(Dispatchers.IO) {
                val ws = dirs.workspace(WorkspaceKey.Conversation(workspace)).apply { mkdirs() }
                // 旧版本留下的脚本不留：每次按这一版重放
                runCatching { dirs.gate.deleteTree(ws, SCRIPTS) }
                val copies = pkg.resolve(SCRIPTS).walkTopDown().filter { it.isFile }.map { it.relativeTo(pkg).invariantSeparatorsPath }.toSet() + script
                copies.forEach { rel -> dirs.gate.replace(ws, rel, pkg.resolve(rel).readBytes()) }
                dirs.gate.replace(ws, INPUT, input.toByteArray(Charsets.UTF_8))
            }
        }
        val root = SandboxPaths.WORKSPACE
        val r = sandbox.run(workspace, listOf("python3", "$root/$script", "$root/$INPUT"), null, SCRIPT_TIMEOUT_MS) {}
        if (r.timedOut) error("the script ran longer than ${SCRIPT_TIMEOUT_MS / 1000} s")
        if (r.exitCode != 0) error("the script exited with code ${r.exitCode}: ${r.output.trim().takeLast(ERROR_TAIL)}")
        return r.output
    }

    private fun model(): ChatModel {
        val providers = ProviderStore.get(app)
        return providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: error("no model is set up")
    }

    private companion object {
        const val APP_JSON = "app.json"
        const val SCRIPTS = "scripts"
        const val INPUT = ".mika/miniapp-input.json"
        const val WORKSPACE_PREFIX = "miniapp-"

        /** 设计稿 §7.5：脚本动作限 60 秒。 */
        const val SCRIPT_TIMEOUT_MS = 60_000L

        /** 运行环境还在准备时最多等多久（首次解包）。 */
        const val READY_WAIT_MS = 120_000L

        /** 失败时带回的输出尾巴。 */
        const val ERROR_TAIL = 500
    }
}
