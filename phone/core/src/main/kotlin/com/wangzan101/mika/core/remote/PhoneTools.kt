package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.calls.PhoneCallPort
import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.miniapp.InstallResult
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.PackageContent
import kotlinx.serialization.json.JsonObject

/** 给电脑用的一件工具:名字、说明、参数的 JSON Schema、是否只读。MCP 的 tools/list 和 HTTP 接口用同一份。 */
data class RemoteTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean)

/** 工具参数不对:MCP 回成工具错误,HTTP 接口回 400 invalid_argument。 */
class RemoteToolError(message: String) : Exception(message)

/**
 * 任务之外电脑能直接用的手机能力:亮屏/解锁、通话、小应用。MCP(`mika_*` 工具)和 HTTP 接口(`/api/v1/device`、
 * `/calls`、`/miniapps`,CLI 用)调的是这同一份,参数名、校验和结果都一样,两边不各写一套。
 * 某项能力没传进来(比如经网关又没开屏幕能力)时对应工具不存在。
 */
class PhoneTools(
    device: DeviceAccess? = null,
    calls: PhoneCallPort? = null,
    miniapps: MiniAppPort? = null,
    /** 装一个 .mikaapp（和导入页同一条路）；为 null 时没有 mika_miniapp_import。 */
    miniappInstall: (suspend (PackageContent) -> InstallResult)? = null,
) {
    private val deviceTools = device?.let(::DeviceTools)
    private val callTools = calls?.let(::CallTools)
    private val miniAppTools = miniapps?.let { MiniAppTools(it, miniappInstall) }

    val tools: List<RemoteTool> = deviceTools?.tools.orEmpty() + callTools?.tools.orEmpty() + miniAppTools?.tools.orEmpty()

    fun has(name: String) = tools.any { it.name == name }

    /** 参数不对抛 [RemoteToolError]。 */
    suspend fun call(name: String, args: JsonObject): JsonObject {
        return when {
            deviceTools?.tools?.any { it.name == name } == true -> deviceTools.call(name, args)
            callTools?.tools?.any { it.name == name } == true -> callTools.call(name, args)
            miniAppTools?.tools?.any { it.name == name } == true -> miniAppTools.call(name, args)
            else -> throw RemoteToolError("Unknown tool: $name")
        }
    }

    companion object {
        /** HTTP 接口上的路径(在 /api/v1 下)→ 方法与同名的 MCP 工具。 */
        val HTTP_ROUTES: Map<String, Pair<String, String>> = mapOf(
            "/device/wake" to ("POST" to DeviceTools.WAKE),
            "/device/unlock" to ("POST" to DeviceTools.UNLOCK),
            "/calls" to ("GET" to CallTools.STATE),
            "/calls/dial" to ("POST" to CallTools.DIAL),
            "/calls/answer" to ("POST" to CallTools.ANSWER),
            "/calls/hangup" to ("POST" to CallTools.HANGUP),
            "/calls/takeover" to ("POST" to CallTools.TAKEOVER),
            "/miniapps" to ("GET" to MiniAppTools.LIST),
            "/miniapps/authoring" to ("GET" to MiniAppTools.AUTHORING),
            "/miniapps/open" to ("POST" to MiniAppTools.OPEN),
            "/miniapps/query" to ("POST" to MiniAppTools.QUERY),
            "/miniapps/run" to ("POST" to MiniAppTools.RUN),
            "/miniapps/save" to ("POST" to MiniAppTools.SAVE),
            "/miniapps/import" to ("POST" to MiniAppTools.IMPORT),
        )
    }
}
