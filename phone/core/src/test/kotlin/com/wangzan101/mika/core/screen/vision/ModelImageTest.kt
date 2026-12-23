package com.wangzan101.mika.core.screen.vision

import com.wangzan101.mika.core.model.Part
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 发给模型的图只有两种结果:转好的 JPEG,或一句「这张图读不了」;不会把原图(WebP、HEIC…)原样发出去。 */
class ModelImageTest {
    @After fun reset() { ModelImage.installed = null }

    private val big = JvmTestImageOps.encode(3000, 1500) { x, y -> (x + y) % 256 }

    @Test fun callerWithoutEncoderStillGetsJpegFromInstalledOne() {
        ModelImage.installed = JvmTestImageOps
        val p = ModelImage.part(big, null, 7) as Part.Image
        assertEquals("image/jpeg", p.mime)
        assertEquals(1280 to 640, p.width to p.height)
        assertEquals(7, p.screenshotId)
    }

    @Test fun undecodableImageIsANoteNotRawBytes() {
        val cannotDecode = object : ImageOps by JvmTestImageOps {
            override fun toJpeg(img: ByteArray, maxSide: Int, quality: Int): ByteArray = throw IllegalArgumentException("not a decodable image")
        }
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)
        val heic = "\u0000\u0000\u0000\u0018ftypheic".toByteArray(Charsets.ISO_8859_1)
        for (img in listOf(webp, heic, ByteArray(16))) {
            // 传了编码器、只装了编码器,两条路一样
            for (ops in listOf(cannotDecode, null)) {
                ModelImage.installed = cannotDecode
                val p = ModelImage.part(img, ops)
                assertTrue("$p", p is Part.Text && "could not be decoded" in p.text)
            }
        }
    }
}
