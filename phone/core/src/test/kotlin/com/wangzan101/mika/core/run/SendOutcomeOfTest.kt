package com.wangzan101.mika.core.run

import com.wangzan101.mika.core.cap.discord.DiscordApiException
import com.wangzan101.mika.core.cap.slack.SlackApiException
import com.wangzan101.mika.core.cap.telegram.TelegramApiException
import com.wangzan101.mika.core.cap.telegram.TelegramHttpException
import com.wangzan101.mika.core.cap.wechat.WechatApiException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

/** 四个渠道发送异常的同一套算法:服务端明确拒了算失败,网络 IO 算不确定,其余算失败。 */
class SendOutcomeOfTest {
    @Test fun apiRejectionsFailOnEveryChannel() {
        for (e in listOf(
            WechatApiException(1, "x"), TelegramApiException(400, "x"),
            DiscordApiException(403, message = "x"), SlackApiException("channel_not_found", "x"),
        )) assertEquals(e.javaClass.simpleName, SendOutcome.Failed, sendOutcomeOf(e))
    }

    @Test fun networkIoIsUncertainAndLocalErrorsFail() {
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(SocketTimeoutException()))
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(IOException("reset")))
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(TelegramHttpException(502)))
        assertEquals(SendOutcome.Failed, sendOutcomeOf(IllegalStateException()))
    }

    @Test(expected = CancellationException::class) fun cancellationIsRethrown() {
        sendOutcomeOf(CancellationException("stop"))
    }
}
