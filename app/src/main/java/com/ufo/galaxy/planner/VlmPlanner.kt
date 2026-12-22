package com.ufo.galaxy.planner

import com.google.gson.JsonObject
import com.ufo.galaxy.inference.LocalModelClient
import com.ufo.galaxy.inference.LocalModelClient.Message
import com.ufo.galaxy.inference.LocalPlannerService
import com.ufo.galaxy.inference.WarmupResult

/**
 * MAI-UI-2B local task planner(统一 VLM 的"规划"职责,Qwen3-VL-2B 底座的 GUI 专精模型)。
 *
 * Communicates with a llama.cpp inference server running locally at
 * [endpointUrl] (default: http://127.0.0.1:8080). The server must accept
 * OpenAI-compatible POST /v1/chat/completions requests and return a JSON response
 * containing a "choices[0].message.content" field with a JSON action plan.
 *
 * Model:   mradermacher/MAI-UI-2B-GGUF (HuggingFace, Q4_K_M + mmproj f16;2B 档 GUI SOTA)
 * Runtime: llama.cpp —— 服务端启动必须同时传入 LLM 权重与 `--mmproj` 视觉投影文件
 *          ([com.ufo.galaxy.model.ModelAssetManager.vlmMmprojPath]),否则无法处理
 *          截图输入(旧 MobileVLM 组合正是因缺 mmproj 而"从未看见过屏幕")。
 * Model file path exposed via [modelPath] for the local inference server to locate weights.
 *
 * 定位(grounding)由 [com.ufo.galaxy.grounding.VlmGroundingEngine] 调用**同一个**
 * llama.cpp 服务完成 —— 单模型双职,手机只驻留一份 2B 权重。
 *
 * Expected plan JSON from model:
 * ```json
 * {"steps":[{"action_type":"tap","intent":"click login button","parameters":{}}]}
 * ```
 *
 * All coordinates are excluded from the plan; the grounding engine resolves them.
 *
 * @param endpointUrl   Local inference server URL.
 * @param modelPath     Absolute path to the GGUF model file (passed to server at startup).
 *                      Empty string means the server locates the model itself.
 * @param maxTokens     Maximum tokens the model may generate per call.
 * @param temperature   Sampling temperature (lower = more deterministic).
 * @param timeoutMs     HTTP connect/read timeout in milliseconds.
 * @param maxRetries    Number of additional attempts after a transient failure.
 */
