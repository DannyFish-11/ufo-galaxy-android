package com.wangzan101.mika.wechat

import android.content.Context
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelLinkRuntime
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.cap.wechat.WechatAccount
import com.wangzan101.mika.core.cap.wechat.WechatApi
import com.wangzan101.mika.core.cap.wechat.WechatHttpException
import com.wangzan101.mika.core.cap.wechat.WechatQrStart
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.task.TaskService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** 单账号、私聊文字和图片的微信运行时。监听存活由独立前台服务负责，任务仍只进 TaskService。 */
class WechatRuntime(
    context: Context,
    val store: WechatStore,
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS))
    private val api = WechatApi(http, BuildConfig.VERSION_NAME)

    override val channel = WechatChannel(store, api,
        activeAsk = ::activeAsk,
        imageFiles = androidWechatImages(context, api) { Attachments.MAX_BYTES },
        imageFailureText = { tr(R.string.wechat_image_receive_failed) },
        reportImageFailure = ::reportNotice)

    override val service = WechatService::class.java
    override val remoteUnlock = true
    override val titleRes = R.string.wechat_title
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override val tag = TAG
    override fun isBound() = store.account() != null
    override fun isEnabled() = store.enabled() && store.account() != null
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.account()?.let { ChannelPeer(WechatChannel.ID, it.ownerId, "") }
    override fun clearBinding() = store.clear()
    /** 微信要有主人最近一条消息留下的 context token 才能主动发。 */
    override fun ownerDeliveryPeer() = store.boundOwnerPeer()
    override fun isRevoked(e: Exception) = e is WechatHttpException && (e.httpCode == 401 || e.httpCode == 403)

    override suspend fun runSession(connected: () -> Unit) {
        channel.pollOnce()
        connected()
    }

    override fun setEnabled(enabled: Boolean) {
        if (enabled) check(store.account() != null) { "Bind WeChat before enabling it" }
        super.setEnabled(enabled)
    }

    suspend fun startLogin(): WechatQrStart = withContext(Dispatchers.IO) { api.startLogin() }

    /** 调用方取消时只停止本次扫码等待，不影响已绑定账号的监听。 */
    suspend fun awaitLogin(qrcode: String): WechatAccount? {
        require(qrcode.isNotBlank()) { "Missing QR code key" }
        while (currentCoroutineContext().isActive) {
            val status = withContext(Dispatchers.IO) { api.pollLogin(qrcode) }
            status.account()?.let { account ->
                store.account()?.let { old -> owners.unbind(ChannelPeer(WechatChannel.ID, old.ownerId, "")) }
                store.saveAccount(account)
                store.setEnabled(true)
                owners.bind(ChannelPeer(WechatChannel.ID, account.ownerId, ""))
                // 旧账号的长轮询必须在这里取消；新请求从已清空的账号游标开始。
                restartMonitor()
                ensureRunning()
                return account
            }
            if (status.status == "expired") return null
            if (status.status == "confirmed") throw IllegalStateException("Incomplete confirmed login response")
            if (status.status != "wait") delay(1_000)
        }
        return null
    }

    companion object { private const val TAG = "MikaWechat" }
}
