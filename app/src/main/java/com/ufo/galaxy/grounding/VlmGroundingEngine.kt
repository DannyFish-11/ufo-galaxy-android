package com.ufo.galaxy.grounding

import com.ufo.galaxy.inference.LocalGroundingService
import com.ufo.galaxy.inference.LocalModelClient
import com.ufo.galaxy.inference.WarmupResult
import java.io.IOException

/**
 * GUI grounding engine backed by the unified MAI-UI-2B model —— Qwen3-VL-2B 底座(统一 VLM 的
 * "定位"职责)。
 *
 * Talks to the **same** local llama.cpp server as [com.ufo.galaxy.planner.VlmPlanner]
 * (default: http://127.0.0.1:8080, OpenAI-compatible POST /v1/chat/completions)。
 * 单模型双职:规划与定位共用一份 2B 权重与一个推理进程。
 *
 * 取代历史 SeeClick NCNN 栈的原因(读码 + 调研实证):
 *  - SeeClick 本体是 Qwen-VL 9.6B,官方仓从不存在 NCNN 端口,`seeclick.ncnn.param/bin`
 *    从未成功供给 —— 该定位槽位在生产上从未真正工作过;
 *  - NCNN 生态不存在任何现代 GUI 定位模型可替换,该 runtime 已整体退役。
 *
 * MAI-UI-2B 为 GUI grounding 专精训练(ScreenSpot-Pro 2B 档 SOTA,绝对像素坐标)。本引擎通过严格 JSON 指令约束
 * 输出:`{"x":<int>,"y":<int>,"confidence":<0..1>,"element":"<desc>"}`,并在解析侧做
 * code-fence 剥离与坐标钳位,保持 [LocalGroundingService] 契约(坐标只在端侧产生,
 * gateway 永不下发 x/y)不变。
 *
 * @param endpointUrl  Local llama.cpp server URL(与规划器同一服务)。
 * @param modelPath    Absolute path to the GGUF LLM weight file(供服务端定位权重;空 = 服务端自寻)。
 * @param mmprojPath   Absolute path to the mmproj vision-projector file(服务端 `--mmproj` 所需;
 *                     空 = 服务端自寻)。缺 mmproj 的服务无法处理截图 —— 这是旧栈的致命缺口,
 *                     故在此显式建模。
 * @param timeoutMs    HTTP connect/read timeout in milliseconds.
 */
