package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** OpenAI 视频接口(Videos API)的声明对照官方文档:seconds 4/8/12,size 宽x高。 */
class OpenAiVideosTest {
    @Test fun servesOnlyTheOfficialOpenAiAddress() {
        assertTrue(OpenAiVideos.serves("https://api.openai.com/v1"))
        assertTrue(OpenAiVideos.serves(" https://api.openai.com/v1/ "))
        // 以 /v1 结尾的「OpenAI 兼容」地址大多没有 /videos,不认
        assertFalse(OpenAiVideos.serves("https://relay.example.com/v1/"))
        assertFalse(OpenAiVideos.serves("https://api.moonshot.cn/v1"))
        assertFalse(OpenAiVideos.serves("https://api.openai.com.evil.example/v1"))
        assertFalse(OpenAiVideos.serves("http://api.openai.com/v1"))
        assertFalse(OpenAiVideos.serves("https://api.deepseek.com"))
        assertFalse(OpenAiVideos.serves("https://relay.example.com/api/v3"))
        assertFalse(OpenAiVideos.serves("not a url"))
        // 方舟官方地址排在前面,仍走 Seedance
        assertSame(ArkSeedance, VideoBackends.forBaseUrl("https://ark.cn-beijing.volces.com/api/v3"))
        assertSame(OpenAiVideos, VideoBackends.of("openai-videos"))
    }

    @Test fun secondsSnapToTheDocumentedValues() {
        assertEquals(listOf(4, 4, 8, 8, 12, 12), listOf(1, 5, 6, 9, 10, 30).map(OpenAiVideos::seconds))
    }

    @Test fun sizesFollowAspectAndResolution() {
        assertEquals("1280x720", OpenAiVideos.size("16:9", "720p"))
        assertEquals("720x1280", OpenAiVideos.size("9:16", "720p"))
        assertEquals("1792x1024", OpenAiVideos.size("16:9", "1080p"))
        assertEquals(setOf("720p"), OpenAiVideos.capabilities("sora-2").resolutions)
        assertEquals(setOf("720p", "1080p"), OpenAiVideos.capabilities("sora-2-pro").resolutions)
        assertEquals(4..12, OpenAiVideos.capabilities("sora-2").durations)
    }
}
