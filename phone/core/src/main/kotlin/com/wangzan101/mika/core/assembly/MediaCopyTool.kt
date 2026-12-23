package com.wangzan101.mika.core.assembly

import com.wangzan101.mika.core.cap.phonedata.PHONE_DATA
import com.wangzan101.mika.core.cap.phonedata.PhoneDataCapability
import com.wangzan101.mika.core.cap.sandbox.sandboxAvailable
import com.wangzan101.mika.core.cap.sandbox.sandboxRunner
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** 相册里的照片、视频、文件直接复制进本对话的工作区,不用开图库、文件管理器。 */
internal object CopyMediaToWorkspace : AgentTool {
    override val capability get() = PHONE_DATA
    override val offScreen get() = true
    override val verb = Verb.CopyMediaToWorkspace
    override val label = "复制相册文件"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("copy_media_to_workspace", Prompts.tool("copy_media_to_workspace"), mapOf(
        "ids" to strArray("id (or uri) of each file from phone_data_read kind=media, at most 50.", 50),
    ), listOf("ids"))

    override fun available(ctx: ToolContext) = ctx[PhoneDataCapability.KEY]?.media != null && ctx.sandboxRunner != null
    override fun offered(ctx: ToolContext) = available(ctx) && ctx.sandboxAvailable()

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val ids = a.strList("ids", 1, 50, 500)!!
        val media = ctx[PhoneDataCapability.KEY]!!.media!!
        return ctx.sandboxRunner!!.run { ws, _ ->
            var copied = 0
            val files = ids.map { id ->
                buildJsonObject {
                    put("id", id)
                    try {
                        val f = media.import(id, ws)
                        put("path", f.path); put("bytes", f.size); copied++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SecurityException) {
                        put("error", "permission_missing")
                    } catch (e: Exception) {
                        put("error", e.message ?: e.javaClass.simpleName)
                    }
                }
            }
            ToolExecution(buildJsonObject {
                put("ok", copied > 0); put("copied", copied); put("files", JsonArray(files))
                if (copied == 0) put("error", "copy_failed")
            }, followUpTools = listOf(Verb.RunCommand))
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["ids"] as? JsonArray)?.joinToString(",") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
}
