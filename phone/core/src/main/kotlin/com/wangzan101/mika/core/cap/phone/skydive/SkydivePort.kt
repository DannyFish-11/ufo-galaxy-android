package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.channels.ReceiveChannel
import okhttp3.OkHttpClient
import java.io.Closeable

/** 调 Skydive 用的令牌和 ChatGPT 账号 id(请求头 ChatGPT-Account-ID)。 */
data class SkydiveCredentials(val accessToken: String, val accountId: String)

/** 没登录、或登录已失效要重新登录。 */
class SkydiveSignInNeeded(message: String = "Skydive sign-in needed") : Exception(message)

/**
 * App 一侧给的 Skydive 入口:账号令牌、发请求用的 HTTP 客户端,以及在这个任务的手机屏上开一路 WebRTC 连接。
 */
interface SkydivePort {
    val http: OkHttpClient

    /** 当前令牌;[fresh] 时先刷新(上次被拒)。没登录抛 [SkydiveSignInNeeded]。 */
    suspend fun credentials(fresh: Boolean = false): SkydiveCredentials

    /** 这块屏有没有自己的桌面(找 App、回主页);没有为 null,相应的指令如实回「做不到」。 */
    val launcher: SkydiveLauncher? get() = null

    /** 握手报给服务端的客户端版本。 */
    val clientVersion: String get() = SkydiveProtocol.CLIENT_VERSION

    /** 握手被拒后问一次有没有更新的客户端版本号;没有、问不到为 null。 */
    suspend fun newerClientVersion(): String? = null

    /** 开一路连接:视频取这个任务的手机屏,建好数据通道、收齐候选地址后给出 offer。 */
    suspend fun open(): SkydiveLink
}

/** 屏自己的桌面页。 */
fun interface SkydiveLauncher {
    /** 回到桌面;[search] 时光标放进找 App 的搜索框,返回时已经能打字。 */
    suspend fun show(search: Boolean): ActionResult
}

/** 一路 WebRTC 连接(App 一侧实现)。用完 [close]。 */
interface SkydiveLink : Closeable {
    val offerSdp: String
    /** 发出去的视频画面大小(像素);模型给的坐标按它算。 */
    val videoWidth: Int
    val videoHeight: Int

    /** 填上服务端的 answer。 */
    suspend fun accept(answerSdp: String)

    /** 等数据通道打开;[timeoutMs] 内没开返回 false。 */
    suspend fun awaitOpen(timeoutMs: Long): Boolean

    /** 数据通道收到的文字消息;连接断了关闭。 */
    val messages: ReceiveChannel<String>

    /** 发一条文字消息;通道没开返回 false。 */
    fun send(text: String): Boolean
}
