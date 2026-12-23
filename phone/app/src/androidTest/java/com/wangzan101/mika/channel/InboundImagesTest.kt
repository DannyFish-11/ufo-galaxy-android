package com.wangzan101.mika.channel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

class InboundImagesTest {
    private val budget = 5 * 1024 * 1024

    /** Noise barely compresses, so a 4000×4000 JPEG is always over read_file's budget. */
    private fun noisyJpeg(side: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        return try {
            val random = Random(1)
            val row = IntArray(side)
            for (y in 0 until side) {
                for (x in 0 until side) row[x] = random.nextInt()
                bitmap.setPixels(row, 0, side, 0, y, side, 1)
            }
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    @Test fun imageOverTheReadFileBudgetEndsUpWithinIt() {
        val original = noisyJpeg(4000)
        assertTrue(original.size > budget)
        val prepared = prepareInboundImage(original, "jpg")
        assertTrue(prepared.bytes.size <= budget)
        val bitmap = BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)
        assertNotNull(bitmap)
        try {
            assertTrue(bitmap.width <= 4096)
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun gifKeepsOnlyItsFirstFrameAsAStill() {
        val gif = Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", Base64.DEFAULT)
        val prepared = prepareInboundImage(gif, "gif")
        assertTrue(prepared.extension in setOf("png", "jpg"))
        val bitmap = BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)
        assertNotNull(bitmap)
        try {
            assertEquals(1, bitmap.width)
            assertEquals(1, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }
}
