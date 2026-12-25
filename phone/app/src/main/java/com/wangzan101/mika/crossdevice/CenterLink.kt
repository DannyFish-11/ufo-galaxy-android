package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.shared.protocol.ConnectionPathPlanner
import com.ufo.galaxy.shared.protocol.ConnectionPathPlanner.AttemptOutcome
import com.ufo.galaxy.shared.protocol.ConnectionPathPlanner.Candidate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 一条路也没通;[needsTailscale]:只有局域网地址可试,人在外面的话要在电脑上开 Tailscale。 */
class CenterUnreachable(val needsTailscale: Boolean, tried: String) : IOException("no path to the computer ($tried)")

/** 连着的那一条。[inbox] 收到的每一帧;断开时以断开的原因关闭。 */
class CenterSocket internal constructor(val path: Candidate, /** 实际拨的地址:走 App 自带的内网时是本机的一个口。 */ val url: String, private val socket: WebSocket, val inbox: ReceiveChannel<String>) : AutoCloseable {
    fun send(frame: String): Boolean = socket.send(frame)
    override fun close() {
        socket.close(1000, null)
        inbox.cancel()
    }
}

/** App 自带的内网([PrivateNetwork]):给内网里的 host:port,还一个本机的 host:port,连它就等于连那边。 */
interface Tunnel {
    suspend fun to(target: String): String
}

/** 按顺序试每一条路(局域网 → 内网 → 公网),先通的那条就用它。内网那条走 [tunnel],不用手机上另装 Tailscale、不占 VPN。 */
class CenterLink(private val http: OkHttpClient = client(), private val tunnel: Tunnel? = null) {

    suspend fun connect(paths: List<CenterPath>, lastGoodKind: String?): CenterSocket {
        val tried = mutableListOf<AttemptOutcome>()
        for (path in ConnectionPathPlanner.planAttempts(paths.map { it.candidate() }, lastGoodKind)) {
            val started = System.nanoTime()
            fun took() = (System.nanoTime() - started) / 1_000_000
            try {
                return open(path)
            } catch (e: TimeoutCancellationException) {
                tried += AttemptOutcome(path.kind, connected = false, timedOut = true, elapsedMs = took())
            } catch (e: IOException) {
                val silent = e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException || e is java.net.ConnectException
                tried += AttemptOutcome(path.kind, connected = false, timedOut = silent, elapsedMs = took())
            }
        }
        val verdict = ConnectionPathPlanner.classify(tried, tailscaleAvailable = paths.any { it.kind == ConnectionPathPlanner.KIND_TAILSCALE })
        throw CenterUnreachable(verdict == ConnectionPathPlanner.Verdict.NeedsTailscale, tried.joinToString { "${it.kind} ${it.elapsedMs} ms" })
    }

    private suspend fun open(path: Candidate): CenterSocket {
        val url = if (path.kind == ConnectionPathPlanner.KIND_TAILSCALE && tunnel != null) through(tunnel, path.url) else path.url
        val inbox = Channel<String>(Channel.UNLIMITED)
        val opened = CompletableDeferred<Unit>()
        val socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
            override fun onMessage(webSocket: WebSocket, text: String) { inbox.trySend(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                end(IOException(reason.ifBlank { "closed by the computer ($code)" }))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(IOException("closed ($code)"))
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(t as? IOException ?: IOException(t))
            private fun end(why: IOException) {
                opened.completeExceptionally(why)
                inbox.close(why)
            }
        })
        try {
            // 局域网几十毫秒就通;走 Tailscale 或公网要多握几次手
            withTimeout(if (path.kind == ConnectionPathPlanner.KIND_LAN) ConnectionPathPlanner.PER_CANDIDATE_TIMEOUT_MS else FAR_TIMEOUT_MS) { opened.await() }
        } catch (e: Throwable) {
            socket.cancel()
            throw e
        }
        return CenterSocket(path, url, socket, inbox)
    }

    private suspend fun through(tunnel: Tunnel, url: String): String {
        val target = url.substringAfter("://").substringBefore('/')
        return url.replaceFirst(target, tunnel.to(target))
    }

    companion object {
        private const val FAR_TIMEOUT_MS = 10_000L

        /** 20 秒一次 ping:网断了、电脑睡了,最多 20 秒就知道。 */
        fun client(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    }
}