class VlmPlanner(
    private val endpointUrl: String = "http://127.0.0.1:8080",
    val modelPath: String = "",
    private val maxTokens: Int = 512,
    private val temperature: Double = 0.1,
    private val timeoutMs: Int = 30_000,
    private val maxRetries: Int = 1
) : LocalPlannerService {

    private val client = LocalModelClient(endpointUrl, timeoutMs)

    // 真 bug 修复(可见性竞态):warmup 在后台线程写 modelLoaded,而 EdgeExecutor /
    // 就绪探针在其它线程读 isModelLoaded() —— 无 @Volatile 时读线程可能永远看到过期值
    // (同文件的 lastWarmupResult 已标 @Volatile,本字段被漏掉)。
    @Volatile
    private var modelLoaded = false

    /** Stores the last structured warmup failure for diagnostics; null when loaded. */
    @Volatile
    var lastWarmupResult: WarmupResult = WarmupResult.failure(
        WarmupResult.WarmupStage.HEALTH_CHECK, "loadModel not yet called"
    )
        private set

    companion object {
        /** 重试线性退避基数(毫秒);第 n 次重试前等待 n×该值。 */
        private const val RETRY_BACKOFF_BASE_MS = 250L

        /**
         * 规划器的系统提示。
         *
         * 这里必须把 `parameters` 的**键**逐个写清楚，不能只写一个空对象 `{}`。
         * 此前正是只写了 `{}`：模型无从知道 `type` 要 `text`、`open_app` 要 `package`，
         * 于是几乎总是回一个空 parameters。而 [com.ufo.galaxy.loop.ExecutorBridge]
         * 在 `text` 缺省时会退回用 `intent` —— 真机上的表现就是往输入框里
         * 填进"输入搜索关键词"这句**意图描述本身**，然后这一步照样记成成功。
         *
         * `submit` 也在这里定义：填完要不要按输入法的确认键，只有规划器知道
         * （搜索框要按，聊天框按下去消息就发出去了）。默认不按。
         *
         * `finish` 是终止动作：模型用它声明"目标达成了"。此前循环把"步骤列表到头了"
         * 直接当成"任务完成"，而这是两件事 —— 规划器完全可能给出一份不足以完成任务的
         * 计划，每一步都成功，然后报"完成"。有了这个动作，两者在日志里分得开
         * （见 [com.ufo.galaxy.loop.LoopController.STOP_PLAN_EXHAUSTED]）。
         */
        private const val SYSTEM_PROMPT =
            "You are a mobile GUI agent. " +
            "Given a task goal and optional screen image, " +
            "produce a JSON action plan in this format: " +
            "{\"steps\":[{" +
            "\"action_type\":\"tap|scroll|type|open_app|back|home|finish\"," +
            "\"intent\":\"<natural language target description>\"," +
            "\"parameters\":{}" +
            "}]}. " +
            "Required parameters per action_type: " +
            "tap -> none (describe the target in intent); " +
            "scroll -> {\"direction\":\"up|down|left|right\"}; " +
            "type -> {\"text\":\"<exact literal text to type>\"," +
            "\"submit\":\"true|false\"}; " +
            "open_app -> {\"package\":\"<android package name>\"}; " +
            "back/home -> none; " +
            "finish -> none. " +
            "End the plan with a single {\"action_type\":\"finish\"} step when the " +
            "goal will be achieved by the preceding steps. Emit it only when you " +
            "believe the task is actually complete, never as filler. " +
            "For type, \"text\" must be the literal characters to enter, " +
            "never a description of what to enter. " +
            "Set \"submit\":\"true\" only when the field must be committed " +
            "(a search box, a go/enter button); leave it false otherwise. " +
            "Do not include x/y screen coordinates; describe the target intent only."

        /**
         * 「看一眼、做一步」的提示:给目标、已经做过的、现在的屏幕,只要下一个动作。
         *
         * 和 [SYSTEM_PROMPT] 的差别不在措辞:一次排到底的计划是在只见过第一屏时写的,第二步起说的都是
         * 模型**猜**会出现的界面。这里每一步都看着真实的屏幕定,`finish` 也因此是看见结果之后说的。
         *
         * `give_up` 让它能如实说做不到,而不是硬编一个动作。`finish` 的 intent 是给人看的结果。
         */
        private const val NEXT_STEP_PROMPT =
            "You operate an Android phone for its owner, one action at a time. " +
            "You are shown the CURRENT screen, the goal, and the actions already taken with their results. " +
            "Reply with ONLY one JSON object: the single next action. " +
            "{\"action_type\":\"tap|scroll|type|open_app|back|home|finish|give_up\"," +
            "\"intent\":\"<what to act on>\",\"parameters\":{}}. " +
            "tap: intent describes the element to tap; when it is one of the numbered elements listed, " +
            "also set parameters {\"element\":\"<its number>\"}. " +
            "scroll: parameters {\"direction\":\"up|down|left|right\"}. " +
            "type: parameters {\"text\":\"<exact characters to enter>\",\"submit\":\"true|false\"}; " +
            "submit only when the field must be committed (a search box). " +
            "open_app: parameters {\"package\":\"<android package name>\"}. " +
            "finish: only when the current screen shows the goal is achieved; intent is the result or answer, " +
            "one short sentence in the language of the goal. " +
            "give_up: when the goal cannot be done on this phone; intent is the reason, in the language of the goal. " +
            "Do not repeat an action that had no effect; try another way. Never include screen coordinates."

        private val NEXT_STEP_SCHEMA = LocalModelClient.schema(
            """{"type":"object","properties":{
              "action_type":{"type":"string","enum":["tap","scroll","type","open_app","back","home","finish","give_up"]},
              "intent":{"type":"string","maxLength":200},
              "parameters":{"type":"object","properties":{
                "element":{"type":"string","pattern":"^[0-9]{1,3}$"},"text":{"type":"string","maxLength":500},"submit":{"type":"string","enum":["true","false"]},
                "direction":{"type":"string","enum":["up","down","left","right"]},
                "package":{"type":"string","maxLength":120}},"additionalProperties":false}},
              "required":["action_type","intent","parameters"],"additionalProperties":false}"""
        )
    }

    override fun loadModel(): Boolean {
        val result = warmupWithResult()
        return result.success
    }

    override fun unloadModel() {
        modelLoaded = false
    }

    override fun isModelLoaded(): Boolean = modelLoaded

    /**
     * Pre-warms the VLM llama.cpp inference server by pinging /health and sending a minimal
     * 1-token dry-run completion request to bring the model weights into active memory.
     * Returns true if the server is reachable and responds to the dry-run.
     *
     * Prefer [warmupWithResult] for structured failure reporting.
     */
    override fun prewarm(): Boolean = warmupWithResult().success

    /**
     * Hardened warmup that validates:
     * 1. Health endpoint reachability.
     * 2. Dry-run inference round-trip.
     * 3. Valid response shape (choices[0].message.content present).
     *
     * Sets [modelLoaded] and [lastWarmupResult] as a side-effect.
     */
    override fun warmupWithResult(): WarmupResult {
        // Stage 1: health check
        if (!client.healthy()) {
            val result = WarmupResult.failure(
                WarmupResult.WarmupStage.HEALTH_CHECK,
                "VLM health endpoint not reachable at $endpointUrl"
            )
            modelLoaded = false
            lastWarmupResult = result
            return result
        }

        // Stage 2 / 3: dry-run inference, and a completion-shaped answer
        try {
            client.complete(listOf(Message("user", "ok")), maxTokens = 1, temperature = temperature)
        } catch (e: Exception) {
            val missing = e.message.orEmpty().startsWith("missing ")
            val result = WarmupResult.failure(
                if (missing) WarmupResult.WarmupStage.RESPONSE_VALIDATION
                else WarmupResult.WarmupStage.DRY_RUN_INFERENCE,
                "VLM dry-run ${if (missing) "response" else "inference failed:"} ${e.message}"
            )
            modelLoaded = false
            lastWarmupResult = result
            return result
        }

        val result = WarmupResult.success()
        modelLoaded = true
        lastWarmupResult = result
        return result
    }

    override fun plan(
        goal: String,
        constraints: List<String>,
        screenshotBase64: String?
    ): LocalPlannerService.PlanResult = plan(goal, constraints, screenshotBase64, null)

    /**
     * 双通道规划:截图 + 无障碍树元素清单同帧注入 prompt(同时在场、综合判断)。
     * structuredContext 为空时与旧版行为一致。
     */
    override fun plan(
        goal: String,
        constraints: List<String>,
        screenshotBase64: String?,
        structuredContext: String?
    ): LocalPlannerService.PlanResult {
        val prompt = buildPrompt(goal, constraints, history = emptyList(), structuredContext)
        return callModelWithRetry(prompt, screenshotBase64)
    }

    override fun replan(
        goal: String,
        constraints: List<String>,
        failedStep: LocalPlannerService.PlanStep,
        error: String,
        screenshotBase64: String?
    ): LocalPlannerService.PlanResult {
        val history = listOf(
            "Failed step: action=${failedStep.action_type} intent=\"${failedStep.intent}\" error=$error"
        )
        val prompt = buildPrompt(goal, constraints, history)
        return callModelWithRetry(prompt, screenshotBase64)
    }

    override fun nextStep(
        goal: String,
        constraints: List<String>,
        history: List<String>,
        screenshotBase64: String?,
        structuredContext: String?
    ): LocalPlannerService.PlanResult = callModelWithRetry(
        buildString {
            append("Goal: $goal\n")
            if (constraints.isNotEmpty()) append("Constraints: ${constraints.joinToString("; ")}\n")
            if (history.isEmpty()) append("Nothing has been done yet.\n")
            else append("Done so far:\n${history.joinToString("\n")}\n")
            if (!structuredContext.isNullOrBlank()) {
                append("Elements on the current screen (accessibility tree):\n$structuredContext\n")
            }
            append("What is the single next action?")
        },
        screenshotBase64,
        system = NEXT_STEP_PROMPT,
        schema = NEXT_STEP_SCHEMA
    )

    private fun buildPrompt(
        goal: String,
        constraints: List<String>,
        history: List<String>,
        structuredContext: String? = null
    ): String = buildString {
        append("Goal: $goal\n")
        if (constraints.isNotEmpty()) {
            append("Constraints: ${constraints.joinToString("; ")}\n")
        }
        if (history.isNotEmpty()) {
            append("History: ${history.joinToString(" | ")}\n")
        }
        // 结构化通道:与截图同帧的无障碍树元素清单,给规划提供确定性的屏幕语义。
        if (!structuredContext.isNullOrBlank()) {
            append("Known screen elements (accessibility tree):\n$structuredContext\n")
        }
        append("Produce a JSON action plan.")
    }

    private fun callModelWithRetry(
        prompt: String,
        screenshotBase64: String?,
        system: String = SYSTEM_PROMPT,
        schema: JsonObject? = null
    ): LocalPlannerService.PlanResult {
        var lastError = "VLM inference failed"
        repeat(maxRetries + 1) { attempt ->
            // 真 bug 修复(重试无退避):此前失败后立即重试,本地 llama.cpp 服务在
            // 启动/过载窗口内会被连续请求打满,重试注定同样失败。加入线性退避
            // (250ms × 已失败次数),给服务恢复窗口;首次尝试不等待。
            if (attempt > 0) {
                try {
                    Thread.sleep(RETRY_BACKOFF_BASE_MS * attempt)
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return LocalPlannerService.PlanResult(steps = emptyList(), error = lastError)
                }
            }
            try {
                return parseSteps(
                    client.complete(
                        listOf(Message("system", system), Message("user", prompt, screenshotBase64)),
                        maxTokens, temperature, schema
                    )
                )
            } catch (e: Exception) {
                lastError = "VLM inference failed (attempt ${attempt + 1}): ${e.message}"
            }
        }
        return LocalPlannerService.PlanResult(steps = emptyList(), error = lastError)
    }

    /** 一份计划(`{"steps":[…]}`)或单个动作(`{"action_type":…}`)都认。 */
    private fun parseSteps(content: String): LocalPlannerService.PlanResult {
        val root = LocalModelClient.jsonObjectIn(content)
            ?: return LocalPlannerService.PlanResult(emptyList(), error = "VLM: failed to parse plan JSON")
        return try {
            val steps = when {
                root.has("steps") -> root.getAsJsonArray("steps").map { it.asJsonObject }
                root.has("action_type") -> listOf(root)
                else -> return LocalPlannerService.PlanResult(emptyList(), error = "VLM: no steps array in plan")
            }
            LocalPlannerService.PlanResult(
                steps = steps.map { obj ->
                    LocalPlannerService.PlanStep(
                        action_type = obj.get("action_type")?.asString ?: "tap",
                        intent = obj.get("intent")?.asString ?: "",
                        parameters = obj.getAsJsonObject("parameters")
                            ?.entrySet()
                            ?.associate { (k, v) -> k to v.asString }
                            ?: emptyMap()
                    )
                }
            )
        } catch (e: Exception) {
            LocalPlannerService.PlanResult(emptyList(), error = "VLM: unexpected parse error: ${e.message}")
        }
    }
}