class VlmGroundingEngine(
    private val endpointUrl: String = "http://127.0.0.1:8080",
    val modelPath: String = "",
    val mmprojPath: String = "",
    private val timeoutMs: Int = 15_000
) : LocalGroundingService {

    private val client = LocalModelClient(endpointUrl, timeoutMs)

    // 真 bug 修复(可见性竞态):warmup 在后台线程写 modelLoaded,GroundingFallbackLadder /
    // EdgeExecutor 在其它线程读 isModelLoaded() —— 无 @Volatile 时读线程可能长期看到
    // 过期值(同文件 lastWarmupResult 已标 @Volatile,本字段被漏掉)。
    @Volatile
    private var modelLoaded = false

    /** Stores the last structured warmup failure for diagnostics; null when loaded. */
    @Volatile
    var lastWarmupResult: WarmupResult = WarmupResult.failure(
        WarmupResult.WarmupStage.HEALTH_CHECK, "loadModel not yet called"
    )
        private set

    private companion object {
        /** 定位调用生成的 token 很少(单个 JSON 对象),小预算即可,降低尾延迟。 */
        private const val MAX_TOKENS = 96

        /**
         * 定位提示。**编号优先，像素兜底。**
         *
         * 让模型吐像素坐标，是把"认出是哪个控件"和"它在第几个像素"压进同一次生成；
         * 后一件事模型做不好（图被缩放过、要换算回全分辨率、差十几像素就点到隔壁）。
         * 所以当我们能提供一份带编号的元素清单时，让它**选编号** —— 坐标由无障碍
         * 节点自己的 bounds 给出，是精确的，而且答案可验证（编号要么在清单里要么不在）。
         *
         * 只有清单里没有对应元素时（自绘控件、Canvas、游戏界面），才退回像素坐标。
         */
        private const val SYSTEM_PROMPT =
            "You are a GUI grounding engine. You are given a phone screenshot, a target " +
            "described in natural language, and sometimes a numbered list of on-screen " +
            "elements. Reply with ONLY a JSON object, no prose, no markdown fence. " +
            "If the target is one of the numbered elements, reply " +
            "{\"index\":<int>,\"confidence\":<float 0..1>,\"element\":\"<short description>\"} " +
            "using that element's number. Prefer this form whenever it applies: it is " +
            "resolved to the element's exact bounds. " +
            "Only when no listed element matches (custom-drawn views, canvas, games), reply " +
            "{\"x\":<int>,\"y\":<int>,\"confidence\":<float 0..1>,\"element\":\"<short description>\"} " +
            "where (x, y) is the best click point in absolute pixels of the given screenshot."

        /**
         * 模型给了编号但没给置信度时用的值。
         *
         * 不是随手取的高分：编号是从**我们给定的封闭清单**里选的，答案能被直接校验
         * （在不在清单里）；这比一个自由生成的像素坐标是强得多的证据。所以它应当
         * 明显高于 [com.ufo.galaxy.local.GroundingFallbackLadder.MIN_PRIMARY_CONFIDENCE]，
         * 不然一条本来可靠的答案会被门限当噪声丢掉。
         */
        private const val INDEX_MATCH_CONFIDENCE = 0.9f

        /** 要么给编号、要么给像素;采样时就约束住,省掉围栏、闲话和解析不了的回答。 */
        private val REPLY_SCHEMA = LocalModelClient.schema(
            """{"anyOf":[
              {"type":"object","properties":{"index":{"type":"integer","minimum":0},"confidence":{"type":"number"},
                "element":{"type":"string","maxLength":80}},
                "required":["index","confidence","element"],"additionalProperties":false},
              {"type":"object","properties":{"x":{"type":"integer","minimum":0},"y":{"type":"integer","minimum":0},
                "confidence":{"type":"number"},"element":{"type":"string","maxLength":80}},
                "required":["x","y","confidence","element"],"additionalProperties":false}]}"""
        )

        // Minimal 1×1 white JPEG for dry-run grounding validation(继承自旧引擎)。
        private const val DRY_RUN_SCREENSHOT_B64 =
            "/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0a" +
                "HBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAABAAEBAREA/8QAFgABAQEAAAAAAAAA" +
                "AAAAAAAAAAf/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/9oACAEBAAA/ACoAAA=="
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
     * Pre-warms the shared llama.cpp server for grounding use.
     * Prefer [warmupWithResult] for structured failure reporting.
     */
    override fun prewarm(): Boolean = warmupWithResult().success

    /**
     * Hardened warmup that validates:
     * 1. Health endpoint reachability.
     * 2. Dry-run grounding round-trip with a 1×1 synthetic image(经真实多模态路径,
     *    因此也间接验证了服务端带 mmproj —— 纯文本服务会在此阶段失败)。
     * 3. Valid response shape (parsable x and y fields present).
     *
     * Sets [modelLoaded] and [lastWarmupResult] as a side-effect.
     */
    override fun warmupWithResult(): WarmupResult {
        // Stage 1: health check
        if (!client.healthy()) {
            val result = WarmupResult.failure(
                WarmupResult.WarmupStage.HEALTH_CHECK,
                "VLM grounding endpoint not reachable at $endpointUrl"
            )
            modelLoaded = false
            lastWarmupResult = result
            return result
        }

        // Stage 2: dry-run grounding with a minimal synthetic screenshot
        val reply = try {
            ask("dry-run", DRY_RUN_SCREENSHOT_B64, 1, 1)
        } catch (e: Exception) {
            val result = WarmupResult.failure(
                WarmupResult.WarmupStage.DRY_RUN_INFERENCE,
                "VLM dry-run grounding failed: ${e.message}"
            )
            modelLoaded = false
            lastWarmupResult = result
            return result
        }

        // Stage 3: response shape validation — coordinates must be parsable
        val parsed = parseReply(reply, width = 1, height = 1)
        if (parsed.error != null) {
            val result = WarmupResult.failure(
                WarmupResult.WarmupStage.RESPONSE_VALIDATION,
                "VLM dry-run grounding response invalid: ${parsed.error}"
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

    override fun ground(
        intent: String,
        screenshotBase64: String,
        width: Int,
        height: Int
    ): LocalGroundingService.GroundingResult = ground(intent, screenshotBase64, width, height, null)

    /**
     * 双通道定位:截图 + 结构化元素清单同帧注入(所有者要求的"同时在场、综合判断",
     * 非兜底关系)。structuredContext 为空时退化为纯视觉,行为与旧版一致。
     */
    override fun ground(
        intent: String,
        screenshotBase64: String,
        width: Int,
        height: Int,
        structuredContext: String?
    ): LocalGroundingService.GroundingResult {
        return try {
            parseReply(ask(intent, screenshotBase64, width, height, structuredContext), width, height)
        } catch (e: IOException) {
            LocalGroundingService.GroundingResult(
                x = 0,
                y = 0,
                confidence = 0f,
                element_description = "",
                error = "VLM grounding failed: ${e.message}"
            )
        } catch (e: Exception) {
            LocalGroundingService.GroundingResult(
                x = 0,
                y = 0,
                confidence = 0f,
                element_description = "",
                error = "VLM grounding error: ${e.message}"
            )
        }
    }

    /** 问一次:系统提示 + 意图、截图尺寸、同帧元素清单 + 截图。 */
    private fun ask(
        intent: String,
        screenshotBase64: String,
        width: Int,
        height: Int,
        structuredContext: String? = null
    ): String {
        // 结构化通道:无障碍树元素清单与截图同帧注入,模型综合两路证据出坐标。
        val structuredBlock = structuredContext
            ?.takeIf { it.isNotBlank() }
            ?.let {
                "\nKnown screen elements (from the accessibility tree, " +
                    "format [i] \"label\" type (cx,cy)). If the target is one of these, " +
                    "answer with its number as \"index\":\n$it"
            }
            ?: ""
        return client.complete(
            listOf(
                LocalModelClient.Message("system", SYSTEM_PROMPT),
                LocalModelClient.Message(
                    "user",
                    "Screenshot size: ${width}x${height} px. Target: $intent$structuredBlock",
                    screenshotBase64
                )
            ),
            maxTokens = MAX_TOKENS, temperature = 0.0, schema = REPLY_SCHEMA
        )
    }

    /**
     * 模型的回答 → [LocalGroundingService.GroundingResult]。
     *
     * **先看 `index`**,有就带着编号返回(坐标由梯子按快照解析);没有再取 x/y,取整并钳位到
     * [0, width/height)。任何一步失败都返回带 error 的零坐标结果,交由上层 GroundingFallbackLadder 处理。
     */
    private fun parseReply(content: String, width: Int, height: Int): LocalGroundingService.GroundingResult {
        val root = LocalModelClient.jsonObjectIn(content) ?: return LocalGroundingService.GroundingResult(
            x = 0, y = 0, confidence = 0f,
            element_description = "",
            error = "VLM: no JSON object in grounding reply"
        )

        return try {
            // 编号优先:命中时直接把编号带上去,坐标留给梯子按当帧快照的精确 bounds 解析。
            // 这里刻意**不**顺手用清单里那个 (cx,cy) —— 那是渲染进 prompt 的缩放图坐标,
            // 再换算一次就又回到了像素路径上的那些误差。
            val index = root.get("index")?.takeIf { !it.isJsonNull }?.asInt
            if (index != null && index >= 0) {
                return LocalGroundingService.GroundingResult(
                    x = 0, y = 0,
                    confidence = root.get("confidence")?.asFloat ?: INDEX_MATCH_CONFIDENCE,
                    element_description = root.get("element")?.asString ?: "",
                    elementIndex = index
                )
            }

            val rawX = root.get("x")?.asDouble
                ?: return LocalGroundingService.GroundingResult(
                    x = 0, y = 0, confidence = 0f,
                    element_description = "",
                    error = "VLM: missing x coordinate in grounding reply"
                )
            val rawY = root.get("y")?.asDouble
                ?: return LocalGroundingService.GroundingResult(
                    x = 0, y = 0, confidence = 0f,
                    element_description = "",
                    error = "VLM: missing y coordinate in grounding reply"
                )
            LocalGroundingService.GroundingResult(
                x = rawX.toInt().coerceIn(0, (width - 1).coerceAtLeast(0)),
                y = rawY.toInt().coerceIn(0, (height - 1).coerceAtLeast(0)),
                confidence = root.get("confidence")?.asFloat ?: 0f,
                element_description = root.get("element")?.asString ?: ""
            )
        } catch (e: RuntimeException) {
            LocalGroundingService.GroundingResult(
                x = 0, y = 0, confidence = 0f,
                element_description = "",
                error = "VLM: failed to parse grounding JSON: ${e.message}"
            )
        }
    }
}
